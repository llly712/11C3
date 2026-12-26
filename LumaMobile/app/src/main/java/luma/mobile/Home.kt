package luma.mobile

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.*
import kotlinx.coroutines.*

import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import kotlin.math.roundToInt

private fun shade(rgb:Int)=Color(rgb or 0xff000000.toInt())
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun Home(ble:Ble,player:Player,picker:()->Unit){
    val s by ble.state.collectAsStateWithLifecycle()
    val view=LocalView.current
    val prefs=remember{view.context.getSharedPreferences("palette",0)}
    fun load(key:String)=prefs.getString(key,"")!!.split(",").mapNotNull{it.toIntOrNull()}
    var saved by remember {mutableStateOf(load("saved"))}
    var recent by remember {mutableStateOf(load("recent"))}
    var sheet by remember {mutableStateOf(false)}
    var edit by remember(s.address,s.ready){mutableIntStateOf(0)}
    val names=listOf("常亮","呼吸","彩虹","打歌","爆闪")
    var fade by remember {mutableStateOf(prefs.getBoolean("fade",false))}
    var dragging by remember {mutableStateOf(false)}
    var local by remember(s.address){mutableIntStateOf(s.rgb)}
    var level by remember(s.brightness){mutableFloatStateOf(s.brightness.toFloat())}
    val scope=rememberCoroutineScope()
    var job by remember{mutableStateOf<Job?>(null)}
    val effect=s.preset in 1..4
    val key=0x39+s.preset
    val source=if(effect) s.scenes[key] else null
    val base=source?.let { presetColor(s.preset,it) } ?: s.rgb
    var dragMode by remember { mutableIntStateOf(-1) }
    LaunchedEffect(s.address,s.preset,base,s.ready,s.error){
        if(!dragging && job?.isActive!=true)local=base
    }
    fun tap(){view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)}
    fun manual():Boolean{
        job?.cancel()
        if(!s.ready){picker();return false}
        if(s.rf||s.low)return false
        if(player.playing || player.rgb!=null)player.stop()
        return true
    }
    fun canPaint():Boolean {
        if(!manual())return false
        if(effect && source==null){
            android.widget.Toast.makeText(view.context,"未读取到灯效参数，暂时无法换色",android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        return true
    }
    fun recent(c:Int){
        recent=(listOf(c)+recent).distinct().take(10)
        prefs.edit().putString("recent",recent.joinToString(",")).apply()
    }
    fun choose(c:Int){
        if(!canPaint())return
        tap()
        val start=local
        local=c
        recent(c)
        if(effect) ble.presetTint(s.preset,c)
        else if(fade && s.power) job=scope.launch {
            val address=s.address
            for(i in 1..12){
                if(ble.state.value.address!=address || !ble.state.value.ready || ble.state.value.rf || ble.state.value.preset>0) break
                ble.color(lerp(shade(start),shade(c),i/12f).toArgb() and 0xffffff)
                delay(34)
            }
        } else ble.color(c)
    }
    val accent=MaterialTheme.colorScheme.primary
    BoxWithConstraints(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter){
        val height=maxHeight
        val paletteHeight=(height*.20f).coerceIn(100.dp,180.dp)
        Column(Modifier.widthIn(max=530.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp)){
            Row(Modifier.fillMaxWidth().heightIn(min=76.dp).clickable(onClick=picker),verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f)){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text(s.name,Modifier.weight(1f,false),fontWeight=FontWeight.Bold,fontSize=23.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Icon(Icons.Rounded.ExpandMore,"切换设备")
                    }
                    Row(verticalAlignment=Alignment.CenterVertically){
                        if(!s.ready && s.status.startsWith("正在")) CircularProgressIndicator(Modifier.size(12.dp),strokeWidth=2.dp)
                        else Box(Modifier.size(8.dp).background(if(s.ready)Color(0xff33bbef) else Color.Gray,CircleShape))
                        Spacer(Modifier.width(7.dp))
                        Crossfade(s.status){Text(it,fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                    }
                }
                if(s.ready){
                    Icon(if(s.charge==1) Icons.Rounded.BatteryChargingFull else Icons.Rounded.BatteryFull,null,Modifier.rotate(90f))
                    AnimatedContent(s.battery){Text(if(it<0)"—" else "$it%",fontWeight=FontWeight.Medium)}
                }else Text("连接",color=accent)
            }
            if(s.rf) Row(verticalAlignment=Alignment.CenterVertically){
                Text("场控中",Modifier.weight(1f))
                TextButton(onClick=ble::release){Text("恢复本地控制")}
            } else if(s.low) Text("电量过低，请先充电",color=MaterialTheme.colorScheme.error)
            val banner=if(s.rf)48.dp else if(s.low)24.dp else 0.dp
            Box(Modifier.fillMaxWidth().height((height-paletteHeight-266.dp-banner).coerceIn(180.dp,420.dp))){
                val preview=remember(source,local,s.scenes,s.preset){
                    if(source!=null && local!=base) s.scenes+(key to recolorPreset(s.preset,source,local))
                    else s.scenes
                }
                Wand(if(player.playing)player.rgb?:local else local,s.power,level.roundToInt(),s.preset,Modifier.fillMaxSize(),preview)
                val editable=s.ready && !s.rf && s.preset in 1..4 && s.scenes.containsKey(0x39+s.preset)
                if(editable) TextButton(onClick={edit=s.preset},modifier=Modifier.align(Alignment.TopStart)){
                    Icon(Icons.Rounded.Tune,null,Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("编辑"+names[s.preset])
                }
                Text(if(player.playing)"灯谱播放中" else if(s.preset in 2..3)"效果预览 · 调整第一个颜色" else "效果预览",Modifier.align(Alignment.BottomStart).padding(bottom=5.dp),color=MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=.68f),fontSize=12.sp)
                val source=remember{MutableInteractionSource()}
                val pressed by source.collectIsPressedAsState()
                val scale by animateFloatAsState(if(pressed).88f else 1f,spring(.56f,620f))
                val fill by animateColorAsState(if(s.power)Color(0xff28bbf5) else MaterialTheme.colorScheme.surfaceVariant)
                Box(Modifier.align(Alignment.BottomEnd).padding(bottom=10.dp).scale(scale).size(68.dp).clip(CircleShape).background(fill)
                    .clickable(source,null){
                        if(manual()){
                            tap()
                            ble.power(!s.power)
                            if(!s.power && (s.preset==0 || s.preset<0 && s.rgb==0))ble.color(if(local==0)0x66ccff else local)
                        }
                    },contentAlignment=Alignment.Center){
                    Icon(Icons.Rounded.PowerSettingsNew,if(s.power)"关灯" else "开灯",Modifier.size(36.dp),tint=if(s.power)Color.White else accent)
                }
            }
            Row(Modifier.fillMaxWidth().height(54.dp),verticalAlignment=Alignment.CenterVertically){
                names.forEachIndexed{i,title->
                    val selected=i==s.preset.coerceAtLeast(0)
                    Column(Modifier.weight(1f).clickable{
                        if(manual()){
                            tap()
                            if(i==0)ble.color(local)
                            else if(selected && s.scenes.containsKey(0x39+i))edit=i
                            else ble.preset(i)
                        }
                    }.padding(vertical=9.dp),horizontalAlignment=Alignment.CenterHorizontally){
                        Text(title,fontWeight=if(selected) FontWeight.Bold else FontWeight.Normal,color=if(selected)MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(4.dp))
                        val width by animateDpAsState(if(selected)24.dp else 0.dp)
                        Box(Modifier.size(width,3.dp).background(Color(0xff43bffc),CircleShape))
                    }
                }
            }
            Palette(local,paletteHeight,dragging,{
                dragMode=s.preset
                dragging=canPaint()
                dragging
            },{
                local=it
                if(dragMode<=0 && ble.state.value.preset<=0) ble.color(it)
            },{
                dragging=false
                if(dragMode in 1..4 && ble.state.value.preset==dragMode) ble.presetTint(dragMode,local)
                recent(local)
            })
            Row(Modifier.height(64.dp),verticalAlignment=Alignment.CenterVertically){
                Icon(Icons.Rounded.LightMode,"亮度",Modifier.size(22.dp))
                Slider(level,{level=it},Modifier.padding(horizontal=12.dp).weight(1f),valueRange=0f..100f,onValueChangeFinished={
                    if(s.ready && !s.rf){tap();ble.brightness(level.roundToInt())}else{level=s.brightness.toFloat();if(!s.ready)picker()}
                },colors=SliderDefaults.colors(activeTrackColor=Color(0xff44c2fc),thumbColor=accent))
                Text("${level.roundToInt()}%",fontSize=14.sp)
            }
            Row(Modifier.height(56.dp),verticalAlignment=Alignment.CenterVertically){
                val liked=local in saved
                val pop=remember{Animatable(1f)}
                IconButton(onClick={
                    tap()
                    saved=if(liked)saved-local else (listOf(local)+saved).take(60)
                    prefs.edit().putString("saved",saved.joinToString(",")).apply()
                    scope.launch{pop.snapTo(.6f);pop.animateTo(1f,spring(.38f,440f))}
                }){Icon(if(liked)Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,"收藏颜色",Modifier.scale(pop.value),tint=if(liked)Color(0xffed678d)else LocalContentColor.current)}
                listOf(0x66ccff,0xff83b5,0xab79ff,0xffd53c,0x52e889,0xff5555).forEach{ c->
                    Box(Modifier.weight(1f).fillMaxHeight().clickable{choose(c)},contentAlignment=Alignment.Center){
                        Box(Modifier.size(34.dp).background(shade(c),CircleShape),contentAlignment=Alignment.Center){
                            if(c==0x66ccff)Icon(Icons.Rounded.MusicNote,"天依应援色",Modifier.size(19.dp),tint=Color.White)
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight().clickable{sheet=true},contentAlignment=Alignment.Center){Icon(Icons.Rounded.MoreHoriz,"更多颜色")}
            }
        }
    }
    if(edit in 1..4) SceneEditor(ble,edit){edit=0}
    if(sheet) ModalBottomSheet(onDismissRequest={sheet=false},sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)){
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal=24.dp,vertical=10.dp)){
            val initial=remember { local }
            HexColorRow(initial,confirm=true){c-> sheet=false;choose(c)}
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment=Alignment.CenterVertically){
                Image(painterResource(R.drawable.tianyi),null,Modifier.size(64.dp))
                Text("常亮快捷色渐变",Modifier.weight(1f),fontWeight=FontWeight.Bold)
                Switch(fade,{fade=it;prefs.edit().putBoolean("fade",it).apply()})
            }
            for((name,items) in listOf("我的收藏" to saved,"最近使用" to recent)){
                Text(name,Modifier.padding(vertical=12.dp),style=MaterialTheme.typography.titleMedium)
                if(items.isEmpty())Text("暂无颜色",color=MaterialTheme.colorScheme.onSurfaceVariant)
                items.chunked(5).forEach{chunk->Row{chunk.forEach{c->
                    Box(Modifier.size(50.dp).clickable{sheet=false;choose(c)}.padding(6.dp).background(shade(c),CircleShape))
                }}}
            }
        }
    }
}

