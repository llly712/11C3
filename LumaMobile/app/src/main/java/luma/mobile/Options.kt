package luma.mobile

/** Always use the complete eight-byte power-v18 record on read and write. */
internal data class SleepPolicy(val minutes: Int, val capacity: Int, val reserve: Int, val scan: Int) {
    val valid get() = minutes in 0..43200 && capacity in 100..10000 &&
        reserve in 1..capacity && (scan == 0 || scan in 5..1440)

    fun encode(): ByteArray {
        require(valid)
        return word(minutes) + word(capacity) + word(reserve) + word(scan)
    }

    companion object {
        fun decode(bytes: ByteArray): SleepPolicy {
            require(bytes.size == 8)
            return SleepPolicy(bytes.wordAt(0), bytes.wordAt(2), bytes.wordAt(4), bytes.wordAt(6))
                .also { require(it.valid) }
        }
    }
}

internal fun word(v: Int): ByteArray {
    require(v in 0..65535)
    return byteArrayOf(v.toByte(), (v ushr 8).toByte())
}

internal fun ByteArray.wordAt(i: Int) = (this[i].toInt() and 255) or ((this[i+1].toInt() and 255) shl 8)
internal fun octets(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
internal val defaultWhite get() = octets(169,255,71)
internal val whiteModes get()=listOf("标准白" to defaultWhite,"粉青渐变" to octets(192,255,71),
    "旧版" to octets(191,255,69),"关闭校正" to octets(255,255,255))
internal fun validName(s: String) = s.toByteArray().size <= 15 && s.none { it.isISOControl() } &&
    (s.isEmpty() || s.isNotBlank())

internal enum class Vibration(val title: String, val flag: Int, val strength: Int, val duration: Int) {
    Key("按键",4,0x25,0x21), Beat("节拍",1,0x23,0x1f),
    Find("找回",8,0x26,0x22), Nearby("近场发现",32,0x32,0x31)
}

internal fun newMask(old: Int, flag: Int, enabled: Boolean): Int {
    require(old in 0..63 && flag in setOf(1,4,8,16,32))
    return if (enabled) old or flag else old and flag.inv()
}

internal val infoKeys = listOf(0x1e)
internal val lightKeys = listOf(1,11,12,13,0x36,0x1c,0x34,0x37,0x39)
internal val motorKeys = listOf(2,0x2c,0x27) + Vibration.values().flatMap { listOf(it.strength,it.duration) }
internal val powerKeys = listOf(0x38,10,0x33,0x35)
internal val radioKeys = listOf(0x19,0x2a,0x2b,0x2c,2,0x07,0x28,0x30)

internal fun ByteArray.number(k: Int): Int = when(k) {
    0x30 -> single().toInt()
    10,0x1f,0x21,0x22,0x28,0x31,0x34,0x35 -> {
        require(size == 2)
        wordAt(0)
    }
    else -> single().toInt() and 255
}

internal fun checkedValue(k: Int, v: ByteArray): ByteArray {
    when (k) {
        0x3a -> require(v.size==6 && v.wordAt(3) in 300..60000 && v.u(5)<=100)
        0x3b -> require(v.size==16 && v.wordAt(0) in 300..60000 && v.u(2)<=1 &&
            (v.u(3)==0 || v.u(3) in 2..4))
        0x3c -> require(v.size==16 && v.wordAt(0) in 100..10000 && v.u(2) in 1..4 && v.u(3)<=16)
        0x3d -> require(v.size==6 && v.wordAt(3) in 100..10000 && v.u(5) in 1..99)
        0x3e -> require(v.size==8 && v.wordAt(0)<=43200 && v.wordAt(2)>=100 &&
            v.wordAt(2)<=v.wordAt(4) && v.wordAt(4)<=v.wordAt(6) && v.wordAt(6)<=10000)
        0x3f -> require(v.size==8 && v.u(0)<=2 && v.wordAt(2) in 100..10000 && (4..7).all { v.u(it)<=1 })
        0x40 -> require(v.size==12 && v.all { it.toInt() in 0..4 })
        0x38 -> SleepPolicy.decode(v)
        0x1e -> require(validName(v.decodeToString(throwOnInvalidSequence = true)))
        0x2b,0x37,0x39 -> require(v.size == 3)
        else -> {
            val x = v.number(k)
            require(when (k) {
                1,13,0x36,0x23,0x25,0x26,0x32 -> x in 0..100
                2 -> x in 0..63
                11,0x19,0x2a,0x2c -> x in 0..1
                7 -> x in 0..8
                12 -> x in 0..4
                0x1c -> x in 10..255
                0x27 -> x in 0..8 || x == 255
                0x30 -> x in -128..127
                0x33 -> x in 0..2
                0x34 -> x in 0..5000
                0x35 -> x == 100 || x == 500
                10,0x1f,0x21,0x22,0x31,0x28 -> true
                else -> false
            })
        }
    }
    return v
}

// Refuse stale edits. Verified writes are never retried automatically, including partial batches.
internal suspend fun saveEdits(
    baseline: Map<Int,ByteArray>, edits: Map<Int,ByteArray>,
    read: suspend (Int) -> ByteArray, writeAndVerify: suspend (Int,ByteArray) -> Unit
) {
    require(0x3f !in edits)
    // Legacy BLE accepts longer pulses; keep them readable without creating new ones.
    edits[0x1f]?.let { require(it.number(0x1f) <= 1000) }
    val changes = edits.filter { (k,v) -> !checkedValue(k,v).contentEquals(baseline.getValue(k)) }
    for (k in changes.keys) check(read(k).contentEquals(baseline.getValue(k))) { "设备参数已变化" }
    for ((k,v) in changes) writeAndVerify(k,v)
}

// Simulated values are never consulted for live devices.
fun demoKey(key: Int): ByteArray = when (key) {
    0x1e -> byteArrayOf()
    1,0x1c,0x36 -> octets(100)
    2 -> octets(63)
    7,12,11,0x2a,0x33 -> octets(0)
    10,0x28 -> word(0)
    13,0x23,0x25,0x26,0x32 -> octets(60)
    0x19,0x2c -> octets(1)
    0x21 -> word(30)
    0x1f,0x31 -> word(50)
    0x22 -> word(60)
    0x27 -> octets(255)
    0x30 -> octets(-45)
    0x34 -> word(300)
    0x35 -> word(100)
    0x37,0x2b -> octets(102,204,255)
    0x38 -> SleepPolicy(1440,2000,100,60).encode()
    0x39 -> defaultWhite
    0x3a -> octets(255,120,40,208,7,0)
    0x3b -> word(2048) + ByteArray(14)
    0x3c -> octets(250,0,4,2,255,0,0,0,255,0,0,0,255,255,255,0)
    0x3d -> octets(255,255,255,100,0,40)
    0x3e -> word(30) + word(100) + word(400) + word(2000)
    0x3f -> octets(1,40,144,1,1,0,1,1)
    0x40 -> ByteArray(12)
    else -> byteArrayOf()
}


internal fun simulatedStandby(floor:Int, active:Boolean, reserve:Boolean, timing:ByteArray,
                               rfEnabled:Boolean, idleSeconds:Long=0):ByteArray {
    val minutes=timing.wordAt(0)
    val stage=when {
        reserve || floor==2 -> 2
        active -> floor
        minutes>0 && idleSeconds>=minutes*60L -> 2
        else -> 1
    }
    return octets(stage,listOf(80,40,10)[stage]) + word(timing.wordAt(2+stage*2)) +
        octets(if(rfEnabled) 1 else 0, if(!rfEnabled || reserve) 1 else 0,1,1)
}
