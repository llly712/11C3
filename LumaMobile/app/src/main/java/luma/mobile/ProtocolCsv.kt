package luma.mobile

import java.io.Writer
import kotlin.math.roundToInt

internal enum class ScoreFormat { RGB,D8,D9 }

internal fun Score.forGenerator(format:ScoreFormat):Score {
    if(format!=ScoreFormat.D8)return Score(cues,duration,labels,format)
    return Score(cues.map { c->
        val rgb=Wire.d8Color(Wire.d8Word(c.colors[0],0))
        c.copy(colors=IntArray(9){rgb},functions=IntArray(9),vibration=0,
            fadeMask=if(c.fadeMask and 1!=0)511 else 0)
    },duration,(0..8).toList(),format)
}

internal fun motorLevel(percent:Int)=if(percent==0)0 else (percent*15/100.0).roundToInt().coerceIn(1,15)

// Same columns as the public LumaWindows score.write_csv. Only CSV export
// uses air bytes. A transmitter connection always uses its own transport.
internal fun Score.writeProtocol(writer:Writer,track:Int){
    val out=writer.buffered()
    val d9=format==ScoreFormat.D9
    out.write("time_ms,duration_ms,fade_mask")
    if(d9)out.write(",r,g,b,function")
    else for(i in 0..8)out.write(",ch${i}_function,ch${i}_red,ch${i}_green,ch${i}_blue")
    out.write(",brightness_pct,motor_level,motor_hold,protocol,frame_hex\n")
    val hex=Array(256){it.toString(16).uppercase().padStart(2,'0')}
    cues.forEachIndexed { i,c ->
        val length=span(i).coerceAtLeast(1)
        out.write("${c.at},$length,")
        val bytes=if(d9){
            val rgb=c.colors[track]
            val motor=motorLevel(c.vibration)
            val fn=c.functions[track].takeIf { it in 0..11 } ?: 0
            val hold=c.hold && motor>0
            val ms=minOf(length,65535)
            out.write("${(c.fadeMask shr track) and 1},${rgb shr 16},${rgb shr 8 and 255},${rgb and 255},$fn,")
            out.write("${c.brightness},$motor,${if(hold)1 else 0},D9,")
            val raw=if(c.brightness==0)0 else rgb
            octets(0xd9,if(c.brightness==0)0 else fn shl 2,0,0,raw shr 16,raw shr 8,raw,
                c.brightness.coerceAtLeast(1),motor*16+if(hold)1 else 0,ms,ms shr 8)
        }else{
            out.write((c.fadeMask and 511).toString())
            val words=IntArray(9){ch->
                val slot=ch.takeIf{it<channels} ?: 0
                val w=Wire.d8Word(c.lit(c.colors[slot]),c.functions[slot])
                for(shift in 12 downTo 0 step 4)out.write(",${w shr shift and 15}")
                w
            }
            out.write(",100,0,0,D8,")
            octets(0xd8)+Wire.d8Payload(words)+octets(0)
        }
        val checksum=(0x96+bytes.sumOf{it.toInt() and 255}) and 255
        out.write(bytes.joinToString(" "){hex[it.toInt() and 255]}+" "+hex[checksum]+"\n")
    }
    out.flush()
}
