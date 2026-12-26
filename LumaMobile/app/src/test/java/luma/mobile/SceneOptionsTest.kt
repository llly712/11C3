package luma.mobile

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SceneOptionsTest {
    @Test fun allDefaultsAndInvalidFields() {
        for(k in 0x3a..0x40) {
            val data=demoKey(k)
            assertArrayEquals(data,checkedValue(k,data))
            assertThrows(IllegalArgumentException::class.java){ checkedValue(k,data.copyOf(data.size-1)) }
        }
        for((key,offset,x) in listOf(Triple(0x3a,5,101),Triple(0x3b,3,1),Triple(0x3b,2,2),
            Triple(0x3c,3,17),Triple(0x3d,5,0),Triple(0x3f,4,2),Triple(0x40,11,5))) {
            assertThrows(IllegalArgumentException::class.java) {
                checkedValue(key,demoKey(key).apply { this[offset]=x.toByte() })
            }
        }
        assertThrows(IllegalArgumentException::class.java){
            checkedValue(0x3e,word(30)+word(300)+word(200)+word(500))
        }
    }
    @Test fun stagesAndRadio() {
        fun state(floor:Int,active:Boolean,idle:Long)=simulatedStandby(floor,active,false,demoKey(0x3e),true,idle)
        assertEquals(0,state(0,true,0).u(0))
        assertEquals(1,state(1,true,0).u(0))
        assertEquals(2,state(2,true,0).u(0))
        assertEquals(400,state(0,false,1799).wordAt(2))
        assertEquals(2000,state(0,false,1800).wordAt(2))
        assertEquals(0,state(0,false,1800).u(5))
    }
    @Test fun mappingWritesOnlyTargetAndStatusIsReadOnly() = runBlocking {
        val original=ByteArray(12){(it%5).toByte()}
        val changed=original.clone().apply{this[11]=4}
        var count=0
        saveEdits(mapOf(64 to original),mapOf(64 to changed),{original}){ _,value ->
            assertArrayEquals(original.copyOf(11),value.copyOf(11))
            count++
        }
        assertTrue(runCatching {saveEdits(emptyMap(),mapOf(63 to demoKey(63)),{byteArrayOf()}){_,_->count++}}.isFailure)
        assertEquals(1,count)
    }
    @Test fun convertingToTenLanesPreservesEdits() {
        val score=blankScore(false).resizeCue(0,2300)
        val converted=score.expandChannels()
        assertEquals(score.duration,converted.duration)
        assertEquals(2300,converted.span(0))
        assertEquals(1023,converted.cues.first().fadeMask)
        assertEquals(0x66ccff,converted.color(0,9))
    }
}
