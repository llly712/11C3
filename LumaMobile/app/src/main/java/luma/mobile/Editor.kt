package luma.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

internal class ScoreDraft(val original:Song?,start:Score,first:Int) {
    val builtin=original?.id in demoScores
    private val initialTitle=if(original==null) "新灯谱" else original.title+if(builtin) " 副本" else ""
    var title by mutableStateOf(initialTitle)
    var data by mutableStateOf(start)
    var channel by mutableIntStateOf(original?.channel ?: 0)
    var index by mutableIntStateOf(first)
    var cursor by mutableIntStateOf(start.cues[first].at)
    var preview by mutableStateOf(false)
    private val history=mutableStateListOf<Triple<Score,Int,Int>>()
    val edited get()=history.isNotEmpty() || title!=initialTitle
    val canUndo get()=history.isNotEmpty()
    fun go(i:Int) {
        preview=false
        index=i
        cursor=data.cues[i].at
    }
    fun change(next:Score,select:Int=index) {
        history.add(Triple(data,index,channel))
        if(history.size>(500000/next.cues.size).coerceIn(1,32)) history.removeAt(0)
        data=next
        channel=channel.coerceAtMost(data.channels-1)
        go(select)
    }
    fun undo() {
        val (prev,i,ch)=history.removeAt(history.lastIndex)
        data=prev
        channel=ch
        go(i)
    }
    fun paint(rgb:Int) {
        val cue=data.cues[index]
        fun quantize(c:Int) = ((c+8)/17)*17
        val value=if(data.labels.isEmpty()) rgb else
            (quantize(rgb shr 16) shl 16) or (quantize(rgb shr 8 and 255) shl 8) or quantize(rgb and 255)
        if(cue.colors[channel]!=value) change(data.replaceCue(index,cue.copy(colors=cue.colors.clone().apply { this[channel]=value })))
    }
}

private fun ink(v:Int) = Color(v or 0xff000000.toInt())
private fun clockLabel(ms:Int)="%d:%02d.%02d".format(ms/60000,ms/1000%60,ms/10%100)

