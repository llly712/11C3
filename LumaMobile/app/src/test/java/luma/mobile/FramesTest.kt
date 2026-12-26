package luma.mobile

import org.junit.Assert.*
import org.junit.Test

class FramesTest {
    @Test fun nineLanesBigEndianAndNoOptionalPrefix() {
        val words=IntArray(9){Wire.d8Word(0x66ccff,it)}
        val bytes=Wire.packet(0xd8, Wire.d8Payload(words))
        assertEquals(20,bytes.size)
        assertEquals(0xd8,bytes.u(0))
        assertEquals(18,bytes.u(1))
        repeat(9) {
            assertEquals(it*16+6,bytes.u(2+2*it))
            assertEquals(0xcf,bytes.u(3+2*it))
            assertEquals(0x66ccff,Wire.d8Color(words[it]))
        }
        assertTrue(Wire.acceptsReply(0xd8))
        assertFalse(Wire.acceptsReply(0xd9))
    }
    @Test fun channelsAndRangeAreChecked() {
        for(n in listOf(0,8,10)) assertTrue(runCatching{ Wire.d8Payload(IntArray(n)) }.isFailure)
        assertTrue(runCatching{ Wire.d8Word(0,-1) }.isFailure)
        assertTrue(runCatching{ Wire.d8Word(0,16) }.isFailure)
        assertEquals(0,Wire.d8Color(0xf000))
        assertEquals(0xffffff,Wire.d8Color(0xffff))
        for(i in 0..255) {
            val color=Wire.d8Color(Wire.d8Word(i*0x10101,3))
            assertTrue(kotlin.math.abs((color and 255)-i)<=8)
        }
    }
    @Test fun fullSceneFitsDefaultMtu() {
        val payload=octets(0x3b,16,0xb8,0x0b,0,2,0x66,0xcc,0xff,0xff,0x66,0x99,0,0,0,0,0,0)
        val cmd=Wire.packet(0x17,payload)
        assertEquals(20,cmd.size)
        assertEquals(18,cmd.u(1))
        assertArrayEquals(payload.copyOfRange(2,18),Wire.value(0x3b,octets(0x18)+payload))
        assertTrue(runCatching { Wire.value(0x3f,octets(0x18,0x3f,0)) }.isFailure)
    }
}
