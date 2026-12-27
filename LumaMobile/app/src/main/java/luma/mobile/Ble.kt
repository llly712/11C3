@file:Suppress("MissingPermission")
package luma.mobile

import android.Manifest.permission.*
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class Ble(context:Context) {
    private val ctx=context.applicationContext
    private val prefs=ctx.getSharedPreferences("stick",Context.MODE_PRIVATE)
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val current=MutableStateFlow(StickState())
    val state=current.asStateFlow()
    val permissions=if(Build.VERSION.SDK_INT>=31) arrayOf(BLUETOOTH_SCAN,BLUETOOTH_CONNECT)
                    else arrayOf(ACCESS_FINE_LOCATION)
    private val adapter get()=ctx.getSystemService(BluetoothManager::class.java)?.adapter
    private val allowed get()=permissions.all { ctx.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED }
    private var scanner:BluetoothLeScanner?=null
    private var scanCallback:ScanCallback?=null
    private var scanTimeout:Job?=null
    private var session:Job?=null
    private var active:StickGatt?=null
    private data class Output(val rgb:Int,val word:Int?=null,val txData:ByteArray?=null,val epoch:Long=0,val pulse:Pulse?=null) {
        fun bytes()=txData?.let { pulse?.applyTo(it) ?: it }
    }
    private val pacing=TxPacing()
    @Volatile private var txEpoch=0L
    private var settle:Job?=null
    @Volatile private var colors:Channel<Output>?=null
    private val demo=mutableMapOf<Int,ByteArray>()
    private val settings=Mutex()
    private val controls=Mutex()
    private var generation=0
    private var findTimeout:Job?=null
    private fun report(reason:String?)=current.update { it.copy(error=reason) }
    fun clearError()=report(null)

    private fun available():Boolean {
        val issue=when {
            adapter==null -> "此手机不支持蓝牙"
            !allowed -> if(Build.VERSION.SDK_INT>=31) "请允许访问附近设备" else "请允许定位权限"
            runCatching { adapter?.isEnabled }.getOrNull()!=true -> "请开启蓝牙"
            else -> return true
        }
        report(issue)
        return false
    }

    fun scan() {
        if(!available() || current.value.scanning) return
        if(Build.VERSION.SDK_INT<31) {
            val location=ctx.getSystemService(LocationManager::class.java)
            if(location==null || !(location.isProviderEnabled("gps") || location.isProviderEnabled("network"))) {
                report("扫描前请开启系统定位")
                return
            }
        }
        val callback=object:ScanCallback() {
            override fun onScanFailed(errorCode:Int) {
                if(scanCallback!==this) return
                stopScan()
                report("扫描失败，请稍后重试")
            }
            override fun onScanResult(callbackType:Int,result:ScanResult) {
                if(scanCallback!==this || !allowed) return
                val record=result.scanRecord ?: return
                val m=record.getManufacturerSpecificData(0x02E5)
                val tx=record.serviceUuids?.contains(ParcelUuid(txService))==true
                if(!tx && record.serviceUuids?.contains(ParcelUuid(stickService))!=true &&
                    !(m!=null && m.size==4 && m.u(0)==1 && m.u(1)<=1)) return
                val address=result.device.address
                val previous=current.value.devices.find { it.address==address }
                val name=record.deviceName ?: previous?.name ?: "11C3 V2"
                val device=StickDevice(if(tx && record.deviceName==null)"11C3" else name,address,result.rssi,tx || previous?.tx==true)
                current.update { s ->
                    s.copy(devices=if(previous==null) s.devices+device else
                        s.devices.map { if(it.address==address) device else it })
                }
            }
        }
        try {
            val service=adapter?.bluetoothLeScanner ?: error("无法扫描")
            scanner=service
            scanCallback=callback
            current.update { it.copy(scanning=true,devices=emptyList(),error=null) }
            service.startScan(null,ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),callback)
            scanTimeout=scope.launch { delay(12000); stopScan() }
        } catch(_:Exception) {
            stopScan()
            report("无法扫描，请检查蓝牙与权限")
        }
    }

    fun stopScan() {
        scanTimeout?.cancel()
        scanCallback?.let { runCatching { scanner?.stopScan(it) } }
        scanCallback=null
        scanner=null
        current.update { it.copy(scanning=false) }
    }

    private var wifiSocket:java.net.Socket?=null
    internal var lastIp=prefs.getString("txIp","192.168.4.1")!!
        private set
    internal var lastCode=""
        private set

    fun connectWifi(host:String,code:String){
        val ip=runCatching { NetProtocol.address(host) }.getOrNull()
        if(ip==null || !NetProtocol.validCode(code)){ report("请检查局域网地址和连接码");return }
        reset()
        val ticket=generation
        lastIp=host
        val cm=ctx.getSystemService(android.net.ConnectivityManager::class.java)
        val wifi=cm.allNetworks.firstOrNull {
            cm.getNetworkCapabilities(it)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)==true
        }
        if(wifi==null){report("请先将手机连接到发射板热点或同一路由器");return}
        session=scope.launch {
            for(attempt in 0..2){
                if(ticket!=generation)return@launch
                current.value=StickState(name="11C3 发射板",address=host,status=if(attempt==0)"正在连接 Wi-Fi" else "正在重连 Wi-Fi")
                val socket=java.net.Socket()
                wifiSocket=socket
                val frames=Channel<Output>(Channel.CONFLATED)
                var verified=false
                var retry=false
                try{
                    val radio=withContext(Dispatchers.IO){
                        wifi.bindSocket(socket)
                        socket.soTimeout=3500
                        socket.tcpNoDelay=true
                        socket.connect(java.net.InetSocketAddress(ip,32712),4000)
                        WifiLink(socket,code).also{it.exchange()}
                    }
                    if(ticket!=generation)return@launch
                    lastCode=code
                    prefs.edit().putString("txIp",host).remove("address").apply()
                    colors=frames
                    verified=true
                    current.update { it.copy(tx=true,wireless=true,ready=true,status="Wi-Fi 已连接",network=host) }
                    withContext(Dispatchers.IO){
                        while(isActive){
                            val data=withTimeoutOrNull(1800){frames.receive()}?.takeIf{it.epoch==txEpoch}?.bytes()
                            val start=SystemClock.elapsedRealtime()
                            if(data==null)radio.exchange() else radio.exchange(data)
                            delay((110-(SystemClock.elapsedRealtime()-start)).coerceAtLeast(0))
                        }
                    }
                }catch(e:CancellationException){throw e}
                catch(e:Exception){
                    if(ticket!=generation)return@launch
                    retry=attempt<2 && (verified || attempt>0) && e !is IllegalStateException
                    val reason=when{
                        e is IllegalStateException -> e.message
                        verified -> "Wi-Fi 连接中断"
                        else -> "连接失败，请检查 Wi-Fi、发射板地址和连接码"
                    }
                    current.value=StickState(error=if(retry)null else reason)
                }finally{
                    if(ticket==generation){colors=null;wifiSocket=null}
                    frames.close()
                    runCatching{socket.close()}
                }
                if(!retry)break
                delay(1200)
            }
        }
    }
    fun configureNetwork(lines:List<String>,code:String){
        val link=active
        if(!current.value.tx || current.value.wireless || current.value.savingNet)return
        val ticket=generation
        current.update{it.copy(savingNet=true)}
        scope.launch {
            try{
                if(link==null){
                    check(current.value.simulated)
                    delay(450)
                    val demoMode=lines.getOrNull(1)?.getOrNull(4)
                    current.update{it.copy(network=when(demoMode){'1'->"W1:192.168.4.1";'2'->"W2:192.168.1.26";else->"W0:0.0.0.0"})}
                }else{
                    val status=link.network(lines)
                    if(ticket!=generation)return@launch
                    lastCode=if(lines.first()=="NETOFF")"" else code
                    current.update{it.copy(network=status)}
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){if(ticket==generation)report(e.message?:"配网失败")}
            finally{if(ticket==generation)current.update{it.copy(savingNet=false)}}
        }
    }
    fun resume() {
        if(session?.isActive==true || current.value.simulated || !allowed) return
        prefs.getString("address",null)?.let { connect(it) }
    }
    private fun reset() {
        settle?.cancel()
        txEpoch++
        generation++
        runCatching{wifiSocket?.close()}
        wifiSocket=null
        stopScan()
        findTimeout?.cancel()
        session?.cancel()
        session=null
        colors?.close()
        colors=null
        active?.close()
        active=null
        current.value=StickState()
    }
    fun disconnect() {
        lastCode=""
        lastIp="192.168.4.1"
        prefs.edit().clear().apply()
        reset()
    }
    fun close() {
        reset()
        scope.cancel()
    }
    fun simulateTx(){
        reset()
        current.value=StickState(name="模拟发射板",address="tx-demo",network="W0:0.0.0.0",status="模拟设备",simulated=true,ready=true,tx=true,rssi=-45)
    }
    fun simulate() {
        reset()
        current.value=StickState(name="模拟荧光棒",address="demo",status="正在连接模拟设备",simulated=true)
        session=scope.launch {
            delay(450)
            current.update { it.copy(ready=true,status="模拟设备",battery=86,mv=4050,rssi=-47,
                brightness=75,motor=true,power=true,epoch=System.currentTimeMillis()/1000,
                name=demo[0x1e]?.decodeToString()?.ifBlank { "模拟荧光棒" } ?: "模拟荧光棒") }
            syncScenes()
            while(isActive) {
                delay(1000)
                current.update { it.copy(epoch=it.epoch+1) }
            }
        }
    }
    fun simulateRadio(on:Boolean) {
        current.update { if(it.simulated && it.ready) it.copy(rf=on) else it }
    }
    fun connect(address:String) {
        if(!available()) return
        val name=current.value.devices.find { it.address==address }?.name
            ?: if(prefs.getString("address",null)==address) prefs.getString("name",null) else null
        val device=runCatching { adapter?.getRemoteDevice(address) }.getOrNull()
        if(device==null) { report("未找到荧光棒，请重新扫描"); return }
        reset()
        current.value=StickState(name=name ?: "11C3 V2",address=address,status="正在连接")
        session=scope.launch {
            var retries=0
            while(isActive) {
                if(!available()) {
                    current.update { it.copy(status="未连接") }
                    break
                }
                val token=++generation
                val link=StickGatt { bytes ->
                    scope.launch {
                        if(generation==token && active!=null) {
                            if(bytes.u(0)==0x23) {
                                val record=runCatching { decodeScan(bytes) }.getOrNull()
                                current.update { it.copy(scanRecord=record) }
                            } else current.update { Wire.decode(it,bytes) }
                        }
                    }
                }
                active=link
                var reason="连接已断开"
                try {
                    link.open(ctx,device) { stage -> current.update { it.copy(status=stage) } }
                    current.update { it.copy(status="正在同步") }
                    if(link.transmitter) current.update { it.copy(tx=true) } else readStatus(link,0x16,0x25,0x27,0x24)
                    val queue=Channel<Output>(Channel.CONFLATED)
                    colors=queue
                    prefs.edit().putString("address",address).putString("name",current.value.name).apply()
                    retries=0
                    current.update { it.copy(ready=true,status="已连接",error=null) }
                    coroutineScope {
                        if(!link.transmitter) launch { syncScenes() }
                        else if(link.hasNetwork) launch {
                            while(isActive){
                                if(pacing.busy(SystemClock.elapsedRealtime()) || current.value.savingNet){
                                    delay(1000)
                                    continue
                                }
                                val status=link.network()
                                if(active===link){
                                    val host=status.substringAfter(':')
                                    if(host!="0.0.0.0") lastIp=host
                                    current.update{it.copy(network=status)}
                                }
                                delay(if(status.endsWith(":0.0.0.0") && !status.startsWith("W0"))2000 else 8000)
                            }
                        }
                        launch {
                            for(frame in queue) {
                                val snapshot=current.value
                                if(snapshot.rf || snapshot.low || snapshot.finding) continue
                                if(link.transmitter){
                                    var start=0L
                                    link.transmit {
                                        // A settings read may have held the GATT lock since dequeue.
                                        val latest=queue.tryReceive().getOrNull() ?: frame
                                        start=SystemClock.elapsedRealtime()
                                        if(latest.epoch==txEpoch && active===link)latest.bytes() else null
                                    }
                                    delay(pacing.remaining(start,SystemClock.elapsedRealtime()))
                                    continue
                                }
                                val start=SystemClock.elapsedRealtime()
                                val rgb=frame.rgb
                                // The user picks a CSV lane on the phone. Mirror it to every
                                // receiver slot without touching the persistent radio channel.
                                if(frame.word!=null) link.ack(0xd8,Wire.d8Payload(IntArray(9){frame.word}))
                                else link.ack(1,byteArrayOf((rgb shr 16).toByte(),(rgb shr 8).toByte(),rgb.toByte()))
                                if(active===link) current.update { it.copy(rgb=rgb,preset=-1) }
                                delay(33-(SystemClock.elapsedRealtime()-start))
                            }
                        }
                        launch {
                            var tick=0
                            while(isActive) {
                                if(tick%10==0 && (!link.transmitter || !pacing.busy(SystemClock.elapsedRealtime()))) {
                                    val signal=link.signal()
                                    if(active===link && signal<0) current.update { it.copy(rssi=signal) }
                                    if(tick>0 && !link.transmitter) readStatus(link,0x16)
                                }
                                delay(1500)
                                if(!link.transmitter) readStatus(link,0x27,0x25)
                                tick++
                            }
                        }
                        error(link.ended.await())
                    }
                } catch(e:CancellationException) { throw e }
                catch(e:Exception) {
                    reason=if(e is IllegalStateException) e.message ?: "连接失败" else "连接异常，请检查权限或固件版本"
                } finally {
                    if(active===link) {
                        colors?.close()
                        colors=null
                        active=null
                        link.close()
                        current.update { StickState(name=it.name,address=address,scanning=it.scanning,
                            devices=it.devices,status="未连接",error=reason) }
                    }
                }
                if(++retries>5) break
                current.update { it.copy(status="正在重连") }
                delay(1000L shl retries.coerceAtMost(4))
            }
        }
    }

    private suspend fun readStatus(link:StickGatt,vararg commands:Int) {
        for(cmd in commands) {
            val data=link.request(cmd)
            check(active===link) { "设备已切换" }
            current.update { Wire.decode(it,data) }
        }
    }
    private suspend fun <T> selected(block:suspend (StickGatt?)->T):T {
        val snapshot=current.value
        check(snapshot.ready) { "请先连接荧光棒" }
        return withContext(Dispatchers.Main.immediate) {
            val token=generation
            check(current.value.ready && current.value.address==snapshot.address) { "设备已切换" }
            val link=if(snapshot.simulated) null else checkNotNull(active) { "请重新连接" }
            val result=block(link)
            check(token==generation && current.value.ready) { "设备已断开" }
            result
        }
    }
    private fun control(block:suspend (StickGatt?)->Unit) {
        val snapshot=current.value
        scope.launch {
            if(!snapshot.ready || snapshot.address!=current.value.address) return@launch
            try { selected(block) }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                if(snapshot.address==current.value.address) report(e.message ?: "操作失败")
            }
        }
    }
    internal fun cancelPreview(address:String) {
        if(current.value.address!=address)return
        settle?.cancel()
        txEpoch++
        colors?.tryReceive()
    }
    fun setTarget(target:TxTarget){
        if(!current.value.tx)return
        settle?.cancel()
        txEpoch++
        colors?.tryReceive()
        current.update { it.copy(target=target,power=false) }
    }
    internal fun txUpdate(rgb:Int,fx:Int,level:Int,on:Boolean,manual:Boolean=false,pulse:Pulse?=null){
        val s=current.value
        if(!s.tx || !s.ready)return
        current.update{it.copy(rgb=rgb,effect=fx,brightness=level,power=on)}
        if(!s.simulated && (on || s.power)){
            val queue=colors ?: return
            val frame=Output(rgb,txData=s.target.packet(rgb,fx,if(on)level else 0),epoch=txEpoch,pulse=pulse)
            pacing.input(SystemClock.elapsedRealtime())
            queue.trySend(frame)
            settle?.cancel()
            // Only a settled manual colour (motor byte zero) gets one extra
            // chance over one-way RF. Never repeat a timed score frame.
            if(manual) settle=scope.launch {
                delay(230)
                if(queue===colors && current.value.ready && frame.epoch==txEpoch) queue.trySend(frame)
            }
        }
    }
    fun color(rgb:Int) = output(Output(rgb and 0xffffff))
    fun scoreFrame(rgb:Int, function:Int) {
        val word=Wire.d8Word(rgb,function)
        output(Output(Wire.d8Color(word),word))
    }
    private fun output(frame:Output) {
        val s=current.value
        if(!s.ready || s.rf || s.low || s.finding) return
        val value=frame.rgb
        if(s.simulated) current.update { if(it.simulated) it.copy(preset=-1,rgb=value) else it }
        else colors?.trySend(frame)
    }
    private fun adjust(cmd:Int,value:Int,change:(StickState)->StickState) = control { link ->
        if(link==null) current.update(change)
        else controls.withLock {
            if(active!==link) return@withLock
            val state=current.value
            if((cmd==2 && state.brightness==value) || (cmd==3 && state.power==(value==1) && !state.finding) ||
                (cmd==9 && state.preset==value)) return@withLock
            if(cmd==9 || cmd==3) colors?.tryReceive()
            link.ack(cmd,byteArrayOf(value.toByte()))
            readStatus(link,0x25)
            val s=current.value
            check(when(cmd) {
                3 -> s.power==(value==1)
                9 -> s.preset==value
                else -> s.brightness==value
            }) { if(s.low) "电量不足，请先充电" else "操作未生效" }
        }
    }
    fun power(on:Boolean)=adjust(3,if(on) 1 else 0) { it.copy(power=on,finding=it.finding && on) }
    fun brightness(percent:Int)=adjust(2,percent.coerceIn(0,100)) { it.copy(brightness=percent.coerceIn(0,100)) }
    fun preset(id:Int)=adjust(9,id.coerceIn(0,4)) { it.copy(preset=id.coerceIn(0,4)) }
    fun release()=control { link ->
        if(link==null) current.update { it.copy(rf=false) }
        else {
            link.ack(0x28,byteArrayOf(1))
            readStatus(link,0x27,0x25)
            check(!current.value.rf) { "仍由场控接管，请重试" }
        }
    }
    suspend fun readScan()=selected { link ->
        if(link==null) current.update { it.copy(scanRecord=ScanRecord(System.currentTimeMillis()/1000-600,
            listOf(AccessPoint("02:00:00:00:00:01",-45),AccessPoint("02:00:00:00:00:02",-68)))) }
        else {
            readStatus(link,0x24)
            if(current.value.scanCount>0) link.ack(0x22,byteArrayOf())
            else current.update { it.copy(scanRecord=null) }
        }
    }
    suspend fun refresh()=selected { link ->
        if(link!=null) readStatus(link,0x16,0x24,0x25,0x27)
    }
    suspend fun syncTime()=selected { link ->
        val now=System.currentTimeMillis()/1000
        if(link==null) current.update { it.copy(epoch=now) }
        else {
            link.ack(10,ByteArray(4) { (now shr (8*it)).toByte() })
            readStatus(link,0x24)
            check(current.value.epoch in now..now+8) { "校时失败" }
        }
    }
    suspend fun find(on:Boolean)=selected { link ->
        if(link==null) {
            findTimeout?.cancel()
            current.update { it.copy(finding=on) }
            if(on) findTimeout=scope.launch {
                delay(5000)
                current.update { it.copy(finding=false) }
            }
        } else {
            link.ack(0x11,byteArrayOf(if(on) 1 else 0))
            readStatus(link,0x25)
        }
    }
    suspend fun motor(on:Boolean)=selected { link ->
        if(link==null) current.update { it.copy(motor=on) }
        else {
            // Omitting duty is essential: firmware otherwise overwrites four events.
            link.ack(0x12,byteArrayOf(if(on) 1 else 0))
            readStatus(link,0x25)
            check(current.value.motor==on) { "振动开关未生效" }
        }
    }

    private suspend fun read(link:StickGatt?,key:Int):ByteArray {
        if(link==null) return (demo[key] ?: demoKey(key)).copyOf()
        return Wire.value(key,link.request(0x18,byteArrayOf(key.toByte())))
    }
    fun cacheScene(key:Int,data:ByteArray) {
        if(key !in 0x3a..0x40 && key!=0x1c && key!=0x36 && key!=1) return
        current.update { s ->
            if(!s.ready || s.scenes[key]?.contentEquals(data)==true) s
            else s.copy(scenes=s.scenes+(key to data.copyOf()))
        }
    }
    private suspend fun syncScenes() {
        // Older firmware replies with an empty value for unknown keys. Never write a default.
        for(key in listOf(1,0x1c,0x36,0x3f,0x3a,0x3b,0x3c,0x3d)) {
            try {
                val bytes=readKey(key)
                checkedValue(key,bytes)
                cacheScene(key,bytes)
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { if(key==0x3f || !current.value.ready) return }
        }
    }
    suspend fun readKey(key:Int)=selected { link -> read(link,key) }
    private var colorRevision=0L
    fun presetTint(id:Int,rgb:Int) {
        val revision=++colorRevision
        val token=generation
        control { link ->
            delay(180)
            fun valid():Boolean {
                val s=current.value
                return token==generation && revision==colorRevision && s.ready &&
                    s.preset==id && !s.rf && !s.low && !s.finding
            }
            if(!valid()) return@control
            val key=0x39+id
            settings.withLock {
                if(!valid()) return@withLock
                val source=read(link,key)
                if(valid()) persist(link,key,source,recolorPreset(id,source,rgb))
            }
        }
    }

    suspend fun writeKey(key:Int,value:ByteArray)=selected { link ->
        settings.withLock { persist(link,key,read(link,key),value) }
    }
    private suspend fun persist(link:StickGatt?,key:Int,source:ByteArray,value:ByteArray) {
        require(key!=0x3f)
        checkedValue(key,value)
        if(key==0x1f) require(value.wordAt(0)<=1000)
        if(source.contentEquals(value)) {
            cacheScene(key,value)
            return
        }
        if(link==null) demo[key]=value.copyOf()
        else link.ack(0x17,byteArrayOf(key.toByte(),value.size.toByte())+value)
        check(read(link,key).contentEquals(value)) { "保存后与设备读数不一致，请刷新" }
        cacheScene(key,value)
        if(key==0x1e && link===active) {
            val name=value.decodeToString().ifBlank { if(link==null) "模拟荧光棒" else "11C3 V2" }
            current.update { it.copy(name=name) }
            if(link!=null) prefs.edit().putString("name",name).apply()
        }
    }
}
