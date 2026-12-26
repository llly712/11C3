package luma.mobile

import org.junit.Assert.*
import org.junit.Test

class PresetColorTest {
    @Test fun preserveTimingAndOtherStops() {
        for(id in 1..4) {
            val data=demoKey(0x39+id)
            if(id==2) data[3]=4
            val before=data.copyOf()
            val out=recolorPreset(id,data,0x0088ff)
            assertArrayEquals(before,data)
            assertEquals(0x0088ff,presetColor(id,out))
            val offset=if(id in 2..3) 4 else 0
            before.copyInto(out,offset,offset,offset+3)
            assertArrayEquals(before,out)
        }
    }
    @Test fun wheelBecomesEditable() {
        val wheel=demoKey(0x3b)
        wheel[2]=1
        val out=recolorPreset(2,wheel,0x6622ff)
        checkedValue(0x3b,out)
        assertEquals(3,out.u(3))
        assertEquals(1,out.u(2))
        assertEquals(0x6622ff,ScenePreview(mapOf(0x3b to out)).frame(2,0))
        assertEquals(0,wheel.u(3))
    }
    @Test(expected=IllegalArgumentException::class)
    fun rejectIncompleteRead() { recolorPreset(3,ByteArray(5),0xff0000) }
}
