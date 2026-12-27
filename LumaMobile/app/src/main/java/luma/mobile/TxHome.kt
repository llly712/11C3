@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package luma.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt

private val effects=listOf("常亮","呼吸","双闪","彩虹","心跳","慢闪","快闪","渐亮渐灭","彩虹呼吸","随机星闪","SOS","白色爆闪")

@Composable private fun TargetPicker(ble:Ble,s:StickState,player:Player){
    var open by remember { mutableStateOf(false) }
    TextButton({open=true}){
        Text(s.target.label)
        Icon(Icons.Rounded.ExpandMore,null)
    }
    if(open) ModalBottomSheet({open=false}){
        var kind by remember { mutableIntStateOf(s.target.kind) }
        var number by remember(kind){mutableStateOf(if(kind==s.target.kind)s.target.id.toString(if(kind==2)16 else 10) else "")}
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
            Text("控制范围",style=MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                listOf("全部","分区","单棒").forEachIndexed { i,label-> FilterChip(kind==i,{kind=i},{Text(label)}) }
            }
            if(kind!=0) OutlinedTextField(number,{number=it.trim().take(6)},singleLine=true,
                label={Text(if(kind==1)"区号（0–65535）" else "蓝牙地址末四位")})
            val id=when(kind){0->0;1->number.toIntOrNull();else->number.takeIf{it.matches(Regex("[0-9a-fA-F]{4}"))}?.toIntOrNull(16)}
            Button({
                player.stop()
                ble.setTarget(TxTarget(kind,id!!))
                open=false
            },Modifier.fillMaxWidth(),enabled=id!=null && id in 0..65535){Text("确定")}
        }
    }
}

@Composable fun TxHome(ble:Ble,s:StickState,player:Player,pick:()->Unit){
    var more by remember { mutableStateOf(false) }
    var drag by remember { mutableStateOf(false) }
    var level by remember(s.brightness){mutableFloatStateOf(s.brightness.toFloat())}
    fun update(rgb:Int=s.rgb,fx:Int=s.effect,brightness:Int=s.brightness,on:Boolean=s.power){
        if(player.playing || player.rgb!=null) player.stop()
        ble.txUpdate(rgb,fx,brightness,on,manual=true)
    }
    BoxWithConstraints(Modifier.fillMaxSize()){
        val h=maxHeight
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=20.dp)){
            Row(Modifier.fillMaxWidth().heightIn(min=76.dp),verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f).clickable(onClick=pick)){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text(s.name,Modifier.weight(1f,false),fontSize=21.sp,fontWeight=FontWeight.Bold,maxLines=1)
                        Icon(Icons.Rounded.ExpandMore,"切换设备")
                    }
                    Text(if(s.simulated)"模拟设备" else if(s.wireless)"Wi-Fi · 已连接" else "蓝牙 · 已连接",fontSize=13.sp,color=MaterialTheme.colorScheme.primary)
                }
                TargetPicker(ble,s,player)
            }
            Box(Modifier.fillMaxWidth().height((h-438.dp).coerceIn(200.dp,360.dp))){
                Board(Modifier.fillMaxSize(),s.rgb,active=s.ready && s.power)
                Text(if(player.playing)"灯谱播放中" else if(s.power)"效果预览 · "+effects[s.effect] else "待机 · 选好颜色后开灯",
                    Modifier.align(Alignment.BottomStart).padding(bottom=15.dp),fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                FilledIconButton({update(on=!s.power)},Modifier.align(Alignment.BottomEnd).size(60.dp),
                    colors=IconButtonDefaults.filledIconButtonColors(containerColor=if(s.power)Color(0xff13b9fa) else MaterialTheme.colorScheme.surfaceVariant)){
                    Icon(Icons.Rounded.PowerSettingsNew,if(s.power)"关灯" else "开灯",Modifier.size(32.dp),tint=if(s.power)Color.White else MaterialTheme.colorScheme.onSurface)
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical=10.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                effects.forEachIndexed{i,label->FilterChip(s.effect==i,{update(fx=i)},{Text(label)})}
            }
            Palette(s.rgb,140.dp,drag,{drag=true;true},{update(rgb=it)},{drag=false})
            Row(Modifier.height(60.dp),verticalAlignment=Alignment.CenterVertically){
                Icon(Icons.Rounded.LightMode,"亮度")
                Slider(level,{level=it},Modifier.weight(1f).padding(horizontal=10.dp),valueRange=0f..100f,onValueChangeFinished={update(brightness=level.roundToInt())})
                Text("${level.roundToInt()}%")
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                listOf(0x66ccff,0xff83b5,0xab79ff,0xffd53c,0x52e889,0xff5555).forEach{ c->
                    Box(Modifier.weight(1f).height(50.dp).clickable{update(rgb=c)},contentAlignment=Alignment.Center){
                        Box(Modifier.size(34.dp).clip(CircleShape).background(Color(c or 0xff000000.toInt())),contentAlignment=Alignment.Center){
                            if(c==0x66ccff) Icon(Icons.Rounded.MusicNote,"天依应援色",Modifier.size(18.dp),tint=Color.White)
                        }
                    }
                }
                IconButton({more=true}){Icon(Icons.Rounded.MoreHoriz,"更多颜色")}
            }
        }
    }
    if(more) ModalBottomSheet({more=false}){
        Box(Modifier.imePadding().padding(24.dp)){HexColorRow(s.rgb,confirm=true){update(rgb=it);more=false}}
    }
}

@Composable fun TxSettings(ble:Ble,s:StickState,player:Player,pick:()->Unit){
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
        Text("发射板设置",style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
        ListItem({Text(s.name)},supportingContent={Text(s.status)},trailingContent={Text(if(s.wireless)"Wi-Fi" else "${s.rssi} dBm")},modifier=Modifier.clickable(onClick=pick))
        HorizontalDivider()
        Row(verticalAlignment=Alignment.CenterVertically){
            Text("控制范围",Modifier.weight(1f))
            TargetPicker(ble,s,player)
        }
        Text("切换范围会暂停发送，原范围的灯棒保持上次效果。",color=MaterialTheme.colorScheme.onSurfaceVariant)
        NetworkSettings(ble,s,player)
        ModelEntry()
        Text("灯谱由手机实时发送。发射板没有灯棒回执，实际灯色请以现场为准。",color=MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(pick,Modifier.fillMaxWidth()){Text("切换设备")}
    }
}
