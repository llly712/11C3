package luma.mobile

import java.io.Reader
import kotlin.math.roundToInt

internal data class Cue(val at: Int, val colors: IntArray, val duration: Int = 0,
    val functions:IntArray = IntArray(colors.size), val fadeMask:Int = 0,
    val brightness:Int=100,val vibration:Int=0,val hold:Boolean=false) {
    init { require(brightness in 0..100 && vibration in 0..100) }
    fun lit(rgb:Int)=mixRgb(0,rgb,brightness/100.0)
}

internal class Playhead(private var lastNanos: Long) {
    private var fractionalMs = 0.0

    fun advance(now:Long, ms:Int, speed:Float, duration:Int, loop:Boolean, dragging:Boolean):Int {
        val elapsed = (now - lastNanos).coerceAtLeast(0L)
        lastNanos = now
        if (dragging) {
            fractionalMs = 0.0
            return ms
        }
        val delta = elapsed / 1e6 * speed + fractionalMs
        fractionalMs = delta % 1
        val next = ms + delta.toLong()
        return if (loop) (next % duration).toInt() else minOf(next,duration.toLong()).toInt()
    }
}

internal class Score(val cues: List<Cue>, val duration: Int, val labels:List<Int> = emptyList(),val format:ScoreFormat=ScoreFormat.RGB) {
    val channels = cues.first().colors.size

    fun index(ms:Int):Int {
        // Last row wins for duplicate timestamps. A cue stays active until the next row.
        var lo = 0
        var hi = cues.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].at <= ms) lo = mid + 1 else hi = mid
        }
        return lo-1
    }

    fun color(ms:Int,channel:Int):Int {
        val i=index(ms)
        return if(i<0) 0 else cues[i].lit(rawColor(ms,channel))
    }
    fun rawColor(ms: Int, channel: Int): Int {
        val i = index(ms)
        if (i < 0) return 0
        val cue = cues[i]
        val a = cue.colors[channel]
        if (cue.fadeMask and (1 shl channel) == 0 || i == cues.lastIndex) return a
        val next = cues[i+1]
        return mixRgb(a,next.colors[channel],(ms-cue.at).toDouble()/(next.at-cue.at))
    }
}

internal fun mixRgb(a: Int, b: Int, amount: Double): Int {
    fun component(shift: Int): Int {
        val start = (a shr shift) and 255
        val end = (b shr shift) and 255
        return (start + (end - start) * amount).roundToInt() shl shift
    }
    return component(16) or component(8) or component(0)
}

internal object ScoreCsv {
    private fun split(line: String, separator: Char): List<String> {
        require(line.length < 8192)
        if ('"' !in line) return line.split(separator).map { it.trim() }
        val result = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        for (c in line) when {
            c == '"' -> quoted = !quoted
            c == separator && !quoted -> {
                result += field.toString().trim()
                field.clear()
            }
            else -> field.append(c)
        }
        require(!quoted)
        return result + field.toString().trim()
    }

    private fun pack(raw: List<String>, scale: Int): Int {
        require(raw.size == 3)
        return raw.fold(0) { acc, part ->
            val n = part.trim().toInt()
            require(n in 0..(255 / scale))
            (acc shl 8) or (n * scale)
        }
    }

