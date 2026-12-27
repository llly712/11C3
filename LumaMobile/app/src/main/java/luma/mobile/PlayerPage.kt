package luma.mobile

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.semantics.*
import kotlinx.coroutines.flow.*
import kotlin.math.*

private fun scoreTime(ms:Int) = "%d:%02d".format(ms/60000,ms/1000%60)
private fun scoreTint(rgb:Int) = Color(rgb or 0xff000000.toInt())
private val sky = Color(0xFF66CCFF)

@Composable
fun PlayerPage(player:Player, connect:()->Unit) {
    val context = LocalContext.current
    val requestNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(player::importCsv) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri?.let { player.export(it,player.draft?.data ?: player.score) }
    }
    val ready by remember(player) { player.state.map { it.ready }.distinctUntilChanged() }.collectAsState(player.state.value.ready)
    var rename by remember { mutableStateOf<Song?>(null) }
    var delete by remember { mutableStateOf<Song?>(null) }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(player.message) {
        player.message?.let { Toast.makeText(context,it,Toast.LENGTH_SHORT).show() }
        player.message = null
    }
    player.draft?.let { draft ->
        ScoreEditor(player,draft) { export.launch(draft.title.ifBlank { "新灯谱" }+".csv") }
        return
    }
    var generate by remember { mutableStateOf(false) }
    if(generate){Generator(player){generate=false};return}
    val songs = remember(player.library) {
        player.library.sortedWith(compareByDescending<Song> { it.favorite }.thenBy { it.id in demoScores })
    }
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(horizontal=22.dp,vertical=12.dp)) {
        item {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("灯谱",Modifier.weight(1f),fontSize=28.sp,fontWeight=FontWeight.SemiBold)
                TextButton(onClick={ pick.launch(arrayOf("*/*")) },enabled=!player.loading) {
                    Text("导入 CSV")
                }
                FilledTonalButton(onClick={player.edit(true)},enabled=!player.loading) {
                    Icon(Icons.Outlined.Add,null,Modifier.size(18.dp))
                    Text("新建")
                }
            }
            OutlinedButton({player.stop();generate=true},Modifier.fillMaxWidth(),enabled=!player.loading){
                Text("自动生成灯谱  ·  音乐与图片")
            }
            if (player.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            val device by player.state.collectAsState()
            if(device.tx) Text("发射板 · "+device.target.label,
                color=MaterialTheme.colorScheme.primary,fontSize=14.sp)
            if(player.score.format!=ScoreFormat.RGB)Text(player.score.format.name+
                if(device.tx && player.score.format==ScoreFormat.D8)" · 发射板按所选通道转为 D9 播放" else "",
                fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment=Alignment.CenterVertically) {
                AnimatedContent(player.current.title,Modifier.weight(1f),label="曲名") {
                    Text(it,fontSize=22.sp,fontWeight=FontWeight.Medium,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                if (player.score.channels > 1) {
                    var expanded by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick={expanded=true}) {
                            Text("通道 ${player.score.label(player.current.channel)}")
                            Icon(Icons.Outlined.ExpandMore,null)
                        }
                        DropdownMenu(expanded,{expanded=false}) {
                            repeat(player.score.channels) { i ->
                                DropdownMenuItem(text={Text("通道 ${player.score.label(i)}")},onClick={player.channel(i); expanded=false})
                            }
                        }
                    }
                }
                IconButton(onClick={player.favorite(player.current)}) {
                    Icon(if (player.current.favorite) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                        if (player.current.favorite) "取消收藏" else "收藏",
                        tint=if (player.current.favorite) sky else LocalContentColor.current)
                }
            }
            ScoreBar(player)
            Row(Modifier.fillMaxWidth().padding(vertical=12.dp),horizontalArrangement=Arrangement.SpaceEvenly,
                verticalAlignment=Alignment.CenterVertically) {
                IconToggleButton(checked=player.repeat,onCheckedChange={player.repeat=it}) {
                    Icon(Icons.Outlined.Repeat,"循环播放")
                }
                IconButton(onClick={player.stop()}) { Icon(Icons.Outlined.Stop,"停止",Modifier.size(30.dp)) }
                Button(onClick={
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (player.playing) player.pause() else if (!ready) connect() else {
                        player.play()
                        if (player.playing && !player.state.value.simulated && Build.VERSION.SDK_INT >= 33 &&
                            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                            val prefs = context.getSharedPreferences("scores",0)
                            if (!prefs.getBoolean("asked",false)) {
                                prefs.edit().putBoolean("asked",true).apply()
                                requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                    }
                },modifier=Modifier.size(68.dp),shape=CircleShape,contentPadding=PaddingValues(0.dp),
                    colors=ButtonDefaults.buttonColors(containerColor=sky,contentColor=Color(0xff073349))) {
                    PlayGlyph(player.playing)
                }
                Box {
                    var menu by remember { mutableStateOf(false) }
                    TextButton(onClick={menu=true},contentPadding=PaddingValues(2.dp)) {
                        Text("${player.speed.toString().removeSuffix(".0")}×")
                    }
                    DropdownMenu(menu,{menu=false}) {
                        listOf(.5f,.75f,1f,1.25f,1.5f,2f).forEach {
                            DropdownMenuItem(text={Text("$it×")},onClick={player.speed=it;menu=false})
                        }
                    }
                }
            }
            Row(verticalAlignment=Alignment.CenterVertically) {
                Icon(Icons.Outlined.LightMode,"播放亮度",Modifier.size(21.dp))
                Slider(player.level.toFloat(),{player.level=it.roundToInt()},Modifier.weight(1f).padding(horizontal=14.dp),
                    valueRange=0f..100f,onValueChangeFinished={haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)})
                Text("${player.level}%",style=MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("我的灯谱",Modifier.weight(1f),fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                TextButton(onClick={player.edit()},enabled=!player.loading) {
                    Icon(Icons.Outlined.Edit,null,Modifier.size(17.dp))
                    Text(" 编辑")
                }
                TextButton(onClick={export.launch(player.current.title+".csv")},enabled=!player.loading) {
                    Text("导出")
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        items(songs,key={it.id}) { song ->
            val active = player.current.id == song.id
            val builtIn = demoScores[song.id]
            var more by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().heightIn(min=64.dp).clickable { player.select(song) },
                verticalAlignment=Alignment.CenterVertically) {
                if (active && player.playing) PlayingMark()
                else if (builtIn != null) {
                    Canvas(Modifier.size(34.dp)) {
                        repeat(5) { i ->
                            val x = (i+.5f)*size.width/5
                            val y = size.height * listOf(.36f,.17f,.04f,.21f,.31f)[i]
                            drawLine(scoreTint(builtIn.color(i*builtIn.duration/7,0)),Offset(x,y),Offset(x,size.height-y),
                                size.width/7,StrokeCap.Round)
                        }
                    }
                } else Icon(Icons.Outlined.LibraryMusic,null,Modifier.size(34.dp))
                Column(Modifier.weight(1f).padding(horizontal=14.dp)) {
                    Text(song.title,maxLines=1,overflow=TextOverflow.Ellipsis,
                        color=if (active) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                        fontWeight=if(active) FontWeight.SemiBold else FontWeight.Normal)
                    Text(if (builtIn != null) "内置  ·  ${scoreTime(builtIn.duration)}" else "本地灯谱",
                        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (song.favorite) Icon(Icons.Outlined.Favorite,"已收藏",Modifier.size(18.dp),tint=sky)
                Box {
                    IconButton(onClick={more=true}) { Icon(Icons.Outlined.MoreHoriz,"更多操作") }
                    DropdownMenu(more,{more=false}) {
                        DropdownMenuItem(text={Text(if(builtIn==null)"编辑" else "编辑副本")},onClick={
                            more=false
                            player.select(song,editAfter=true)
                        },enabled=!player.loading)
                        DropdownMenuItem(text={Text(if(song.favorite) "取消收藏" else "收藏")},onClick={player.favorite(song);more=false})
                        DropdownMenuItem(text={Text("重命名")},onClick={rename=song;more=false})
                        if (builtIn == null) DropdownMenuItem(text={Text("删除",color=MaterialTheme.colorScheme.error)},
                            onClick={delete=song;more=false},enabled=!player.loading)
                    }
                }
            }
        }
    }
    rename?.let { song ->
        var name by remember(song) { mutableStateOf(song.title) }
        AlertDialog(onDismissRequest={rename=null},title={Text("重命名")},
            text={OutlinedTextField(name,{name=it.take(50)},singleLine=true)},
            confirmButton={TextButton(onClick={player.rename(song,name);rename=null},enabled=name.isNotBlank()){Text("保存")}},
            dismissButton={TextButton(onClick={rename=null}){Text("取消")}})
    }
    delete?.let { song ->
        AlertDialog(onDismissRequest={delete=null},title={Text("删除「${song.title}」？")},
            confirmButton={TextButton(onClick={player.delete(song);delete=null}){Text("删除")}},
            dismissButton={TextButton(onClick={delete=null}){Text("取消")}})
    }
}

@Composable
private fun ScoreBar(player:Player) {
    val score = player.score
    val channel = player.current.channel
    val pos = player.position
    val progress = pos.toFloat()/score.duration
    DisposableEffect(player) { onDispose { player.seek(player.position,false) } }
    Box(Modifier.fillMaxWidth().height(78.dp),contentAlignment=Alignment.Center) {
        Crossfade(score to channel,animationSpec=tween(230),label="灯谱") { (data,ch) ->
            val strip = remember(data,ch) { List(112) { scoreTint(data.color((it * data.duration.toLong()/112).toInt(),ch)) } }
            Canvas(Modifier.fillMaxWidth().padding(horizontal=10.dp).height(58.dp).clip(RoundedCornerShape(14.dp))) {
                val step = size.width/strip.size
                strip.forEachIndexed { i,c ->
                    drawRect(c,Offset(i*step,0f),Size(step+1f,size.height))
                }
                drawRect(Color.Black.copy(alpha=.25f),size=Size(size.width*progress,size.height))
                val x = progress*size.width
                drawLine(Color.White,Offset(x,0f),Offset(x,size.height),3.dp.toPx())
            }
        }
        Slider(progress,{player.seek((it*score.duration).roundToInt(),true)},modifier=Modifier.fillMaxSize(),
            onValueChangeFinished={player.seek(player.position,false)},
            colors=SliderDefaults.colors(thumbColor=Color.White,activeTrackColor=Color.Transparent,inactiveTrackColor=Color.Transparent,
                activeTickColor=Color.Transparent,inactiveTickColor=Color.Transparent))
    }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(scoreTime(pos),style=MaterialTheme.typography.bodySmall)
        Spacer(Modifier.weight(1f))
        Box(Modifier.size(16.dp).background(scoreTint(mixRgb(0,score.color(pos,channel),player.level/100.0)),CircleShape))
        Spacer(Modifier.weight(1f))
        Text(scoreTime(score.duration),style=MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun PlayGlyph(playing:Boolean) {
    val f by animateFloatAsState(if (playing) 1f else 0f,tween(175),label="播放")
    val tint = LocalContentColor.current
    Canvas(Modifier.size(30.dp).semantics { contentDescription=if(playing) "暂停" else "播放" }) {
        val w = size.width
        fun bar(x1:Float,x2:Float,y1:Float,y2:Float) {
            drawPath(Path().apply {
                moveTo(x1*w,y1*w);lineTo(x2*w,y2*w)
                lineTo(x2*w,(1-y2)*w);lineTo(x1*w,(1-y1)*w);close()
            },tint)
        }
        bar(.21f-.04f*f,.54f-.14f*f,.08f,.29f-.21f*f)
        bar(.54f+.06f*f,.87f-.04f*f,.29f-.21f*f,.5f-.42f*f)
    }
}

@Composable
private fun PlayingMark() {
    val phase by rememberInfiniteTransition(label="节拍").animateFloat(0f,6.283f,
        infiniteRepeatable(tween(900,easing=LinearEasing)),label="声波")
    Canvas(Modifier.size(34.dp)) {
        repeat(4) { i ->
            val x = size.width*(i+.5f)/4
            val y = size.height*(.21f+.12f*sin(phase+i*1.7f))
            drawLine(sky,Offset(x,y),Offset(x,size.height-y),size.width/7,StrokeCap.Round)
        }
    }
}
