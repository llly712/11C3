@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package luma.mobile

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val ink @Composable get() = MaterialTheme.colorScheme.onSurface
private val muted @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
private val accent @Composable get() = MaterialTheme.colorScheme.primary

private val icons = listOf(Icons.Outlined.Info, Icons.Outlined.Lightbulb, Icons.Outlined.Vibration,
    Icons.Outlined.BatteryChargingFull, Icons.Outlined.Sensors)

@Composable
fun SettingsPage(ble: Ble, pick: () -> Unit) {
    val device by ble.state.collectAsState()
    key(device.ready,device.address) {
        val scope = rememberCoroutineScope()
        val session = remember { SettingsSession(ble,scope) }
        var group by remember { mutableStateOf(Group.Root) }
        var reload by remember { mutableIntStateOf(0) }
        val progress = remember { Animatable(0f) }
        PredictiveBackHandler(enabled = group != Group.Root) { gesture ->
            try {
                gesture.collect { progress.snapTo(it.progress) }
                group = Group.Root
                progress.snapTo(0f)
            } catch (e: CancellationException) {
                progress.animateTo(0f,spring(stiffness=600f))
                throw e
            }
        }
        LaunchedEffect(group,reload) {
            if(device.ready) session.refresh(group)
        }
        Column(Modifier.fillMaxSize().graphicsLayer {
            translationX = size.width * progress.value * .56f
            alpha = 1f - progress.value * .45f
        }) {
            Row(Modifier.fillMaxWidth().heightIn(min=74.dp).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                if(group != Group.Root) IconButton({group=Group.Root}) {
                    Icon(Icons.Outlined.ArrowBack,"返回",tint=ink)
                } else Spacer(Modifier.width(12.dp))
                Text(group.label,Modifier.weight(1f),color=ink,fontSize=if(group==Group.Root) 28.sp else 22.sp,
                    fontWeight=FontWeight.SemiBold)
                AnimatedVisibility(session.saved,enter=fadeIn()+scaleIn(),exit=fadeOut()) {
                    Icon(Icons.Outlined.CheckCircle,"已保存",tint=accent,modifier=Modifier.padding(end=8.dp))
                }
                if(session.busy) CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp)
                if(device.ready) IconButton({ reload++ },enabled=!session.busy) {
                    Icon(Icons.Outlined.Refresh,"刷新")
                }
            }
            if(device.simulated && group != Group.Root) Note("模拟设备")
            AnimatedContent(group,transitionSpec={
                val d = if(targetState == Group.Root) -1 else 1
                (slideInHorizontally(tween(240)){ d*it/6 } + fadeIn(tween(200))) togetherWith
                    (slideOutHorizontally(tween(180)){ -d*it/6 } + fadeOut(tween(140)))
            },label="设置页面") { current ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom=40.dp)) {
                    if(current==Group.Root) {
                        Entry(if(device.ready) device.name else "连接荧光棒",when {
                            device.simulated -> "模拟设备"
                            device.ready -> if(device.battery>=0) "已连接 · ${device.battery}%" else "已连接"
                            else -> device.status
                        },Icons.Outlined.Bluetooth,action=pick)
                        ModelEntry()
                        Spacer(Modifier.height(20.dp))
                        Group.values().drop(1).forEachIndexed { i,g ->
                            Entry(g.label,icon=icons[i],action={ if(device.ready) group=g else pick() })
                        }
                    } else if(current==group) {
                        if(session.error!=null) Entry(session.error!!, "重试", action={reload++})
                        else if(!current.keys.all { session.params.containsKey(it) }) {
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal=24.dp))
                        } else key(session.revision,current) {
                            when(current) {
                                Group.Info -> session.DeviceInfo(device)
                                Group.Light -> session.LightOptions()
                                Group.Motor -> session.MotorOptions(device)
                                Group.Power -> session.PowerOptions(device)
                                Group.Radio -> session.RadioOptions(device)
                                else -> Unit
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Entry(title:String, value:String="", icon: ImageVector?=null, action:(()->Unit)?=null,
                  trailing:(@Composable ()->Unit)?=null) {
    val haptic = LocalHapticFeedback.current
    Row(Modifier.fillMaxWidth().then(if(action!=null) Modifier.clickable {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        action()
    } else Modifier).heightIn(min=if(icon!=null) 68.dp else 56.dp)
        .padding(horizontal=24.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
        if(icon!=null) Icon(icon,null,Modifier.padding(end=18.dp).size(24.dp),tint=ink)
        Text(title,Modifier.weight(1f),fontSize=16.sp,color=ink,maxLines=2,overflow=TextOverflow.Ellipsis)
        if(value.isNotEmpty()) Text(value,Modifier.widthIn(max=172.dp),color=muted,fontSize=14.sp,maxLines=2)
        if(trailing!=null) trailing()
        else if(action!=null) Icon(Icons.Outlined.ChevronRight,null,Modifier.padding(start=6.dp).size(19.dp),tint=muted)
    }
}

@Composable
private fun Section(title:String) {
    Text(title,Modifier.padding(start=24.dp,top=24.dp,bottom=6.dp),color=accent,fontWeight=FontWeight.Medium,fontSize=14.sp)
}

@Composable
private fun Note(body:String) {
    Text(body,Modifier.padding(horizontal=24.dp,vertical=6.dp),color=muted,fontSize=13.sp,lineHeight=20.sp)
}

@Composable
private fun SettingsSession.Toggle(title:String,checked:Boolean,change:(Boolean)->Unit) {
    Entry(title,action={if(!busy) change(!checked)}) {
        Switch(checked,null,enabled=!busy)
    }
}

@Composable
internal fun Adjustable(title:String,x:Int,range:IntRange,suffix:String="%",enabled:Boolean=true,
                       formatted: String?=null,live:((Int?)->Unit)?=null,commit:(Int)->Unit) {
    var dragging by remember(x) { mutableStateOf<Float?>(null) }
    val haptic = LocalHapticFeedback.current
    val display = dragging?.roundToInt() ?: x
    Column(Modifier.padding(horizontal=24.dp).padding(top=12.dp)) {
        Row {
            Text(title,Modifier.weight(1f),fontSize=16.sp,color=ink)
            Text(if(dragging==null && formatted!=null) formatted else "$display$suffix",color=muted,fontSize=14.sp)
        }
        Slider(value=dragging ?: x.toFloat(),onValueChange={dragging=it;live?.invoke(it.roundToInt())},
            enabled=enabled,valueRange=range.first.toFloat()..range.last.toFloat(),
            onValueChangeFinished={
                dragging?.let {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if(it.roundToInt()!=x || formatted!=null) commit(it.roundToInt())
                }
                live?.invoke(null)
                dragging=null
            })
    }
}

@Composable
private fun SettingsSession.Adjust(title:String,k:Int,range:IntRange=0..100,suffix:String="%") {
    Adjustable(title,number(k),range,suffix,!busy) { set(k,it) }
}

@Composable
private fun Editor(title:String,summary:String="",preview:Color?=null,content:@Composable ColumnScope.(close:()->Unit)->Unit) {
    var open by remember { mutableStateOf(false) }
    Entry(title,summary,action={open=true},trailing=if(preview==null) null else {
        @Composable {
            Box(Modifier.size(28.dp).clip(CircleShape).background(preview).border(1.dp,muted.copy(alpha=.25f),CircleShape))
        }
    })
    if(open) ModalBottomSheet(onDismissRequest={open=false},sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(bottom=20.dp)) {
            Text(title,Modifier.padding(horizontal=24.dp,vertical=12.dp),fontSize=21.sp,fontWeight=FontWeight.SemiBold)
            content { open=false }
        }
    }
}

@Composable
private fun SaveButton(enabled:Boolean,save:()->Unit) {
    Button(onClick=save,enabled=enabled,modifier=Modifier.padding(horizontal=24.dp,vertical=12.dp).fillMaxWidth().heightIn(min=48.dp)) {
        Text("保存")
    }
}

@Composable
private fun SettingsSession.Choose(title:String,k:Int,choices:Map<Int,String>) {
    val x=number(k)
    Editor(title,choices.getValue(x)) { close ->
        choices.forEach { (i,label) ->
            Entry(label,action={ if(!busy) { if(i!=x) set(k,i); close() } }) {
                if(i==x) Icon(Icons.Outlined.Check,null,tint=accent)
            }
        }
    }
}

private fun labels(vararg labels:String) = labels.indices.associateWith { labels[it] }

@Composable
private fun SettingsSession.ColorEditor(title:String,k:Int) {
    val v=params.getValue(k)
    fun swatch(b:ByteArray) = Color(b.u(0),b.u(1),b.u(2))
    Editor(title,preview=swatch(v)) { close ->
        var draft by remember { mutableStateOf(v) }
        Box(Modifier.padding(horizontal=24.dp).fillMaxWidth().height(48.dp).clip(MaterialTheme.shapes.medium).background(swatch(draft)))
        listOf("红","绿","蓝").forEachIndexed { i,name ->
            var level by remember(draft) { mutableFloatStateOf(draft.u(i).toFloat()) }
            Row(Modifier.padding(horizontal=24.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(name,color=ink)
                Slider(level,{level=it; draft=draft.copyOf().apply { this[i]=it.roundToInt().toByte() }},
                    Modifier.weight(1f).padding(horizontal=12.dp),valueRange=0f..255f)
                Text(level.roundToInt().toString(),Modifier.width(36.dp),color=muted)
            }
        }
        if(k==0x39) whiteModes.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().padding(horizontal=20.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                pair.forEach { (title,data) ->
                    FilterChip(draft.contentEquals(data),{draft=data},{Text(title)},Modifier.weight(1f))
                }
            }
        }
        SaveButton(!busy && !draft.contentEquals(v)) { batch(mapOf(k to draft));close() }
    }
}

@Composable
private fun SettingsSession.DeviceInfo(d:StickState) {
    val name=params.getValue(0x1e).decodeToString()
    Editor("设备名称",name.ifEmpty { "默认" }) { close ->
        var s by remember { mutableStateOf(name) }
        OutlinedTextField(s,{ s=it },singleLine=true,isError=!validName(s),placeholder={Text("默认名称")},
            modifier=Modifier.fillMaxWidth().padding(horizontal=24.dp))
        Note("最多 15 个字节，留空恢复默认名称")
        SaveButton(!busy && validName(s) && s!=name) { batch(mapOf(0x1e to s.toByteArray()));close() }
    }
    Entry("蓝牙信号",if(d.rssi<0) "${d.rssi} dBm" else "—")
    Entry("设备时间",if(d.epoch>0) SimpleDateFormat("MM-dd HH:mm:ss",Locale.CHINA).format(Date(d.epoch*1000)) else "未校时")
    Entry("与手机时间同步",action={ action { ble.syncTime() } })
    Section("电池")
    Entry("剩余电量",if(d.battery<0) "—" else "${d.battery}%")
    Entry("电池电压",if(d.mv>0) "%.3f V".format(Locale.CHINA,d.mv/1000.0) else "—")
    Entry("充电状态（估算）",when(d.charge){1->"充电中";2->"已充满";else->"未检测到充电"})
    Section("离线 Wi-Fi 记录")
    val record=d.scanRecord
    Entry("读取 BSSID",if(d.simulated)"模拟数据" else if(d.scanCount>0)"${d.scanCount} 个" else "刷新",
        action={ action { ble.readScan() } })
    if(record!=null && record.points.isNotEmpty()){
        Note(if(record.time==0L)"设备未校时" else SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.CHINA).format(Date(record.time*1000)))
        androidx.compose.foundation.text.selection.SelectionContainer {
            Column { record.points.sortedByDescending { it.signal }.forEach { ap ->
                Entry(ap.bssid,"${ap.signal} dBm")
            } }
        }
    } else Note(if(d.scanCount>0)"点击读取最近保存的记录" else "暂无记录。荧光棒断开蓝牙后才会扫描。")
    Section("查找")
    Entry(if(d.finding) "停止查找" else "查找荧光棒",icon=Icons.Outlined.LocationSearching,
        action={ action { ble.find(!d.finding) } })
    Note(if(d.mv in 1..3299) "电压过低，请先充电" else "查找时荧光棒会闪灯或振动")
}

@Composable
private fun SettingsSession.LightOptions() {
    Adjust("最高亮度",1)
    Adjust("内置灯效亮度",0x36)
    Adjust("灯效速度",0x1c,10..255)
    Adjust("渐变时长",0x34,0..5000," 毫秒")
    Section("开机")
    Toggle("使用自定义设置",number(11)==1){set(11,if(it) 1 else 0)}
    if(number(11)==1) {
        Choose("开机灯效",12,labels("无预设","呼吸","彩虹","打歌","爆闪"))
        Adjust("默认亮度",13)
    }
    Note("重新通电时保持熄灯，手动点亮时应用设置")
    if(0x3a in params) {
        Section("编辑内置灯效")
        var editor by remember { mutableIntStateOf(0) }
        sceneNames.forEachIndexed { i,title -> Entry(title,action={editor=i+1}) }
        if(editor>0) SceneEditor(ble,editor){ editor=0 }
    }
    Section("色彩")
    ColorEditor("满电提示颜色",0x37)
    ColorEditor("白平衡",0x39)
}

private val channels = (0..8).associateWith { "通道 $it" }

@Composable
private fun SettingsSession.MotorOptions(d:StickState) {
    Toggle("马达",d.motor){action { ble.motor(it) }}
    if(!d.motor) Note("马达已关闭，以下设置会保留")
    val events=Vibration.values()
    val levels=events.map { number(it.strength) }
    fun all(level:Int) = batch(events.associate { it.strength to octets(level) })
    Adjustable("统一强度",levels.average().roundToInt(),0..100,enabled=!busy,
        formatted=if(levels.distinct().size>1) "各场景不同" else null) { all(it) }
    Row(Modifier.fillMaxWidth().padding(horizontal=24.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){
        listOf("轻柔" to 30,"适中" to 60,"强烈" to 100).forEach { (label,v) ->
            OutlinedButton({all(v)},Modifier.weight(1f),enabled=!busy,contentPadding=PaddingValues(4.dp)) { Text(label) }
        }
    }
    Note("统一调整按键、节拍、找回和近场发现的强度")
    events.forEach { ev ->
        key(ev) {
            val enabled = (number(2) and ev.flag)!=0 && (ev!=Vibration.Nearby || number(0x2c)==1)
            Section(ev.title)
            Toggle("${ev.title}振动",enabled){event(ev.flag,it)}
            if(enabled) {
                Adjust("强度",ev.strength)
                val ms=number(ev.duration)
                NumberOption("持续时间",ev.duration,if(ev==Vibration.Beat) 0..1000 else 0..65535,"毫秒",if(ms==0) "默认 · 50 毫秒" else "$ms 毫秒")
            }
        }
    }
    Section("场控")
    val rf = (number(2) and 16)!=0
    Toggle("场控振动",rf){ event(16,it) }
    if(rf) Choose("振动通道",0x27,channels+(255 to "不单独指定"))
    Note("场控振动的强度和时长由现场指定")
}

@Composable
private fun NumericInput(title:String,text:String,range:IntRange,valid:Boolean,change:(String)->Unit) {
    OutlinedTextField(text,{if(it.length<=5 && it.all { c -> c in '0'..'9' }) change(it)},
        label={ Text(title) },singleLine=true,isError=!valid,
        keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=androidx.compose.ui.text.input.KeyboardType.Number),
        supportingText={if(!valid) Text("${range.first} 至 ${range.last}")},
        modifier=Modifier.fillMaxWidth().padding(horizontal=24.dp))
}

@Composable
private fun SettingsSession.NumberOption(title:String,k:Int,range:IntRange,unit:String,summary:String) {
    Editor(title,summary) { close ->
        var text by remember { mutableStateOf(number(k).toString()) }
        val valid = (text.toIntOrNull() ?: -1) in range
        NumericInput(unit,text,range,valid){ text=it }
        SaveButton(valid && !busy && text.toIntOrNull()!=number(k)){set(k,text.toInt());close()}
    }
}

private fun minutes(v:Int) = if(v==0) "关闭" else if(v%60==0) "${v/60} 小时" else "$v 分钟"

@Composable
private fun SettingsSession.PowerOptions(d:StickState) {
    val p=SleepPolicy.decode(params.getValue(0x38))
    Entry("低电保护",when {
        d.low -> "保留电量 · 静默"
        d.battery in 0..14 -> "仅按键振动"
        d.battery<0 -> "—"
        else -> "正常"
    })
    if(0x3f in params && 0x3e in params) {
        StandbyOptions(d)
    } else Choose("省电模式",0x33,labels("关闭","省电","极限省电"))
    if(0x3f !in params && number(0x33)==2) Note("极限省电时部分互动和灯光会暂停")
    Section("空闲时")
    Editor("自动休眠",minutes(p.minutes)) { close ->
        var m by remember { mutableStateOf(p.minutes.toString()) }
        val valid=(m.toIntOrNull() ?: -1) in 0..43200
        NumericInput("分钟",m,0..43200,valid) {m=it}
        Note("设为 0 可关闭定时休眠。休眠后按键唤醒。")
        SaveButton(valid && !busy && m.toIntOrNull()!=p.minutes) {
            batch(mapOf(0x38 to p.copy(minutes=m.toInt()).encode()))
            close()
        }
    }
    NumberOption("自动关灯",10,0..65535,"分钟，0 为关闭",minutes(number(10)))
    Note("自动关灯仅在手机断开且没有场控时生效")
    Section("高级")
    Editor("电池容量与扫描","${p.capacity} mAh") { close ->
        var c by remember { mutableStateOf(p.capacity.toString()) }
        var r by remember { mutableStateOf(p.reserve.toString()) }
        var s by remember { mutableStateOf(p.scan.toString()) }
        val next=p.copy(capacity=c.toIntOrNull()?:-1,reserve=r.toIntOrNull()?:-1,scan=s.toIntOrNull()?:-1)
        NumericInput("电池容量 · mAh",c,100..10000,next.capacity in 100..10000){c=it}
        val reserveRange=1..next.capacity.coerceIn(100,10000)
        NumericInput("保留容量 · mAh",r,reserveRange,next.reserve in 1..next.capacity){r=it}
        NumericInput("休眠扫描间隔 · 分钟",s,5..1440,next.scan==0 || next.scan in 5..1440){s=it}
        Note("间隔设为 0 可关闭扫描。进入保留电量后，灯光和常规振动暂停。")
        SaveButton(!busy && next.valid && next!=p) {batch(mapOf(0x38 to next.encode()));close()}
    }
    Choose("USB 输入限流",0x35,mapOf(100 to "100 mA",500 to "500 mA"))
}

@Composable
private fun SettingsSession.RadioOptions(d:StickState) {
    Entry("控制方式",if(d.rf) "场控中" else "本地")
    if(d.rf) Entry("恢复本地控制",action={ble.release()})
    Toggle("接收 433 场控",number(0x19)==1){set(0x19,if(it) 1 else 0)}
    Section("近场")
    Toggle("近场互动",number(0x2a)==1){set(0x2a,if(it) 1 else 0)}
    ColorEditor("近场颜色",0x2b)
    Toggle("发现时振动",number(0x2c)==1 && (number(2) and 32)!=0){event(32,it)}
    val threshold=number(0x30)
    Adjustable("碰一碰灵敏度",(-threshold).coerceIn(0,100),0..100,enabled=!busy,
        formatted=if(threshold !in -100..0) "自定义" else null){set(0x30,-it)}
    Section("高级")
    if(0x40 in params) MappingEditor()
    Choose("场控通道",7,channels)
    NumberOption("场控区号",0x28,0..65535,"区号",number(0x28).toString())
}



private val sceneNames=listOf("呼吸","彩虹","打歌","爆闪")
private val fieldEffects=listOf("常亮","呼吸","双闪","彩虹","心跳","慢闪","快闪","渐亮渐灭","彩虹呼吸","随机星闪","求救信号","白色爆闪")

@Composable
private fun SettingsSession.MappingEditor() {
    val original=params.getValue(0x40)
    Editor("场控灯效替换","已替换 ${original.count { it.toInt()!=0 }} 项") { close ->
        var draft by remember(original) { mutableStateOf(original) }
        var selected by remember { mutableIntStateOf(-1) }
        val targets=listOf("跟随现场")+sceneNames
        Note("替换后使用棒内灯效，亮度、时长和振动仍跟随现场。")
        fieldEffects.forEachIndexed { i,title ->
            Entry(title,targets[draft.u(i)],action={selected=if(selected==i) -1 else i})
            if(selected==i) {
                targets.forEachIndexed { j,name ->
                    Entry("    $name",action={
                        draft=draft.copyOf().apply { this[i]=j.toByte() }
                        selected=-1
                    }) { if(draft.u(i)==j) Icon(Icons.Outlined.Check,null,tint=accent) }
                }
            }
        }
        SaveButton(!busy && !draft.contentEquals(original)) { batch(mapOf(0x40 to draft));close() }
    }
}

@Composable
private fun SettingsSession.StandbyOptions(device: StickState) {
    val timing=params.getValue(0x3e)
    val status=if(device.simulated) simulatedStandby(number(0x33),device.power||device.rf||device.finding,
        device.low,timing,params[0x19]?.u(0)==1) else params.getValue(0x3f)
    val levels=listOf("一级","二级","三级")
    Choose("省电策略",0x33,labels("自动","至少二级","始终三级"))
    Editor("当前档位",levels[status.u(0)]) { close ->
        Entry("处理器频率下限","${status.u(1)} MHz")
        Entry("常规广播间隔下限","${status.wordAt(2)} 毫秒")
        listOf("场控接收","允许定时休眠","蓝牙节能支持","场控降频适配").forEachIndexed { i,title ->
            Entry(title,if(status.u(4+i)==1) "是" else "否")
        }
        Note("连接期间不进行常规广播。返回列表后可点右上角刷新。")
        TextButton(close,Modifier.padding(start=12.dp)) {Text("完成")}
    }
    Note("三级会暂停后台蓝牙扫描，保留蓝牙连接、按键和场控接收。")
    if(status.u(5)==0) Note("开启场控接收时，电量高于保留线不会定时休眠。")
    Editor("自动进入三级",minutes(timing.wordAt(0))) { close ->
        var text by remember { mutableStateOf(timing.wordAt(0).toString()) }
        val x=text.toIntOrNull() ?: -1
        NumericInput("关灯后空闲分钟数",text,0..43200,x in 0..43200){text=it}
        Note("设为 0 可关闭自动进入三级。")
        SaveButton(!busy && x in 0..43200 && x!=timing.wordAt(0)) {
            batch(mapOf(0x3e to word(x)+timing.copyOfRange(2,8)))
            close()
        }
    }
    Editor("高级广播间隔") { close ->
        var fields by remember { mutableStateOf(List(3){timing.wordAt(2+2*it).toString()}) }
        val values=fields.map { it.toIntOrNull() ?: -1 }
        levels.forEachIndexed { i,label ->
            NumericInput("$label · 毫秒",fields[i],100..10000,values[i] in 100..10000) { text ->
                fields=fields.toMutableList().apply { this[i]=text }
            }
        }
        val ordered=values.zipWithNext().all { it.first<=it.second }
        Note(if(ordered) "间隔越长越省电，手机发现设备可能需要更久。" else "后一级的间隔不能短于前一级。")
        val next=if(ordered && values.all { it in 100..10000 })
            timing.copyOfRange(0,2)+word(values[0])+word(values[1])+word(values[2]) else null
        SaveButton(!busy && next!=null && !next.contentEquals(timing)) {
            if(next!=null) batch(mapOf(0x3e to next))
            close()
        }
    }
}


@Composable
fun SceneEditor(ble:Ble, id:Int, close:()->Unit) {
    require(id in 1..4)
    val device by ble.state.collectAsState()
    val address=remember { device.address }
    val k=0x39+id
    val scope=rememberCoroutineScope()
    var revision by remember(id) { mutableIntStateOf(0) }
    var original by remember(id,revision) { mutableStateOf<ByteArray?>(null) }
    var error by remember(id,revision) { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var confirmed by remember { mutableStateOf(false) }
    fun verifyDevice() {
        check(ble.state.value.ready && ble.state.value.address==address)
    }
    suspend fun read(key:Int):ByteArray {
        verifyDevice()
        val v=checkedValue(key,ble.readKey(key))
        verifyDevice()
        ble.cacheScene(key,v)
        return v
    }
    LaunchedEffect(k,revision) {
        try { original=read(k) }
        catch(e:CancellationException) { throw e }
        catch(e:Exception) { error="未读到灯效，请检查连接和固件支持。" }
    }
    val same=device.ready && device.address==address
    ModalBottomSheet(onDismissRequest={if(!saving) close()},
        sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true,confirmValueChange={ !saving })) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(bottom=16.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal=24.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(sceneNames[id-1],Modifier.weight(1f),fontSize=24.sp,fontWeight=FontWeight.SemiBold)
                if(device.simulated) Text("模拟设备",color=muted)
                IconButton(close,enabled=!saving) { Icon(Icons.Outlined.Close,"关闭") }
            }
            val source=original
            when {
                !same -> Note("设备已断开或切换，请重新打开。")
                error!=null -> Entry(error!!,"重新读取",action={revision++})
                source==null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal=24.dp))
                confirmed -> Entry("已保存",icon=Icons.Outlined.CheckCircle)
                else -> key(k,revision) {
                    SceneForm(id,source,saving,device.scenes[0x1c]?.u(0) ?: 100) { value ->
                        saving=true
                        scope.launch {
                            try {
                                saveEdits(mapOf(k to source),mapOf(k to value),::read) { key,data ->
                                    verifyDevice()
                                    ble.writeKey(key,data)
                                    verifyDevice()
                                    ble.cacheScene(key,data)
                                }
                                confirmed=true
                                kotlinx.coroutines.delay(450)
                                close()
                            } catch(e:CancellationException) { throw e }
                            catch(e:Exception) { error="未能确认更改，请重新读取。" }
                            finally { saving=false }
                        }
                    }
                }
            }
        }
    }
}

