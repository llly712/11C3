package luma.mobile

import org.junit.Assert.*
import org.junit.Test

class HexColorTest {
    @Test fun pastedAndTypedColors() {
        assertEquals(0x66ccff,hexValue(" #66CcFf "))
        assertEquals(0x000001,hexValue("000001"))
        assertEquals(0xffffff,hexValue("FFFFFF"))
        assertEquals(0,hexValue("#000000"))
    }
    @Test fun incompleteAndNonRgb() {
        for(code in listOf("","12","abc","11223344","0000G0","-00000","##ABCDEF"))
            assertNull(hexValue(code))
    }
    @Test fun roundTrip() {
        for(i in 0..255) {
            val c=(i shl 16) or (255-i)
            assertEquals(c,hexValue(hexLabel(c)))
        }
    }
}
