package luma.mobile

import kotlin.math.*

internal data class SoundFrame(val rms:Double,val bass:Double,val flux:Double)
internal data class Passage(val start:Int,val end:Int,val energy:Int,val hits:Int)
internal data class Analysis(val frames:List<SoundFrame>,val beats:Set<Int>,val parts:List<Passage>,val duration:Int)

// One Hann-windowed spectrum per 50 ms. Keep summaries only, never the whole PCM.
internal class Spectrum(private val rate:Int){
    private val n=1024
    private val real=DoubleArray(n)
    private val imag=DoubleArray(n)
    private val prev=DoubleArray(n/2)
    private val window=DoubleArray(n){.5-.5*cos(2*PI*it/(n-1))}
    private val samples=DoubleArray(max(1,rate/20))
    private var size=0
    private var count=0L
    private val frames=ArrayList<SoundFrame>()
    fun push(v:Double){
        samples[size++]=v
        count++
        if(size==samples.size)flush()
    }
    private fun flush(){
        if(size==0)return
        require(frames.size<36000){"请选择 30 分钟以内的音频"}
        var power=0.0
        for(i in 0 until size)power+=samples[i]*samples[i]
        val rms=sqrt(power/size)
        imag.fill(0.0)
        for(i in 0 until n){
            val k=i*samples.size/n
            val end=min(size,max(k+1,(i+1)*samples.size/n))
            var sum=0.0
            for(j in k until end)sum+=samples[j]
            real[Integer.reverse(i) ushr 22]=if(k<size)sum*window[i]/(end-k) else 0.0
        }
        var len=2
        while(len<=n){
            val x=cos(2*PI/len)
            val y=-sin(2*PI/len)
            for(i in 0 until n step len){
                var a=1.0
                var b=0.0
                for(j in i until i+len/2){
                    val k=j+len/2
                    val u=real[k]*a-imag[k]*b
                    val v=real[k]*b+imag[k]*a
                    real[k]=real[j]-u
                    imag[k]=imag[j]-v
                    real[j]+=u
                    imag[j]+=v
                    val next=a*x-b*y
                    b=b*x+a*y
                    a=next
                }
            }
            len*=2
        }
        var flux=0.0
        var bass=0.0
        for(i in 1 until n/2){
            val value=hypot(real[i],imag[i])/n
            if(i<=9)bass+=value
            flux+=max(0.0,value-prev[i])*(if(i<=9)3 else 1)
            prev[i]=value
        }
        frames.add(SoundFrame(rms,bass,flux))
        size=0
    }
    fun finish():Analysis {
        flush()
        require(frames.size>=4 && frames.any{it.rms>.0001}){"音频过短或没有可识别的声音"}
        val peak=frames.map{it.rms}.sorted()[(frames.size*.96).toInt()].coerceAtLeast(.001)
        val norm=frames.map { it.copy(rms=(it.rms/peak).coerceIn(0.0,1.0)) }
        val beats=mutableSetOf<Int>()
        var last=-6
        for(i in 1 until norm.lastIndex){
            val f=norm[i]
            val avg=norm.subList(max(0,i-12),i).sumOf{it.flux}/min(i,12)
            if(i-last>=6 && f.rms>.12 && f.flux>max(.004,avg*1.35) &&
                f.flux>=norm[i-1].flux && f.flux>norm[i+1].flux){
                beats.add(i)
                last=i
            }
        }
        val starts=mutableListOf(0)
        for(i in 100 until norm.size-60 step 10){
            val change=abs(norm.subList(i-20,i).sumOf{it.rms}-norm.subList(i,i+20).sumOf{it.rms})/20
            if(i-starts.last()>=100 && (change>.22 || i-starts.last()>=240))starts+=i
        }
        starts+=norm.size
        val parts=starts.zipWithNext { a,b ->
            Passage(a,b,(norm.subList(a,b).sumOf{it.rms}*100/(b-a)).roundToInt(),(a until b).count{it in beats})
        }
        return Analysis(norm,beats,parts,(count*1000/rate).toInt())
    }
}

internal fun design(sound:Analysis,colors:List<Int>,style:Int,vibration:Int,plan:List<Int>?=null):Score {
    require(colors.isNotEmpty() && style in 0..2)
    val result=ArrayList<Cue>()
    var level=0.0
    var lastHit=-10
    sound.parts.forEachIndexed { part,p ->
        val index=(part+if(p.energy>70)1 else 0)%colors.size
        val base=plan?.getOrNull(part) ?: colors[index]
        val accent=colors[(index+1)%colors.size]
        var i=p.start
        while(i<p.end){
            val f=sound.frames[i]
            if(i in sound.beats)lastHit=i
            val kick=max(0.0,1.0-(i-lastHit)/5.0)
            val gain=when(style){1->.09;2->.44;else->.26}
            val goal=if(f.rms<.004)0.0 else (.13+.68*sqrt(f.rms)+gain*kick).coerceAtMost(1.0)
            level+=(goal-level)*(if(style==1).18 else if(goal>level).90 else .32)
            val shade=mixRgb(base,accent,(gain*kick+.12*f.bass.coerceAtMost(1.0)).coerceAtMost(.65))
            result+=Cue(i*50,intArrayOf(shade),fadeMask=1,brightness=(level*100).roundToInt(),
                vibration=if(i in sound.beats)vibration else 0)
            i+=if(i+1 in sound.beats)1 else 2
        }
    }
    result[result.lastIndex]=result.last().copy(fadeMask=0)
    return Score(result,sound.duration.coerceAtLeast(result.last().at+1))
}

internal fun dominant(pixels:IntArray):List<Int>{
    val bins=mutableMapOf<Int,IntArray>()
    for(v in pixels){
        if(v ushr 24<128)continue
        val rgb=v and 0xffffff
        val bin=bins.getOrPut(rgb and 0xe0e0e0){IntArray(4)}
        for(j in 0..2)bin[j]+=rgb shr (8*j) and 255
        bin[3]++
    }
    val chosen=mutableListOf<Int>()
    for(b in bins.values.sortedByDescending{it[3]}){
        val c=(0..2).sumOf{(b[it]/b[3]) shl (it*8)}
        if(chosen.none{other->(0..2).sumOf{abs((c shr (8*it) and 255)-(other shr (8*it) and 255))}<90})chosen+=c
        if(chosen.size==6)break
    }
    require(chosen.isNotEmpty()){"图片中没有可见颜色"}
    return chosen
}
