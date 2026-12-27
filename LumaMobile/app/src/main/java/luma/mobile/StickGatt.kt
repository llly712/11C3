@file:Suppress("DEPRECATION", "MissingPermission")
package luma.mobile

import android.bluetooth.*
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

internal val stickService: UUID = UUID.fromString("3276776f-6c66-616d-756c-000000000001")
internal val txService=UUID.fromString("7e570001-3e74-4b1e-b6f4-1a91f7080001")
private val txFrame=UUID.fromString("7e570002-3e74-4b1e-b6f4-1a91f7080002")
private fun ctrl(id:Int)=UUID.fromString("c3a5000$id-3e74-4b1e-b6f4-1a91f708000$id")
private val commandId = UUID.fromString("3276776f-6c66-616d-756c-000000000002")
private val statusId = UUID.fromString("3276776f-6c66-616d-756c-000000000003")
private val cccd = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

/** One instance per connection. Never reuse callbacks across attempts. */
internal class StickGatt(private val notification:(ByteArray)->Unit): BluetoothGattCallback() {
    var transmitter=false
        private set
    private lateinit var stream:BluetoothGattCharacteristic
    private lateinit var gatt:BluetoothGatt
    private lateinit var command:BluetoothGattCharacteristic
    private val mutex=Mutex()
    private val callbacks=Channel<Int>(16)
    private val replies=Channel<ByteArray>(8)
    val ended=CompletableDeferred<String>()
    private fun fail(reason:String):Nothing {
        abort(reason)
        error(reason)
    }
    private fun abort(reason:String) {
        ended.complete(reason)
        callbacks.close(IllegalStateException(reason))
        replies.close(IllegalStateException(reason))
    }
    override fun onConnectionStateChange(g:BluetoothGatt,status:Int,newState:Int) {
        if(status!=0 || newState==BluetoothProfile.STATE_DISCONNECTED) abort("蓝牙连接已断开")
        else if(newState==BluetoothProfile.STATE_CONNECTED) callbacks.trySend(1)
    }
    override fun onServicesDiscovered(g:BluetoothGatt,status:Int) {
        if(status==0) callbacks.trySend(2) else abort("服务发现失败")
    }
    override fun onDescriptorWrite(g:BluetoothGatt,d:BluetoothGattDescriptor,status:Int) {
        if(status==0 && d.uuid==cccd) callbacks.trySend(3) else abort("订阅失败")
    }
    private val mtuResult=CompletableDeferred<Unit>()
    override fun onMtuChanged(g:BluetoothGatt,mtu:Int,status:Int) { mtuResult.complete(Unit) }
    override fun onCharacteristicWrite(g:BluetoothGatt,c:BluetoothGattCharacteristic,status:Int) {
        if(status==0 && (c.uuid==command.uuid || transmitter && (c.uuid==txFrame || c.uuid==ctrl(5)))) callbacks.trySend(4) else abort("蓝牙写入失败")
    }
    override fun onReadRemoteRssi(g:BluetoothGatt,rssi:Int,status:Int) {
        callbacks.trySend(if(status==0) rssi.coerceIn(-127,0) else 0)
    }
    override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic) {
        c.value?.let { receive(c,it.copyOf()) }
    }
    override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic,value:ByteArray) {
        receive(c,value)
    }
    private fun receive(c:BluetoothGattCharacteristic,data:ByteArray) {
        if(transmitter){
            val msg=data.decodeToString()
            if(c.uuid==ctrl(4) && (msg.startsWith("STATUS:st=")||msg.startsWith("NET:")||msg.startsWith("W"))) replies.trySend(data)
            return
        }
        if(c.uuid!=statusId || data.isEmpty()) return
        when(data.u(0)) {
            0x31 -> if(data.size==5) notification(data)
            0x23 -> notification(data)
            else -> if(Wire.acceptsReply(data.u(0)) && !replies.trySend(data).isSuccess) abort("荧光棒响应异常")
        }
    }
    private suspend fun expect(code:Int,timeout:Long,message:String) {
        if(withTimeoutOrNull(timeout) { callbacks.receive() } != code) fail(message)
    }

    suspend fun open(context:Context,device:BluetoothDevice,stage:(String)->Unit) {
        gatt=device.connectGatt(context,false,this,BluetoothDevice.TRANSPORT_LE)
            ?: fail("无法建立蓝牙连接")
        expect(1,12500,"连接超时，请靠近荧光棒")
        stage("正在发现服务")
        // Allow initial encryption / automatic discovery after bonding to finish.
        delay(if(device.bondState==BluetoothDevice.BOND_BONDED) 600 else 180)
        val start=SystemClock.elapsedRealtime()
        try {
            if(!gatt.discoverServices()) fail("无法开始服务发现")
            expect(2,12000,"服务发现超时，请断开其他连接再试")
            Log.i("LumaGatt","Service discovery completed in ${SystemClock.elapsedRealtime()-start} ms")
        } catch(e:Exception) {
            Log.w("LumaGatt","Service discovery interrupted after ${SystemClock.elapsedRealtime()-start} ms")
            throw e
        }
        transmitter=gatt.getService(stickService)==null && gatt.getService(txService)!=null
        val service=gatt.getService(if(transmitter)ctrl(1) else stickService) ?: fail("未发现兼容的 11C3 服务")
        if(transmitter) stream=gatt.getService(txService)?.getCharacteristic(txFrame) ?: fail("缺少发射服务")
        command=service.getCharacteristic(if(transmitter)ctrl(2) else commandId) ?: fail("不支持控制")
        if(!transmitter && gatt.requestMtu(128)) {
            withTimeoutOrNull(4000){mtuResult.await()} ?: fail("蓝牙数据长度协商超时")
        }
        stage("正在订阅状态")
        val status=service.getCharacteristic(if(transmitter)ctrl(4) else statusId) ?: fail("不支持状态通知")
        val descriptor=status.getDescriptor(cccd) ?: fail("缺少通知服务")
        if(!gatt.setCharacteristicNotification(status,true)) fail("订阅失败")
        val enable=BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        val ok=if(Build.VERSION.SDK_INT>=33) gatt.writeDescriptor(descriptor,enable)==0
            else { descriptor.value=enable; gatt.writeDescriptor(descriptor) }
        if(!ok) fail("订阅失败")
        expect(3,6500,"订阅超时")
        if(transmitter){
            stage("正在读取发射板状态")
            checkIdle()
            return
        }
        stage("正在验证")
        ack(7,"LUMA".encodeToByteArray())
        val info=request(8)
        check(info.size==8 && info.u(1)==2 && info.u(4)==1) { "设备未授权或版本不兼容" }
    }
    private suspend fun txWrite(c:BluetoothGattCharacteristic,data:ByteArray,type:Int){
        check(transmitter && !ended.isCompleted)
        val ok=if(Build.VERSION.SDK_INT>=33) gatt.writeCharacteristic(c,data,type)==0
            else { c.writeType=type;c.value=data;gatt.writeCharacteristic(c) }
        if(!ok) fail("发射板写入失败")
        expect(4,if(c.uuid==ctrl(5))30000L else 4000L,"发射板写入超时")
    }
    private suspend fun checkIdle()=mutex.withLock {
        txWrite(command,"STATUS".encodeToByteArray(),BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
        val reply=withTimeoutOrNull(3500){replies.receive().decodeToString()} ?: fail("未收到发射板状态")
        if(reply.startsWith("STATUS:st=playing")) fail("发射板正在独立播放，请短按板上按键暂停")
        if(!reply.startsWith("STATUS:st=idle;") && !reply.startsWith("STATUS:st=paused;")) fail("发射板状态异常")
    }
    val hasNetwork get()=transmitter && gatt.getService(ctrl(1))?.getCharacteristic(ctrl(5))!=null
    suspend fun network(lines:List<String> = emptyList()):String=mutex.withLock {
        val setup=checkNotNull(gatt.getService(ctrl(1))?.getCharacteristic(ctrl(5))){"请升级发射板固件"}
        suspend fun send(c:BluetoothGattCharacteristic,line:String):String{
            txWrite(c,line.encodeToByteArray(),BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
            return withTimeoutOrNull(4000){replies.receive().decodeToString()} ?: fail("网络设置响应超时")
        }
        for(line in lines){
            val expected=if(line=="NETSAVE" || line=="NETOFF")"NET:saved" else "NET:ok"
            check(send(setup,line)==expected){"配置失败，请检查配对和网络参数"}
        }
        send(command,"NET?").also { check(it.startsWith("W")){"网络状态异常"} }
    }
    suspend fun transmit(latest:()->ByteArray?)=mutex.withLock {
        val data=latest() ?: return@withLock
        txWrite(stream,data,BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
    }
    suspend fun signal():Int=mutex.withLock {
        if(ended.isCompleted || !gatt.readRemoteRssi()) return@withLock 0
        withContext(NonCancellable) {
            withTimeoutOrNull(4000) { callbacks.receive() } ?: fail("信号读取超时")
        }
    }
    suspend fun ack(cmd:Int,body:ByteArray) {
        val result=request(cmd,body)
        check(result.size==2 && result.u(1)==(if(cmd==0x17) 0 else 1)) {
            when(cmd) {
                7 -> "荧光棒验证失败"
                0x17 -> when(result.getOrNull(1)?.toInt()) {
                    1 -> "设备不支持此设置或数值超出范围"
                    2 -> "请重新连接后保存"
                    3 -> "荧光棒未能保存设置"
                    else -> "未能确认保存"
                }
                0x11 -> "无法查找，请检查电量"
                else -> "荧光棒未接受此操作"
            }
        }
    }
    suspend fun request(cmd:Int,body:ByteArray=byteArrayOf()):ByteArray=mutex.withLock {
        currentCoroutineContext().ensureActive()
        check(!transmitter) { "此功能仅适用于荧光棒" }
        val bytes=Wire.packet(cmd,body)
        check(!ended.isCompleted) { "蓝牙连接已断开" }
        // Even if a settings page closes, drain both callbacks before releasing the queue.
        withContext(NonCancellable) {
            val type=BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            val ok=if(Build.VERSION.SDK_INT>=33) gatt.writeCharacteristic(command,bytes,type)==0
                else { command.writeType=type; command.value=bytes; gatt.writeCharacteristic(command) }
            if(!ok) fail("蓝牙写入失败")
            expect(4,4000,"蓝牙写入超时")
            val data=withTimeoutOrNull(3000) { replies.receive() } ?: fail("荧光棒响应超时")
            if(data.u(0)!=cmd) fail("荧光棒响应异常")
            data
        }
    }
    fun close() {
        abort("蓝牙连接已断开")
        if(::gatt.isInitialized) {
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
        }
    }
}
