package luma.mobile

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OptionsTest {
    @Test fun policyBoundaries() {
        val policy = SleepPolicy(43200,10000,100,1440)
        assertArrayEquals(octets(192,168,16,39,100,0,160,5), policy.encode())
        assertEquals(policy, SleepPolicy.decode(policy.encode()))
        assertTrue(SleepPolicy(0,100,1,0).valid)
        assertFalse(policy.copy(reserve=0).valid)
        assertFalse(policy.copy(scan=4).valid)
        assertFalse(policy.copy(reserve=10001).valid)
        assertTrue(runCatching { SleepPolicy.decode(ByteArray(6)) }.isFailure)
    }

    @Test fun realKeyWidthsAndRanges() {
        (infoKeys+lightKeys+motorKeys+powerKeys+radioKeys).forEach { checkedValue(it,demoKey(it)) }
        assertTrue(validName("洛天依的棒"))
        assertFalse(validName("洛天依的棒棒"))
        assertFalse(validName("B\u0000C"))
        assertEquals(-45, demoKey(0x30).number(0x30))
        assertEquals(255, demoKey(0x27).number(0x27))
        assertTrue(runCatching { checkedValue(0x35,word(300)) }.isFailure)
        assertTrue(runCatching { checkedValue(0x34,word(5001)) }.isFailure)
        assertTrue(runCatching { checkedValue(0x39,word(10)) }.isFailure)
    }

    @Test fun independentVibration() {
        assertEquals(59,newMask(63,Vibration.Key.flag,false))
        assertEquals(34,newMask(2,Vibration.Nearby.flag,true))
        assertEquals(listOf(0x25,0x23,0x26,0x32),Vibration.values().map { it.strength })
    }

    @Test fun staleSnapshotsAndMissingKeysBlockWrites() = runBlocking {
        val baseline = motorKeys.associateWith(::demoKey)
        val edits = Vibration.values().associate { it.strength to octets(80) }
        val writes = mutableListOf<Int>()
        val write: suspend (Int,ByteArray)->Unit = { k,_ -> writes.add(k) }
        saveEdits(baseline,baseline,::demoKey,write)
        assertTrue(runCatching { saveEdits(emptyMap(),edits,::demoKey,write) }.isFailure)
        assertTrue(runCatching {
            saveEdits(baseline,edits,{ if(it == 0x32) octets(77) else demoKey(it) },write)
        }.isFailure)
        assertTrue(writes.isEmpty())
        saveEdits(baseline,edits,::demoKey,write)
        assertEquals(edits.keys.toList(),writes)
    }
}
