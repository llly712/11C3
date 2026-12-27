package luma.mobile

import java.io.Writer

internal fun blankScore(multi:Boolean):Score {
    val n = if(multi) 10 else 1
    val entries = listOf(0x66ccff,0xf099ff,0x66ccff).mapIndexed { i,rgb ->
        Cue(i*1500,IntArray(n){rgb},fadeMask=if(i<2) (1 shl n)-1 else 0)
    }
    return Score(entries,4500,if(multi) (0..9).toList() else emptyList())
}

internal fun Score.span(i:Int) = (cues.getOrNull(i+1)?.at ?: duration) - cues[i].at
internal fun Score.label(i:Int) = labels.getOrNull(i) ?: i

internal fun Score.expandChannels():Score {
    require(labels.isEmpty() && channels==1)
    return Score(cues.map { cue ->
        val rgb=Wire.d8Color(Wire.d8Word(cue.colors[0],0))
        cue.copy(colors=IntArray(10){rgb},functions=IntArray(10),
            fadeMask=if(cue.fadeMask and 1 !=0) 1023 else 0)
    },duration,(0..9).toList(),format)
}

internal fun Score.replaceCue(i:Int, cue:Cue):Score {
    val next = cues.toMutableList()
    next[i]=cue
    return Score(next,duration,labels,format)
}

internal fun Score.resizeCue(i:Int,ms:Int):Score {
    require(ms in 1..600000) { "时长需在 1 到 600000 毫秒之间" }
    val delta = ms-span(i)
    require(duration+delta <= 86400000) { "灯谱不能超过 24 小时" }
    return Score(cues.mapIndexed { j,c ->
        when {
            i<j -> c.copy(at=c.at+delta)
            i==j -> c.copy(duration=ms)
            else -> c
        }
    },duration+delta,labels,format)
}

internal fun Score.insertCue(i:Int,channel:Int,copy:Boolean):Score {
    require(cues.size<150000) { "灯谱超过 15 万帧" }
    val len = if(copy) span(i).coerceAtLeast(1) else 1000
    require(duration+len <= 86400000) { "灯谱不能超过 24 小时" }
    val cue = cues[i]
    val next = cues.toMutableList()
    for(j in i+1..cues.lastIndex) next[j]=next[j].copy(at=next[j].at+len)
    val colors = cue.colors.clone()
    if(!copy) colors[channel]=if(colors[channel]==0x66ccff) 0xff99cc else 0x66ccff
    next.add(i+1,cue.copy(at=cue.at+span(i),duration=len,colors=colors,vibration=if(copy)cue.vibration else 0,fadeMask=if(copy) cue.fadeMask else 0))
    return Score(next,duration+len,labels,format)
}

internal fun Score.removeCue(i:Int):Score {
    require(cues.size>1) { "至少保留一段" }
    val len=span(i)
    val next=cues.toMutableList()
    next.removeAt(i)
    for(j in i..next.lastIndex) next[j]=next[j].copy(at=next[j].at-len)
    return Score(next,(duration-len).coerceAtLeast(next.last().at+1),labels,format)
}

internal fun Score.encode(writer:Writer, external:Boolean,track:Int=0) {
    if(external && format!=ScoreFormat.RGB)return writeProtocol(writer,track)
    val multi = labels.isNotEmpty()
    val out=writer.buffered()
    val suffix = if(external) "\n" else ",fade_mask\n"
    out.write(if(multi) "frame_time_ms,duration_ms" else "time_ms,duration_ms,color")
    if(multi) labels.forEach { out.write(",ch${it}_function,ch${it}_red,ch${it}_green,ch${it}_blue") }
    val extras=cues.any { it.brightness!=100 || it.vibration!=0 }
    if(extras) out.write(",brightness_pct,vibration_pct")
    if(extras)out.write(",motor_level,motor_hold")
    if(!external)out.write(",protocol"+if(multi)"" else ",function")
    out.write(suffix)
    // LumaConsole accepts segments from 50 ms. Only sample fades on export.
    fun count(i:Int):Int = if(external && cues[i].fadeMask!=0 && i<cues.lastIndex) (span(i)/50).coerceAtLeast(1) else 1
    if(external) require(cues.indices.sumOf(::count)<=150000) { "渐变展开超过 15 万帧，请缩短灯谱" }
    for((i,cue) in cues.withIndex()) {
        val steps=count(i)
        val len=span(i)
        for(k in 0 until steps) {
            val offset=(len.toLong()*k/steps).toInt()
            val next=(len.toLong()*(k+1)/steps).toInt()
            val time=cue.at+offset
            out.write("$time,${(next-offset).coerceAtLeast(1)}")
            for(ch in cue.colors.indices) {
                val rgb = if(k==0) cue.colors[ch] else rawColor(time,ch)
                if(multi) {
                    fun part(shift:Int)=(((rgb shr shift) and 255)+8)/17
                    out.write(",${cue.functions[ch]},${part(16)},${part(8)},${part(0)}")
                } else out.write(",#"+rgb.toString(16).uppercase().padStart(6,'0'))
            }
            if(extras) out.write(",${cue.brightness},${if(k==0)cue.vibration else 0}")
            if(extras)out.write(",${if(k==0)motorLevel(cue.vibration) else 0},${if(k==0 && cue.hold)1 else 0}")
            if(!external) {
                out.write(",${format.name}")
                if(!multi)out.write(",${cue.functions[0]}")
                out.write(",${cue.fadeMask}")
            }
            out.write("\n")
        }
    }
    out.flush()
}