@Composable
internal fun ScoreEditor(player:Player,d:ScoreDraft,export:()->Unit) {
    val score=d.data
    val i=d.index
    val cue=score.cues[i]
    val ch=d.channel
    val rgb=cue.colors[ch]
    var pending by remember(cue,ch) { mutableIntStateOf(rgb) }
    var liveBrightness by remember(i,cue){mutableStateOf<Int?>(null)}
    var dragging by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var duration by remember { mutableStateOf(false) }
    var channels by remember { mutableStateOf(false) }
    val busy=player.loading
    fun back() {
        if(busy) return
        if(d.edited) discard=true else player.draft=null
    }
    fun safely(block:()->Unit) {
        try { block() } catch(e:IllegalArgumentException) { player.message=e.message }
    }
    BackHandler { back() }
    if(discard) AlertDialog(onDismissRequest={discard=false},title={Text("放弃未保存的修改？")},
        confirmButton={TextButton(onClick={player.draft=null}){ Text("放弃修改") }},
        dismissButton={TextButton(onClick={discard=false}){ Text("继续编辑") }})
    if(duration) {
        var value by remember { mutableStateOf(score.span(i).toString()) }
        AlertDialog(onDismissRequest={duration=false},title={Text("片段时长")},text={
            OutlinedTextField(value,{value=it.filter(Char::isDigit).take(6)},singleLine=true,
                suffix={Text("毫秒")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
        },confirmButton={
            TextButton(onClick={safely { d.change(score.resizeCue(i,value.toInt()));duration=false }},
                enabled=(value.toIntOrNull() ?: 0) in 1..600000){Text("完成")}
        },dismissButton={TextButton(onClick={duration=false}){Text("取消")}})
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
            IconButton(onClick={back()}){ Icon(Icons.Outlined.Close,"关闭") }
            Text(if(d.original==null)"新建灯谱" else "编辑灯谱",Modifier.weight(1f),fontWeight=FontWeight.SemiBold,fontSize=17.sp,maxLines=1)
            IconButton(onClick={if(d.canUndo)d.undo()},enabled=d.canUndo && !busy){Icon(Icons.Outlined.Undo,"撤销")}
            TextButton(onClick=export,enabled=!busy){Text("导出")}
            Button(onClick={player.saveDraft(d,false)},enabled=d.title.isNotBlank() && !busy,
                contentPadding=PaddingValues(horizontal=14.dp)){Text(if(d.builtin)"存副本" else "保存")}
        }
        if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=10.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                OutlinedTextField(d.title,{d.title=it.take(50)},Modifier.weight(1f),singleLine=true,label={Text("名称")},enabled=!busy)
                if(score.labels.isNotEmpty() || d.original==null && score.format==ScoreFormat.RGB) Box {
                    TextButton(onClick={channels=true}){
                        Text(if(score.labels.isEmpty()) "单通道" else "通道 ${score.label(ch)}")
                        Icon(Icons.Outlined.ExpandMore,null)
                    }
                    DropdownMenu(channels,{channels=false}){
                        if(score.labels.isEmpty()) DropdownMenuItem(text={Text("新建十通道灯谱")},onClick={
                            d.change(score.expandChannels());channels=false
                        }) else repeat(score.channels) { n ->
                            DropdownMenuItem(text={Text("通道 ${score.label(n)}")},onClick={d.channel=n;channels=false})
                        }
                    }
                }
            }
            if(score.format!=ScoreFormat.RGB)Text(if(score.format==ScoreFormat.D8)"D8 · 亮度作用于整段九通道" else "D9 · 导出当前通道",fontSize=13.sp)
            LivePreview(player,d,pending,liveBrightness)
            EditorTimeline(d,pending)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("片段 ${i+1} / ${score.cues.size}",Modifier.weight(1f),fontWeight=FontWeight.Medium)
                IconButton(onClick={safely{d.change(score.insertCue(i,ch,true),i+1)}},enabled=!busy) {
                    Icon(Icons.Outlined.ContentCopy,"复制片段")
                }
                IconButton(onClick={d.change(score.removeCue(i),i.coerceAtMost(score.lastCue()-1))},enabled=!busy && score.cues.size>1) {
                    Icon(Icons.Outlined.DeleteOutline,"删除片段")
                }
                FilledTonalButton(onClick={safely{d.change(score.insertCue(i,ch,false),i+1)}},enabled=!busy) {
                    Icon(Icons.Outlined.Add,null,Modifier.size(18.dp))
                    Text("插入")
                }
            }
            val list=rememberLazyListState()
            LaunchedEffect(i,score.cues.size) {
                if(list.layoutInfo.visibleItemsInfo.none { it.index==i && it.offset>=0 && it.offset+it.size<=list.layoutInfo.viewportEndOffset })
                    list.scrollToItem((i-1).coerceAtLeast(0))
            }
            LazyRow(state=list,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                items(score.cues.size) { n ->
                    val color=if(n==i) pending else score.cues[n].colors[ch]
                    Column(Modifier.width(72.dp).clip(RoundedCornerShape(14.dp)).clickable {d.go(n)}
                        .then(if(n==i) Modifier.border(2.dp,MaterialTheme.colorScheme.primary,RoundedCornerShape(14.dp)) else Modifier)
                        .padding(5.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().height(29.dp).background(ink(score.cues[n].lit(color)),RoundedCornerShape(9.dp)))
                        val span=score.span(n)
                        Text(if(span<1000) "${span}ms" else "${span/1000.0}s",fontSize=12.sp,maxLines=1)
                    }
                }
            }
            Row(verticalAlignment=Alignment.CenterVertically) {
                OutlinedButton(onClick={d.preview=false;duration=true},enabled=!busy) {
                    Icon(Icons.Outlined.Timer,null,Modifier.size(18.dp))
                    Text(" ${score.span(i)} 毫秒")
                }
                Spacer(Modifier.weight(1f))
                Text("渐变到下段",fontSize=13.sp)
                Spacer(Modifier.width(6.dp))
                val bit=1 shl ch
                Switch(i<score.cues.lastIndex && cue.fadeMask and bit != 0,{
                    d.change(score.replaceCue(i,cue.copy(fadeMask=cue.fadeMask xor bit)))
                },enabled=i<score.cues.lastIndex && !busy)
            }
            key(i,cue) {
            Adjustable("片段亮度",cue.brightness,0..100,enabled=!busy,live={liveBrightness=it}){ value ->
                if(value!=cue.brightness)d.change(score.replaceCue(i,cue.copy(brightness=value)))
            }
            if(score.format!=ScoreFormat.D8) Adjustable("起点短振",cue.vibration,0..100,enabled=!busy,
                formatted=if(cue.vibration==0)"关闭" else null){ value ->
                if(value!=cue.vibration)d.change(score.replaceCue(i,cue.copy(vibration=value,hold=false)))
            }
            }
            if(cue.vibration>0) Text("仅发射板播放时短振一次，需开启棒端场控振动。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            key(i,ch) {
                HexColorRow(pending,enabled=!busy){ color ->
                    d.preview=false
                    d.paint(color)
                }
            }
            Palette(pending,105.dp,dragging,{d.preview=false;dragging=!busy;!busy},{pending=it},{
                dragging=false;d.paint(pending)
            })
            LazyRow(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                items(listOf(0x66ccff,0xff5777,0xffac44,0xffee55,0x44dd88,0x9966ff,0xffffff,0)) { c ->
                    Box(Modifier.size(44.dp).clip(CircleShape).clickable(enabled=!busy) { d.paint(c) }.padding(4.dp)
                        .background(ink(c),CircleShape).border(1.dp,Color.Gray.copy(alpha=.2f),CircleShape))
                }
            }
            if(d.original!=null && !d.builtin) TextButton(onClick={player.saveDraft(d,true)},
                enabled=!busy && d.title.isNotBlank(),modifier=Modifier.align(Alignment.CenterHorizontally)) {Text("另存为副本")}
            Spacer(Modifier.height(18.dp))
        }
    }
}
private fun Score.lastCue()=cues.lastIndex

