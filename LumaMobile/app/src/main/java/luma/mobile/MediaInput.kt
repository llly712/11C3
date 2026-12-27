package luma.mobile

import android.content.Context
import android.graphics.BitmapFactory
import android.media.*
import android.net.Uri
import kotlinx.coroutines.*
import java.nio.ByteOrder

internal fun paletteFrom(ctx:Context,uri:Uri):List<Int>{
    val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
    fun read()=ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,opts) }
    read()
    require(opts.outWidth>0 && opts.outHeight>0){"无法读取图片"}
    opts.inJustDecodeBounds=false
    while(maxOf(opts.outWidth,opts.outHeight)/opts.inSampleSize>240)opts.inSampleSize*=2
    val bitmap=read() ?: error("图片解码失败")
    return try{
        val data=IntArray(bitmap.width*bitmap.height)
        bitmap.getPixels(data,0,bitmap.width,0,0,bitmap.width,bitmap.height)
        dominant(data)
    } finally {bitmap.recycle()}
}

internal suspend fun analyzeAudio(ctx:Context,uri:Uri,progress:(Int)->Unit):Analysis {
    val ex=MediaExtractor()
    try{
        ex.setDataSource(ctx,uri,null)
        val track=(0 until ex.trackCount).firstOrNull{ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/")==true}
            ?: error("没有音轨")
        ex.selectTrack(track)
        val fmt=ex.getTrackFormat(track)
        val duration=if(fmt.containsKey(MediaFormat.KEY_DURATION))fmt.getLong(MediaFormat.KEY_DURATION) else 0
        require(duration<=1_800_000_000L){"请选择 30 分钟以内的音频"}
        val mime=requireNotNull(fmt.getString(MediaFormat.KEY_MIME))
        val codec=if(mime=="audio/raw")null else MediaCodec.createDecoderByType(mime)
        try{
            var spectrum:Spectrum?=null
            var channels=1
            var floating=false
            fun format(f:MediaFormat){
                channels=f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val rate=f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                require(rate in 4000..192000 && channels in 1..16){"不支持此采样率或声道数"}
                val encoding=if(f.containsKey(MediaFormat.KEY_PCM_ENCODING))f.getInteger(MediaFormat.KEY_PCM_ENCODING) else 2
                require(encoding==2 || encoding==4){"请使用 16 位 PCM、MP3 或 AAC"}
                floating=encoding==4
                if(spectrum==null)spectrum=Spectrum(rate)
            }
            var last=-1
            fun consume(buf:java.nio.ByteBuffer,time:Long){
                buf.order(ByteOrder.LITTLE_ENDIAN)
                val target=checkNotNull(spectrum)
                while(buf.remaining()>=channels*(if(floating)4 else 2)){
                    var s=0.0
                    repeat(channels){s+=if(floating)buf.float.toDouble().coerceIn(-1.0,1.0) else buf.short/32768.0}
                    target.push(s/channels)
                }
                val percent=if(duration>0)(time*100/duration).toInt().coerceIn(0,99) else 0
                if(percent!=last){progress(percent);last=percent}
            }
            if(codec==null){
                format(fmt)
                val buf=java.nio.ByteBuffer.allocateDirect(1024*1024)
                while(true){
                    currentCoroutineContext().ensureActive()
                    buf.clear()
                    val size=ex.readSampleData(buf,0)
                    if(size<0)break
                    buf.position(0);buf.limit(size)
                    consume(buf,ex.sampleTime)
                    if(!ex.advance())break
                }
            }else{
                codec.configure(fmt,null,null,0)
                codec.start()
                val info=MediaCodec.BufferInfo()
                var eos=false
                var stalls=0
                while(true){
                    currentCoroutineContext().ensureActive()
                    if(!eos){
                        val input=codec.dequeueInputBuffer(5000)
                        if(input>=0){
                            val n=ex.readSampleData(codec.getInputBuffer(input)!!,0)
                            if(n<0){
                                codec.queueInputBuffer(input,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                eos=true
                            }else{
                                codec.queueInputBuffer(input,0,n,ex.sampleTime,0)
                                ex.advance()
                            }
                        }
                    }
                    val out=codec.dequeueOutputBuffer(info,5000)
                    if(out==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED)format(codec.outputFormat)
                    if(out>=0){
                        stalls=0
                        try{
                            if(info.size>0){
                                if(spectrum==null)format(codec.outputFormat)
                                val data=codec.getOutputBuffer(out)!!
                                data.position(info.offset);data.limit(info.offset+info.size)
                                consume(data,info.presentationTimeUs)
                            }
                        }finally{codec.releaseOutputBuffer(out,false)}
                        if(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0)break
                    }else if(++stalls>2000)error("解码超时")
                }
            }
            return checkNotNull(spectrum).finish()
        }finally{codec?.release()}
    }finally{ex.release()}
}