    fun read(input: Reader): Score = input.buffered().use { reader ->
        val rows = reader.lineSequence().withIndex().filter { it.value.isNotBlank() }.iterator()
        require(rows.hasNext()) { "文件为空" }
        val first = rows.next()
        val line = first.value.removePrefix("\uFEFF")
        val separator = when {
            '\t' in line -> '\t'
            ';' in line -> ';'
            else -> ','
        }
        val header = split(line.lowercase(), separator)
        val numeric = header.first().toDoubleOrNull() != null
        fun col(vararg names: String) = header.indexOfFirst { it in names }
        val t = if (numeric) 0 else col("time_ms","frame_time_ms","ms","time","t","timestamp","time_s","seconds","时间","时间戳")
        val duration = col("duration_ms","duration")
        val hex = col("color","rgb","hex","颜色")
        val multi = header.any { it.matches(Regex("ch[0-9]_red")) }
        val labels = (0..9).filter { "ch${it}_red" in header }
        val functions = labels.map { col("ch${it}_function") }
        val fade = col("fade_mask")
        val level=col("brightness_pct","亮度百分比")
        val pulse=col("vibration_pct","振动百分比")
        val motor=col("motor_level")
        val hold=col("motor_hold")
        val singleFunction=col("function")
        val protocol=col("protocol")
        var format:ScoreFormat?=null
        val channels = when {
            multi -> labels.map { i ->
                listOf("red","green","blue").map { col("ch${i}_$it") }
            }
            numeric -> listOf(listOf(1,2,3))
            hex >= 0 -> emptyList()
            else -> listOf(listOf(col("r","red","红"),col("g","green","绿"),col("b","blue","蓝")))
        }
        require(t >= 0 && channels.flatten().all { it >= 0 }) { "请使用 time_ms,color 或 time_ms,r,g,b 格式" }
        val seconds = header[t] in listOf("seconds","time_s")
        val events = ArrayList<Cue>()
        fun add(row: IndexedValue<String>) {
            require(events.size < 150000) { "灯谱超过 15 万帧" }
            try {
                val fields = split(row.value.removePrefix("\uFEFF"), separator)
                val ms = fields[t].toDouble() * if (seconds) 1000 else 1
                require(ms in 0.0..86400000.0)
                val len = if (duration < 0) 0 else fields[duration].toInt().also { require(it in 1..86400000) }
                // BLE streaming ignores function bits. Never interpret a channel as a motor command.
                val colors = if (channels.isNotEmpty()) {
                    IntArray(channels.size) { i -> pack(channels[i].map { fields[it] }, if (multi) 17 else 1) }
                } else {
                    val raw = fields[hex].removePrefix("#").removePrefix("0x")
                    intArrayOf(if (',' in raw) pack(raw.split(','), 1) else {
                        require(raw.length == 6 && raw.all { it.digitToIntOrNull(16) != null })
                        raw.toInt(16)
                    })
                }
                val effects = IntArray(colors.size) { i ->
                    val j = functions.getOrNull(i) ?: singleFunction
                    if (j < 0) 0 else fields[j].toInt().also { require(it in 0..15) }
                }
                val rowFormat=when(fields.getOrNull(protocol)?.uppercase()){
                    "D8"->ScoreFormat.D8
                    "D9"->ScoreFormat.D9
                    else->ScoreFormat.RGB
                }
                require(format==null || format==rowFormat)
                format=rowFormat
                val motorPct=when {
                    rowFormat==ScoreFormat.D8 -> 0
                    pulse>=0 -> fields[pulse].toInt()
                    motor>=0 -> (fields[motor].toInt().also{require(it in 0..15)}*100.0/15).roundToInt()
                    else -> 0
                }
                events += Cue(ms.roundToInt(),colors,len,effects,if (fade<0) 0 else fields[fade].toInt(),
                    if(level<0)100 else fields[level].toInt(),motorPct,hold>=0 && fields[hold]=="1")
            } catch (e: RuntimeException) {
                throw IllegalArgumentException("第 ${row.index + 1} 行时间、颜色或百分比无效", e)
            }
        }
        if (numeric) add(first)
        rows.forEachRemaining { add(it) }
        require(events.isNotEmpty()) { "没有可播放的数据" }
        events.sortBy { it.at }
        val last = events.last()
        val tail = last.duration.takeIf { it > 0 }
            ?: events.getOrNull(events.size - 2)?.let { (last.at - it.at).takeIf { gap -> gap > 0 } }
            ?: 1000
        Score(events, last.at + tail, labels,format ?: ScoreFormat.RGB)
    }
}

internal val demoScores by lazy {
    fun gradient(seconds: Int, vararg stops: Int, repeat: Int = 1): Score {
        // Keep musical phrases editable instead of storing hundreds of sampled rows.
        val duration=seconds*1000
        val count=(stops.size-1)*repeat
        return Score(List(count+1) { i ->
            val j=if(i==count) stops.lastIndex else i%stops.lastIndex
            Cue(i*(duration-100)/count,intArrayOf(stops[j]),
                fadeMask=if(i<count && stops[j]!=stops[j+1]) 1 else 0)
        },duration)
    }
    linkedMapOf(
        "天依应援" to gradient(24, 0x66ccff,0x66ccff,0xdffaff,0x66ccff,0x2582db,0x66ccff, repeat=3),
        "海蓝呼吸" to gradient(20, 0x052055,0x32caff,0x052055, repeat=4),
        "星河流动" to gradient(32, 0x2b327f,0x8865ff,0xedceff,0x725bf2,0x466afa,0x43eaf5,0x2b327f, repeat=2),
        "樱花渐变" to gradient(18, 0xff719f,0xffdcdd,0xffbd92,0xff6699,0xff719f),
        "彩虹循环" to gradient(21, 0xff2244,0xff8822,0xffe422,0x20ff73,0x27dbff,0x4254ff,0xb638ff,0xff2244, repeat=2),
        "演唱会节拍" to Score(List(96) { i ->
            val accent = intArrayOf(0x66ccff,0xea6cff,0x25ffbb,0xff7570)[i / 24]
            val n = i % 3
            Cue(i / 3 * 500 + intArrayOf(0,110,300)[n],
                intArrayOf(if (i%12 == 0) 0xffffff else mixRgb(0,accent,doubleArrayOf(1.0,.65,.22)[n])))
        }, 16000)
    )
}
