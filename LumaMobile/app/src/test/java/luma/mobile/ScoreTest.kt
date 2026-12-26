package luma.mobile

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ScoreTest {
    private fun read(s:String) = ScoreCsv.read(s.reader())

    @Test fun loopSpeedAndDroppedFrames() {
        val clock = Playhead(0L)
        assertEquals(125,clock.advance(100000000,0,1.25f,1000,false,false))
        assertEquals(125,clock.advance(2100000000,125,2f,1000,true,false))
        assertEquals(640,clock.advance(2200000000,640,1f,1000,false,true))
        assertEquals(690,clock.advance(2300000000,640,.5f,1000,false,false))
        assertEquals(1000,clock.advance(3900000000,690,1f,1000,false,false))
    }
    @Test fun fractionalTimeDoesNotDrift() {
        val clock = Playhead(0L)
        var pos = 0
        repeat(3000) {
            pos = clock.advance((it+1)*33333333L,pos,.75f,100000,false,false)
        }
        assertEquals(74999,pos)
    }
    @Test fun exportedRgb() {
        val data = read("\uFEFFtime_ms,duration_ms,color\n300,700,#11CCFF\n10,290,333333")
        assertEquals(1000,data.duration)
        assertEquals(0,data.color(9,0))
        assertEquals(0x333333,data.color(299,0))
        assertEquals(0x11ccff,data.color(300,0))
    }
    @Test fun rgbComponents() {
        assertEquals(0xff0001,read("0,255,0,1").color(0,0))
        assertEquals(0xff0001,read("time_s;R;G;B\n0.4;255;0;1").color(400,0))
        assertEquals(0xff0001,read("time,rgb\n1,\"255,0,1\"").color(1,0))
        assertEquals(0x00ff01,read("time,rgb\n1,#ff0001\n1,00FF01").color(1,0))
    }
    @Test fun lumaFlow47() {
        val header = List(10) { "ch${it}_function,ch${it}_red,ch${it}_green,ch${it}_blue" }.joinToString(",")
        val line = List(10) { "3,$it,15,0" }.joinToString(",")
        val data = read("frame_id,frame_type,frame_time_ms,frame_time_hhmmss,$header,padding,checksum,marker\n" +
            "1,color,0,0,$line,0,0,Start\n2,color,33,0,$line,0,0,End")
        assertEquals(66,data.duration)
        assertEquals(10,data.channels)
        assertEquals(0x99ff00,data.color(32,9))
    }
    @Test fun rejectCorrupt() {
        for (bad in listOf("","time,color","time,color\n1,red","time,color\n-1,#ff0000","0,0,0,256",
            "frame_time_ms,ch0_red,ch0_green,ch0_blue\n0,0,16,0")) {
            assertTrue(runCatching { read(bad) }.isFailure)
        }
    }
    @Test fun builtIns() {
        assertEquals(6,demoScores.size)
        for (score in demoScores.values) {
            val values = (0 until score.duration step 33).map { score.color(it,0) }
            assertTrue(values.all { it in 0..0xffffff })
            assertTrue(values.distinct().size >= 6)
        }
        assertEquals(0x336680,mixRgb(0,0x66ccff,0.5))
    }
    @Test fun desktopExamplesWhenPresent() {
        val dir = File("../../LumaConsole/示例节目")
        org.junit.Assume.assumeTrue(dir.isDirectory)
        val samples = dir.listFiles()!!.filter { it.extension == "csv" }.map { ScoreCsv.read(it.reader()) }
        assertTrue(samples.any { it.channels == 10 })
        assertTrue(samples.any { it.channels == 1 })
    }
}
