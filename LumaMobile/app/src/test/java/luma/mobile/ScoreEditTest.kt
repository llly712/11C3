package luma.mobile

import java.io.StringWriter
import org.junit.Assert.*
import org.junit.Test

class ScoreEditTest {
    private fun Score.roundTrip(external:Boolean):Score {
        val out = StringWriter()
        encode(out,external)
        return ScoreCsv.read(out.toString().reader())
    }
    @Test fun internalPreservesTransitions() {
        val score=blankScore(false).resizeCue(0,3000).roundTrip(false)
        assertEquals(6000,score.duration)
        assertEquals(3,score.cues.size)
        assertEquals(1,score.cues.first().fadeMask)
        assertEquals(mixRgb(0x66ccff,0xf099ff,.5),score.color(1500,0))
    }
    @Test fun editChannels() {
        val original=blankScore(true)
        val first=original.cues.first().copy(functions=IntArray(10){it%4})
        val score=original.replaceCue(0,first).insertCue(0,3,false).roundTrip(false)
        assertEquals(10,score.channels)
        assertEquals(0xff99cc,score.cues[1].colors[3])
        assertEquals(0x66ccff,score.cues[1].colors[4])
        assertArrayEquals(first.functions,score.cues[1].functions)
        assertEquals(5500,score.duration)
        val external=score.roundTrip(true)
        assertEquals(score.duration,external.duration)
        assertArrayEquals(first.functions,external.cues[0].functions)
    }
    @Test fun sparseSources() {
        val score=ScoreCsv.read("frame_time_ms,ch7_function,ch7_red,ch7_green,ch7_blue\n0,2,1,2,3".reader()).roundTrip(true)
        assertEquals(7,score.label(0))
        assertEquals(2,score.cues.first().functions[0])
        assertEquals(0x112233,score.color(0,0))
    }
    @Test fun sampleFade() {
        val score=blankScore(false)
        val exported=score.roundTrip(true)
        assertEquals(61,exported.cues.size)
        assertTrue(exported.cues.all { it.duration>=50 })
        assertEquals(score.duration,exported.duration)
        assertTrue(exported.cues.all { it.fadeMask==0 && it.colors[0]==score.color(it.at,0) })
    }
    @Test fun copyDeleteResize() {
        val score=blankScore(false)
        val changed=score.insertCue(1,0,true).removeCue(2).resizeCue(1,100)
        assertEquals(3100,changed.duration)
        assertEquals(1600,changed.cues.last().at)
        assertThrows(IllegalArgumentException::class.java){changed.resizeCue(1,-1)}
    }
}