private fun ByteArray.swatch(i:Int) = Color(u(i),u(i+1),u(i+2))

@Composable
private fun SceneForm(id:Int,source:ByteArray,saving:Boolean,speed:Int,save:(ByteArray)->Unit) {
    var draft by remember { mutableStateOf(source) }
    val single=id==1 || id==4
    val timing=if(single) 3 else 0
    val count=when(id){2->draft.u(3);3->draft.u(2);else->1}
    val range=if(id<=2) 300..60000 else 100..10000
    var period by remember { mutableStateOf(source.wordAt(timing).toString()) }
    val ms=period.toIntOrNull() ?: -1
    var selected by remember { mutableIntStateOf(0) }
    fun update(i:Int,value:Int) { draft=draft.copyOf().apply { this[i]=value.toByte() } }
    fun swatchOffset(index:Int)=if(single) 0 else 4+3*index
    val colors=List(count){draft.swatch(swatchOffset(it))}
    val display=when(id) {
        1 -> {
            val dim=androidx.compose.ui.graphics.lerp(Color.Black,colors.first(),draft.u(5)/100f)
            listOf(dim,colors.first(),dim)
        }
        2 -> {
            val loop=if(count==0) listOf(Color.Red,Color.Green,Color.Blue,Color.Red) else colors+colors.first()
            if(draft.u(2)==1) loop.reversed() else loop
        }
        else -> colors
    }
    Row(Modifier.fillMaxWidth().padding(horizontal=24.dp,vertical=12.dp).height(36.dp).clip(MaterialTheme.shapes.small)) {
        when(id) {
            4 -> {
                Box(Modifier.fillMaxHeight().weight(draft.u(5).toFloat()).background(colors.first()))
                Box(Modifier.fillMaxHeight().weight(100f-draft.u(5)).background(Color.Black))
            }
            3 -> colors.forEach { Box(Modifier.fillMaxHeight().weight(1f).background(it)) }
            else -> Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(display)))
        }
    }
    val duration=if(ms in range) ms*100.0/speed.coerceAtLeast(1) else null
    val info=when {
        duration==null -> ""
        id==4 -> " · %.2f Hz".format(Locale.CHINA,1000.0/duration)
        else -> " · 每轮 %.2f 秒".format(Locale.CHINA,duration*(if(id==3) count else 1)/1000)
    }
    Note("一轮预览$info · 速度 $speed%")
    if(!single) {
        Row(Modifier.fillMaxWidth().padding(horizontal=24.dp).horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            val choices=if(id==2) listOf(0,2,3,4) else listOf(1,2,3,4)
            choices.forEach { n ->
                FilterChip(count==n,{
                    selected=0
                    update(if(id==2) 3 else 2,n)
                },{Text(if(n==0) "色轮" else "${n}色")})
            }
        }
    }
    if(count>0) {
        val offset=swatchOffset(selected.coerceIn(0,count-1))
        Row(Modifier.fillMaxWidth().padding(horizontal=22.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(if(single) "灯色" else "选择要调整的颜色",Modifier.weight(1f),color=muted)
            colors.forEachIndexed { i,color ->
                Box(Modifier.size(48.dp).semantics {contentDescription="第${i+1}个颜色"}.clip(CircleShape)
                    .clickable { selected=i }.padding(4.dp)
                    .border(if(i==selected) 2.dp else 1.dp,if(i==selected) accent else muted.copy(alpha=.35f),CircleShape)
                    .padding(4.dp).clip(CircleShape).background(color))
            }
        }
        var picking by remember { mutableStateOf(false) }
        val color=(draft.u(offset) shl 16) or (draft.u(offset+1) shl 8) or draft.u(offset+2)
        key(offset) {
            Box(Modifier.padding(horizontal=24.dp,vertical=6.dp)){
                HexColorRow(color,enabled=!saving){rgb ->
                    draft=draft.copyOf().also { octets(rgb ushr 16,rgb ushr 8,rgb).copyInto(it,offset) }
                }
            }
        }
        Box(Modifier.padding(horizontal=24.dp)){
            Palette(color,104.dp,picking,{picking=!saving;picking},{ rgb ->
                draft=draft.copyOf().also { octets(rgb ushr 16,rgb ushr 8,rgb).copyInto(it,offset) }
            },{picking=false})
        }
        TextButton(onClick={
            draft=draft.copyOf().also { octets(102,204,255).copyInto(it,offset) }
        },modifier=Modifier.padding(start=12.dp)) {Text("用天依应援色")}
    }
    NumericInput(if(id==3) "每色时长 · 毫秒" else "周期 · 毫秒",period,range,ms in range){period=it}
    when(id) {
        1 -> Adjustable("最低亮度",draft.u(5),0..100) { update(5,it) }
        2 -> Entry("反向循环",action={update(2,1-draft.u(2))}){ Switch(draft.u(2)==1,null) }
        3 -> {
            Adjustable("振动间隔",draft.u(3),0..16," 步",formatted=if(draft.u(3)==0) "关闭" else null){ update(3,it) }
            Note("振动强度和时长可在「振动与反馈」的节拍设置中调整。")
        }
        4 -> {
            Adjustable("点亮占比",draft.u(5),1..99) {update(5,it)}
            Note("爆闪可能引起不适。正在使用此灯效时，保存会立即生效。")
        }
    }
    val next=if(ms in range) draft.copyOf().also { word(ms).copyInto(it,timing) } else null
    if(saving) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal=24.dp))
    SaveButton(!saving && next!=null && !next.contentEquals(source)) {if(next!=null) save(next)}
}