@Composable internal fun Palette(rgb:Int,height:Dp,drag:Boolean,start:()->Boolean,move:(Int)->Unit,end:()->Unit){
    val hsv=remember(rgb){FloatArray(3).also{android.graphics.Color.colorToHSV(rgb,it)}}
    val target=Offset(hsv[0]/360f,1-hsv[1])
    val animated by animateOffsetAsState(target,if(drag)snap() else tween(185))
    val radius by animateDpAsState(if(drag)17.dp else 12.dp,spring(.6f,550f))
    val onStart by rememberUpdatedState(start)
    val onMove by rememberUpdatedState(move)
    val onEnd by rememberUpdatedState(end)
    val hue=remember{Brush.horizontalGradient((0..6).map{Color.hsv(it*60f,1f,1f)})}
    Canvas(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(20.dp)).semantics{contentDescription="色盘"}.pointerInput(Unit){
        awaitEachGesture {
            val down=awaitFirstDown()
            if(!onStart())return@awaitEachGesture
            fun pick(p:Offset){
                val h=(p.x/size.width).coerceIn(0f,.999f)*360
                val sat=1-(p.y/size.height).coerceIn(0f,1f)
                onMove(android.graphics.Color.HSVToColor(floatArrayOf(h,sat,1f)) and 0xffffff)
            }
            try{
                down.consume();pick(down.position)
                do{
                    val point=awaitPointerEvent().changes.firstOrNull{it.id==down.id}?:break
                    point.consume()
                    pick(point.position)
                }while(point.pressed)
            }finally{onEnd()}
        }
    }){
        drawRect(hue)
        drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha=0f),Color.White)))
        val r=radius.toPx()
        val pos=Offset((animated.x*size.width).coerceIn(r+5,size.width-r-5),(animated.y*size.height).coerceIn(r+5,size.height-r-5))
        drawCircle(Color.Black.copy(alpha=.16f),r+2.dp.toPx(),pos)
        drawCircle(shade(rgb),r,pos)
        drawCircle(Color.White,r,pos,style=Stroke(3.dp.toPx()))
    }
}
