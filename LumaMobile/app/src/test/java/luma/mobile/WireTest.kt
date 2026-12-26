package luma.mobile

import org.junit.Assert.*
import org.junit.Test

class WireTest {
    @Test fun commandsHaveLengthAndLogicalRgb() {
        assertArrayEquals(byteArrayOf(7,4,76,85,77,65),Wire.packet(7,"LUMA".encodeToByteArray()))
        assertArrayEquals(byteArrayOf(1,3,102,-52,-1),Wire.packet(1,byteArrayOf(102,-52,-1)))
        assertArrayEquals(byteArrayOf(0x28,1,1),Wire.packet(0x28,byteArrayOf(1)))
        assertArrayEquals(byteArrayOf(0x12,1,0),Wire.packet(0x12,byteArrayOf(0)))
        assertTrue(runCatching { Wire.packet(1,ByteArray(19)) }.isFailure)
    }

    @Test fun liveAndRadioRemainSeparate() {
        val local=Wire.decode(StickState(),byteArrayOf(0x25,1,1,1,2,102,-52,-1,75,0,1))
        assertTrue(local.power && local.motor && local.finding && !local.low)
        assertEquals(0x66ccff,local.rgb)
        assertEquals(-1,local.preset)
        val radio=Wire.decode(local,byteArrayOf(0x27,3)+ByteArray(18))
        assertEquals(local.copy(rf=true),radio)
        assertEquals(local,Wire.decode(radio,byteArrayOf(0x27,5)+ByteArray(18)))
    }

    @Test fun correctlyDecodeUnsignedTelemetry() {
        val note=byteArrayOf(0x31,84,-46,15,2)
        val read=byteArrayOf(0x16)+note.drop(1).toByteArray()+ByteArray(8)
        val state=Wire.decode(StickState(),note)
        assertEquals(state,Wire.decode(StickState(),read))
        assertEquals(4050,state.mv)
        assertEquals(84,state.battery)
        assertEquals(2,state.charge)
        assertEquals(0x80000001L,Wire.decode(state,byteArrayOf(0x24,1,0,0,-128)+ByteArray(11)).epoch)
    }

    @Test fun rejectIncompleteAndMismatchedResponses() {
        val bytes=byteArrayOf(0x18,0x39,3,-65,-1,69)
        assertArrayEquals(byteArrayOf(-65,-1,69),Wire.value(0x39,bytes))
        assertTrue(runCatching { Wire.value(0x37,bytes) }.isFailure)
        assertTrue(runCatching { Wire.value(0x39,bytes.copyOf(5)) }.isFailure)
        assertTrue(runCatching { Wire.value(0x39,byteArrayOf(0x18,0x39,0)) }.isFailure)
        assertTrue(Wire.value(0x1e,byteArrayOf(0x18,0x1e,0)).isEmpty())
        assertTrue(runCatching { Wire.decode(StickState(),byteArrayOf(0x27,0)) }.isFailure)
    }
}
