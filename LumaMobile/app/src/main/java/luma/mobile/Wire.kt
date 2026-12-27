package luma.mobile

data class StickDevice(val name:String, val address:String, val rssi:Int,val tx:Boolean=false)

data class AccessPoint(val bssid:String,val signal:Int)
data class ScanRecord(val time:Long,val points:List<AccessPoint>)
internal fun decodeScan(data:ByteArray):ScanRecord {
    require(data.size>=6 && data.u(0)==0x23)
    val n=data.u(5)
    require(n<=8 && data.size==6+7*n)
    return ScanRecord((0..3).sumOf { data.u(1+it).toLong() shl (8*it) },
        List(n){i ->
            val start=6+i*7
            AccessPoint((0..5).joinToString(":"){data.u(start+it).toString(16).padStart(2,'0').uppercase()},data[start+6].toInt())
        })
}

data class StickState(
    val scanRecord:ScanRecord?=null,val scanCount:Int=-1,
    val name:String="选择荧光棒", val address:String="", val ready:Boolean=false,
    val simulated:Boolean=false, val status:String="未连接", val error:String?=null,
    val scanning:Boolean=false, val devices:List<StickDevice> = emptyList(),
    val rssi:Int=0, val battery:Int=-1, val mv:Int=0, val charge:Int=0,
    val rf:Boolean=false, val power:Boolean=false, val brightness:Int=100,
    val rgb:Int=0x66CCFF, val preset:Int=-1, val motor:Boolean=false,
    val low:Boolean=false, val finding:Boolean=false, val epoch:Long=0,
    val wireless:Boolean=false,val network:String="",val savingNet:Boolean=false,
    val tx:Boolean=false,val target:TxTarget=TxTarget(),val effect:Int=0,
    val scenes:Map<Int,ByteArray> = emptyMap()
)

internal fun ByteArray.u(i:Int) = this[i].toInt() and 255

internal object Wire {
    // main.c accepts exactly nine big-endian words with no optional prefix or phase.
    // With the TLV header this fits the default 20-byte ATT write, with no fragmentation.
    fun d8Word(rgb:Int, function:Int):Int {
        require(function in 0..15)
        fun nibble(shift:Int)=(((rgb ushr shift) and 255)+8)/17
        return (function shl 12) or (nibble(16) shl 8) or (nibble(8) shl 4) or nibble(0)
    }
    fun d8Color(word:Int):Int =
        (((word ushr 8) and 15)*17 shl 16) or (((word ushr 4) and 15)*17 shl 8) or ((word and 15)*17)

    fun d8Payload(words:IntArray):ByteArray {
        require(words.size==9 && words.all { it in 0..65535 })
        return ByteArray(18) { i ->
            val word=words[i/2]
            (if(i%2==0) word ushr 8 else word).toByte()
        }
    }

    fun acceptsReply(cmd:Int) = cmd in 1..0x28 || cmd==0xd8

    fun packet(cmd:Int, payload:ByteArray=byteArrayOf()):ByteArray {
        // Android assembles ATT packets. The stick accepts one complete command per write.
        require(cmd in 0..255 && payload.size <= 18) { "指令过长" }
        return byteArrayOf(cmd.toByte(),payload.size.toByte()) + payload
    }

    fun value(key:Int, data:ByteArray):ByteArray {
        require(data.size in 3..20 && data.u(0)==0x18 && data.u(1)==key &&
            data.u(2)==data.size-3 && (data.size>3 || key==0x1E)) { "未读到此设置" }
        return data.copyOfRange(3,data.size)
    }

    fun decode(state:StickState, data:ByteArray):StickState {
        require(data.isNotEmpty())
        return when(data.u(0)) {
            0x16,0x31 -> {
                require(data.size==(if(data.u(0)==0x16) 13 else 5))
                state.copy(battery=data.u(1).takeIf { it<=100 } ?: -1,
                    mv=data.u(2)+256*data.u(3),charge=data.u(4))
            }
            0x24 -> {
                require(data.size==16)
                state.copy(scanCount=data.u(15),epoch=(0..3).sumOf { data.u(1+it).toLong() shl (8*it) })
            }
            0x25 -> {
                require(data.size==11 && data.u(8)<=100 && data.u(3)<=1 && data.u(4)<=4)
                state.copy(power=data.u(1)==1,motor=data.u(2)==1,
                    preset=if(data.u(3)==1) -1 else data.u(4),
                    rgb=if(data.u(3)==1) data.u(5)*65536+data.u(6)*256+data.u(7) else state.rgb,
                    brightness=data.u(8),low=data.u(9)==1,finding=data.u(10)==1)
            }
            0x27 -> {
                require(data.size==20)
                state.copy(rf=data.u(1) and 2 != 0)
            }
            else -> error("无法识别荧光棒状态")
        }
    }
}
