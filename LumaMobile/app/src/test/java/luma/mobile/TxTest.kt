package luma.mobile
import org.junit.Assert.*
import org.junit.Test

class TxTest {
    @Test fun sustainedDragDefersPollingAndIncludesWriteTime(){
        val p=TxPacing()
        var now=0L
        repeat(10000) { i ->
            p.input(now)
            val work=(i%170).toLong()
            val gap=work+p.remaining(now,now+work)
            assertEquals(maxOf(110L,work),gap)
            now+=gap
            assertTrue(p.busy(now))
        }
        assertFalse(p.busy(now+1200))
    }
    @Test fun documentedBreath() {
        assertArrayEquals(octets(0xeb,0x90,0x0b,0xd9,4,0,0,0x66,0xcc,0xff,30,0,0xb8,0x0b,0xfa,0xed),
            TxTarget().packet(0x66ccff,1,30,3000))
    }
    @Test fun scopedOff() {
        val b=TxTarget(2,0x7a72).packet(0xffffff,3,0)
        assertArrayEquals(octets(128,122,114,0,0,0,1,0),b.copyOfRange(4,12))
    }
    @Test fun zones() {
        for(i in 0..11){
            val b=TxTarget(1,513).packet(0x66ccff,i,50)
            assertEquals(64+i*4,b.u(4))
            assertEquals(2,b.u(5))
            assertEquals(1,b.u(6))
            assertEquals(0,b.u(11))
        }
    }
    @Test fun whiteProfiles(){
        assertArrayEquals(octets(169,255,71),defaultWhite)
        assertArrayEquals(octets(192,255,71),whiteModes[1].second)
        assertArrayEquals(octets(169,255,71),demoKey(0x39))
    }
}
