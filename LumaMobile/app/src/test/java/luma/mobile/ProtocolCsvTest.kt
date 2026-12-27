package luma.mobile

import org.junit.Assert.*
import org.junit.Test
import java.io.StringWriter

class ProtocolCsvTest {
    private fun Score.export(external:Boolean=true)=StringWriter().also{encode(it,external)}.toString()
    private val source=Score(listOf(Cue(0,intArrayOf(0x66ccff),brightness=62,vibration=40)),1500)
    @Test fun d9MatchesWindows(){
        val d9=source.forGenerator(ScoreFormat.D9)
        val saved=ScoreCsv.read(d9.export(false).reader())
        assertEquals(ScoreFormat.D9,saved.format)
        val external=saved.export()
        assertTrue(external.trim().endsWith(",62,6,0,D9,D9 00 00 00 66 CC FF 3E 60 DC 05 1F"))
        assertEquals(40,ScoreCsv.read(external.reader()).cues.single().vibration)
        assertEquals(ScoreFormat.D9,saved.resizeCue(0,1000).insertCue(0,0,true).removeCue(1).format)
    }
    @Test fun d8NeverCarriesPulse(){
        val d8=source.replaceCue(0,source.cues.first().copy(brightness=100)).forGenerator(ScoreFormat.D8)
        assertEquals(0,d8.cues.single().vibration)
        val csv=d8.export()
        assertTrue(csv.trim().endsWith(",100,0,0,D8,D8 06 CF 06 CF 06 CF 06 CF 06 CF 06 CF 06 CF 06 CF 06 CF 00 EB"))
        val restored=ScoreCsv.read(csv.reader())
        assertEquals(9,restored.channels)
        assertEquals(ScoreFormat.D8,restored.format)
    }
    @Test fun liveScrubHasNoVibration(){
        val live=previewFrame(source,0,0,300,false,0xff0000,50)
        assertEquals(0x800000,live.color)
        assertEquals(0,live.vibration)
        val playing=previewFrame(source,0,0,0,true,0xffffff,50)
        assertEquals(40,playing.vibration)
        assertEquals(source.color(0,0),playing.color)
        assertEquals(0,previewFrame(source,0,0,1500,true,0,0).vibration)
    }
    @Test fun zeroRemainsDark(){
        val dark=source.replaceCue(0,source.cues.first().copy(brightness=0,vibration=0)).forGenerator(ScoreFormat.D9)
        assertTrue(dark.export().contains(",D9,D9 00 00 00 00 00 00 01 00 DC 05 "))
    }
}