@Composable
private fun EditorTimeline(d:ScoreDraft,pending:Int) {
    val data=d.data
    val channel=d.channel
    DisposableEffect(d){onDispose { d.preview=false }}
    LaunchedEffect(d.preview) {
        if(!d.preview) return@LaunchedEffect
        if(d.cursor>=data.duration) d.cursor=0
        val start=android.os.SystemClock.elapsedRealtime()-d.cursor
        while(d.cursor<data.duration) {
            d.cursor=(android.os.SystemClock.elapsedRealtime()-start).coerceAtMost(data.duration.toLong()).toInt()
            delay(32)
        }
        d.preview=false
    }
    val strip=remember(data,channel,pending,d.index) {
        List(150){ k ->
            val ms=(data.duration.toLong()*k/150).toInt()
            ink(if(data.index(ms)==d.index && pending!=data.cues[d.index].colors[channel]) data.cues[d.index].lit(pending) else data.color(ms,channel))
        }
    }
    val fraction=d.cursor.toFloat()/data.duration
    Box(Modifier.fillMaxWidth().height(52.dp),contentAlignment=Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(horizontal=4.dp).clip(RoundedCornerShape(12.dp))) {
            val step=size.width/strip.size
            strip.forEachIndexed { n,c -> drawRect(c,Offset(n*step,0f),Size(step+1,size.height)) }
            val x=size.width*fraction
            drawLine(Color.White,Offset(x,0f),Offset(x,size.height),3.dp.toPx())
        }
        Slider(fraction,{ value ->
            d.preview=false
            d.cursor=(value*data.duration).roundToInt().coerceIn(0,data.duration)
            d.index=data.index(d.cursor).coerceAtLeast(0)
        },Modifier.fillMaxSize(),colors=SliderDefaults.colors(thumbColor=Color.White,
            activeTrackColor=Color.Transparent,inactiveTrackColor=Color.Transparent))
    }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).background(ink(if(pending!=data.cues[d.index].colors[channel]) data.cues[d.index].lit(pending)
            else data.color(d.cursor,channel)),CircleShape))
        Text("  ${clockLabel(d.cursor)} / ${clockLabel(data.duration)}",fontSize=13.sp,modifier=Modifier.weight(1f))
        FilledTonalButton(onClick={d.preview=!d.preview},contentPadding=PaddingValues(horizontal=14.dp)){
            Icon(if(d.preview) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,null)
            Text(if(d.preview) "暂停" else "预览")
        }
    }
}
