package luma.mobile

internal class Pulse(private val percent:Int) {
    private val unused=java.util.concurrent.atomic.AtomicBoolean(true)
    fun cancel(){ unused.set(false) }
    fun applyTo(bytes:ByteArray):ByteArray {
        if(percent==0 || !unused.compareAndSet(true,false)) return bytes
        return bytes.clone().also {
            it[11]=(motorLevel(percent) shl 4).toByte()
            it[14]=(2..13).sumOf { n -> it.u(n) }.toByte()
        }
    }
}

data class TxTarget(val kind:Int=0,val id:Int=0){
    init { require(kind in 0..2 && id in 0..65535 && (kind!=0 || id==0)) }
    val label get()=when(kind){1->"分区 $id";2->"单棒 %04X".format(id);else->"全部荧光棒"}
    fun packet(rgb:Int,fx:Int,level:Int,ms:Int=0):ByteArray{
        require(level in 0..100 && fx in 0..11 && ms in 0..65535)
        // Zero brightness means 100 on the receiver. Force static black, including rainbow.
        val color=if(level==0)0 else rgb
        val mode=if(level==0)0 else fx
        val out=octets(0xeb,0x90,11,0xd9,kind*64+mode*4,id shr 8,id,
            color shr 16,color shr 8,color,level.coerceAtLeast(1),0,ms,ms shr 8,0,0xed)
        out[14]=(2..13).sumOf { out.u(it) }.toByte()
        return out
    }
}
