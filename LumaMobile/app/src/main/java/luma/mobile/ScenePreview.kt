package luma.mobile

/** The local effect clock is independent of the device. Never write these display fallbacks. */
internal class ScenePreview(options: Map<Int, ByteArray>) {
    private fun ByteArray.u8(index: Int) = this[index].toInt() and 255
    private fun ByteArray.le(index: Int) = u8(index) or (u8(index+1) shl 8)
    private inline fun pack(component: (Int) -> Int) =
        (component(0) shl 16) or (component(1) shl 8) or component(2)

    private val speed = options[0x1c]?.singleOrNull()?.toInt()?.and(255)?.takeIf { it>=10 } ?: 100
    private val gain = ((options[0x36]?.singleOrNull()?.toInt()?.takeIf { it in 0..100 } ?: 100)*255+50)/100
    private val maxLevel = options[1]?.singleOrNull()?.toInt()?.takeIf { it in 0..100 } ?: 100
    private val breath = options[0x3a]?.takeIf {
        it.size==6 && it.le(3) in 300..60000 && it.u8(5)<=100
    } ?: byteArrayOf(-1,120,40,-48,7,0)
    private val rainbow = options[0x3b]?.takeIf {
        it.size==16 && it.le(0) in 300..60000 && it.u8(2)<=1 && (it.u8(3)==0 || it.u8(3) in 2..4)
    } ?: byteArrayOf(0,8,0,0)
    private val cheer = options[0x3c]?.takeIf {
        it.size==16 && it.le(0) in 100..10000 && it.u8(2) in 1..4 && it.u8(3)<=16
    } ?: byteArrayOf(-6,0,4,2,-1,0,0,0,-1,0,0,0,-1,-1,-1,0)
    private val flash = options[0x3d]?.takeIf {
        it.size==6 && it.le(3) in 100..10000 && it.u8(5) in 1..99
    } ?: byteArrayOf(-1,-1,-1,100,0,40)

    private fun wheel(pos: Int): Int {
        val p=255-pos
        return when {
            p<85 -> (255-p*3 shl 16) or (p*3)
            p<170 -> ((p-85)*3 shl 8) or ((170-p)*3)
            else -> ((p-170)*3 shl 16) or ((255-p)*3 shl 8)
        }
    }

    /** Logical RGB before global white balance. Integer truncation follows effect.c and scale_channel. */
    fun frame(preset: Int, elapsedMs: Long, brightness: Int=100, softenFlash: Boolean=false): Int {
        val t=(elapsedMs.coerceAtLeast(0)*speed/100) and 0xffffffffL
        val rgb=when(preset) {
            1 -> {
                val period=breath.le(3)
                val phase=(t%period).toInt()
                val floor=breath.u8(5)
                val level=floor*period+2*minOf(phase,period-phase)*(100-floor)
                pack { breath.u8(it)*level/(100*period) }
            }
            2 -> {
                val period=rainbow.le(0)
                var phase=(t%period).toInt()
                val count=rainbow.u8(3)
                if(rainbow.u8(2)!=0 && phase>0) phase=period-phase
                if(count==0) wheel(phase*256/period)
                else {
                    val k=phase*count/period
                    val frac=phase*count%period
                    val src=4+3*k
                    val dst=4+3*((k+1)%count)
                    pack { (rainbow.u8(src+it)*(period-frac)+rainbow.u8(dst+it)*frac)/period }
                }
            }
            3 -> {
                val index=4+3*((t/cheer.le(0))%cheer.u8(2)).toInt()
                pack { cheer.u8(index+it) }
            }
            4 -> {
                val period=flash.le(3)
                val duty=flash.u8(5)
                if(softenFlash) {
                    // Stretch rapid strobes to a gentle, low-contrast pulse on the screen only.
                    val ms=maxOf(850,period*100/speed)
                    val wave=kotlin.math.cos(2.0*Math.PI*(elapsedMs%ms)/ms)
                    val factor=.58+.0028*duty+.14*wave
                    pack { (flash.u8(it)*factor).toInt() }
                } else if(t%period*100 < period*duty) pack { flash.u8(it) } else 0
            }
            else -> 0
        }
        val b=brightness.coerceIn(0,maxLevel)
        return pack { ((rgb ushr (16-it*8)) and 255)*gain/255*b/100 }
    }
}
