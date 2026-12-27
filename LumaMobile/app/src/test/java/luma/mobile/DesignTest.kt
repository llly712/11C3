package luma.mobile

import java.io.StringWriter
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class DesignTest {
    @Test fun recordBoundaries(){
        val one=octets(0x23,1,2,3,4,1,2,10,11,12,13,14,196)
        val r=decodeScan(one)
        assertEquals(0x04030201L,r.time)
        assertEquals(AccessPoint("02:0A:0B:0C:0D:0E",-60),r.points.single())
        assertEquals(8,decodeScan(ByteArray(62).apply{this[0]=35;this[5]=8}).points.size)
        assertThrows(IllegalArgumentException::class.java){decodeScan(one.copyOf(12))}
        assertThrows(IllegalArgumentException::class.java){decodeScan(ByteArray(69).apply{this[0]=35;this[5]=9})}
        assertTrue(decodeScan(octets(35,0,0,0,0,0)).points.isEmpty())
        assertEquals(8,Wire.decode(StickState(),ByteArray(16).apply{this[0]=36;this[15]=8}).scanCount)
    }
    @Test fun pulseConsumedOnlyOnce(){
        val p=Pulse(60)
        val b=TxTarget().packet(0x123456,0,40)
        val first=p.applyTo(b)
        assertEquals(0x90,first.u(11))
        assertEquals((2..13).sumOf{first.u(it)} and 255,first.u(14))
        assertEquals(0,p.applyTo(b).u(11))
        val cancelled=Pulse(100)
        cancelled.cancel()
        assertEquals(0,cancelled.applyTo(b).u(11))
    }
    @Test fun brightnessVibrationRoundTrip(){
        for(multi in listOf(true,false)){
            val s=blankScore(multi)
            val next=s.replaceCue(0,s.cues.first().copy(brightness=40,vibration=71))
            assertEquals(0,next.insertCue(0,0,false).cues[1].vibration)
            assertEquals(71,next.insertCue(0,0,true).cues[1].vibration)
            for(external in listOf(true,false)){
                val writer=StringWriter()
                next.encode(writer,external)
                val decoded=ScoreCsv.read(writer.toString().reader())
                assertEquals(1,decoded.cues.count{it.vibration>0})
                assertEquals(71,decoded.cues.first().vibration)
                assertEquals(40,decoded.cues.first().brightness)
                assertEquals(mixRgb(0,0x66ccff,.4),decoded.color(0,0))
                assertEquals(100,decoded.cues.last().brightness)
            }
        }
        assertThrows(IllegalArgumentException::class.java){
            ScoreCsv.read("time_ms,color,vibration_pct\n0,#ffffff,101".reader())
        }
    }
    @Test fun fftPulses(){
        val a=Spectrum(44100)
        repeat(44100*12){i->
            a.push(if(i%22050<4410)sin(2*PI*120*i/44100) else 0.0)
        }
        val f=a.finish()
        assertEquals(12000,f.duration)
        assertTrue(f.beats.size in 20..25)
        for(style in 0..2){
            val s=design(f,listOf(0x66ccff,0xff6699),style,35)
            assertEquals(f.beats.size,s.cues.count{it.vibration==35})
            assertTrue(s.cues.indices.all{s.span(it)>0})
            assertTrue(s.cues.map{it.brightness}.distinct().size>2)
        }
    }
    @Test fun noSilentScore(){
        val a=Spectrum(16000)
        repeat(16000){a.push(0.0)}
        assertThrows(IllegalArgumentException::class.java){a.finish()}
    }
    @Test fun extractsVisiblePixels(){
        val sky=0xff66ccff.toInt()
        assertEquals(listOf(0x66ccff,0xff6600),dominant(intArrayOf(sky,sky,0xffff6600.toInt(),0)))
    }
    @Test fun endpointOnly(){
        assertTrue(validEndpoint("https://example.org/v1/chat/completions"))
        for(url in listOf("http://example.org/chat/completions","https://key@example.org/chat/completions","https://example.org/v1/chat/completions?key=a"))
            assertFalse(validEndpoint(url))
    }
}
