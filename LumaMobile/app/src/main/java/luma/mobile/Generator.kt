package luma.mobile

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

@Composable
internal fun Generator(player:Player,close:()->Unit){
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var job by remember{mutableStateOf<Job?>(null)}
    var stage by remember{mutableStateOf("")}
    var problem by remember{mutableStateOf("")}
    var analysis by remember{mutableStateOf<Analysis?>(null)}
    var name by remember{mutableStateOf("")}
    var lyrics by remember{mutableStateOf("")}
    var colors by remember{mutableStateOf(listOf(0x66ccff,0x6978ff,0xff99cc,0x57dfcd))}
    var selected by remember{mutableIntStateOf(0)}
    val styles=listOf("律动","柔和","强拍")
    var style by remember{mutableIntStateOf(0)}
    var strength by remember{mutableIntStateOf(40)}
    var vibrate by remember{mutableStateOf(false)}
    var format by remember{mutableStateOf(ScoreFormat.D9)}
    var ai by remember{mutableStateOf(false)}
    var version by remember{mutableIntStateOf(0)}
    val config=remember(version){ModelConfig(ctx)}
    val busy=stage.isNotEmpty()
    fun work(title:String,failure:String,block:suspend ()->Unit){
        if(stage.isNotEmpty())return
        problem=""
        stage=title
        job=scope.launch {
            try{block()}
            catch(e:CancellationException){throw e}
            catch(e:ModelError){problem=e.hint}
            catch(e:Exception){problem=if(e is IllegalArgumentException && (e.message?.firstOrNull()?.code ?: 0) in 0x4e00..0x9fff && !ai)e.message!! else failure}
            finally{stage=""}
        }
    }
    val audio=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri:Uri?->
        if(uri!=null)work("分析音频","无法解码，请试试 MP3、AAC 或 16 位 WAV"){
            val (label,features)=withContext(Dispatchers.IO){
                val title=ctx.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{
                    if(it.moveToFirst())it.getString(0) else null
                }?.substringBeforeLast('.')?.take(50) ?: "音乐灯谱"
                title to analyzeAudio(ctx,uri){n->stage="分析音频  $n%"}
            }
            analysis=features
            name=label
        }
    }
    val image=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)work("提取颜色","无法读取图片，请换一张"){
            colors=withContext(Dispatchers.IO){paletteFrom(ctx,uri)}
            selected=0
        }
    }
    val text=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)work("读取歌词","请使用 UTF-8 文本，最多 8000 字"){
            lyrics=withContext(Dispatchers.IO){
                ctx.contentResolver.openInputStream(uri)!!.bufferedReader().use { r->
                    val b=CharArray(8001)
                    var n=0
                    while(n<b.size){
                        val size=r.read(b,n,b.size-n)
                        if(size<0)break
                        n+=size
                    }
                    require(n in 1..8000)
                    String(b,0,n)
                }
            }
        }
    }
    BackHandler {job?.cancel();close()}
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement=Arrangement.spacedBy(12.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            IconButton({job?.cancel();close()}){Icon(Icons.Outlined.Close,"关闭")}
            Text("自动生成灯谱",style=MaterialTheme.typography.titleLarge)
        }
        val song=analysis
        OutlinedButton({audio.launch(arrayOf("audio/*","video/*"))},Modifier.fillMaxWidth().heightIn(min=54.dp),enabled=!busy){
            Icon(Icons.Outlined.MusicNote,null)
            Text(if(song==null)"  选择歌曲或视频" else "  $name · 重选",maxLines=2)
        }
        if(song!=null)Text("${song.duration/60000} 分 ${song.duration/1000%60} 秒   ·   ${song.parts.size} 段   ·   ${song.beats.size} 个节拍",fontSize=14.sp)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text("配色",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
            TextButton({image.launch(arrayOf("image/*"))},enabled=!busy){Icon(Icons.Outlined.Image,null);Text(" 图片取色")}
        }
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            colors.forEachIndexed{i,c->
                Box(Modifier.size(46.dp).clip(CircleShape).clickable(enabled=!busy){selected=i}
                    .border(if(selected==i)2.dp else 1.dp,if(selected==i)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,CircleShape)
                    .padding(5.dp).background(Color(c or 0xff000000.toInt()),CircleShape))
            }
        }
        key(selected,colors){HexColorRow(colors[selected],confirm=true,enabled=!busy){c->colors=colors.toMutableList().apply{set(selected,c)}}}
        Text("CSV 格式",style=MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
            listOf(ScoreFormat.D9,ScoreFormat.D8,ScoreFormat.RGB).forEach { f ->
                FilterChip(format==f,{format=f;if(f==ScoreFormat.D8)vibrate=false},{Text(f.name)},enabled=!busy)
            }
        }
        Text(when(format){
            ScoreFormat.D8 -> "九通道 · 每色 4 位，不支持独立马达"
            ScoreFormat.D9 -> "全彩特效帧 · 支持发射板短振"
            ScoreFormat.RGB -> "通用色号 · 振动保存在扩展列"
        },fontSize=13.sp)
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(if(song==null)"每段开始时振动" else "跟随节拍振动",Modifier.weight(1f))
            Switch(vibrate,{vibrate=it},enabled=!busy && format!=ScoreFormat.D8)
        }
        if(vibrate)Adjustable("短振强度",strength,1..100,enabled=!busy){strength=it}
        val pulse=if(vibrate && format!=ScoreFormat.D8)strength else 0
        if(song!=null){
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                styles.forEachIndexed{i,label->FilterChip(style==i,{style=i},{Text(label)},enabled=!busy)}
            }
            HorizontalDivider()
            if(!busy)ModelEntry { version++;ai=false }
            if(config.ready){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("本次使用模型配色",Modifier.weight(1f))
                    Switch(ai,{ai=it},enabled=!busy)
                }
                if(ai){
                    TextButton({if(lyrics.isEmpty())text.launch(arrayOf("*/*")) else lyrics=""},enabled=!busy){
                        Text(if(lyrics.isEmpty())"附加歌词（可选）" else "移除歌词 · ${lyrics.length} 字")
                    }
                    Text("生成时向 ${java.net.URI(config.url).host} 发送节拍与段落摘要、风格、色号和所附歌词。音频、原图和设备记录留在手机。",fontSize=13.sp)
                }
            }
        }
        if(busy){
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(stage)
        }
        if(problem.isNotEmpty())Text(problem,color=MaterialTheme.colorScheme.error)
        Button({
            work("生成灯谱",if(ai)"配色失败，请检查配置或关闭模型配色后重试" else "生成失败，请重新选择素材"){
                val result=withContext(Dispatchers.IO){
                    val draft=if(song==null) Score(colors.mapIndexed{i,c->Cue(i*1500,intArrayOf(c),vibration=pulse,fadeMask=if(i==colors.lastIndex)0 else 1)},colors.size*1500)
                    else design(song,colors,style,pulse,if(ai)config.plan(song.parts,colors,styles[style],lyrics) else null)
                    draft.forGenerator(format)
                }
                player.stop()
                player.draft=ScoreDraft(null,result,0).apply{title=name.ifBlank{"色彩渐变"}}
                close()
            }
        },Modifier.fillMaxWidth().heightIn(min=50.dp),enabled=!busy){
            Text(if(song==null)"仅用颜色生成渐变" else if(ai)"发送摘要并生成" else "在本机生成灯谱")
        }
        if(song==null)Text("选歌后自动分析节拍，也可以只用图片配色。生成后可编辑、保存或导出 CSV。",fontSize=13.sp)
        Spacer(Modifier.height(24.dp))
    }
}
