package luma.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal data class PreviewFrame(val color:Int,val index:Int,val playing:Boolean,val vibration:Int)
internal fun previewFrame(score:Score,channel:Int,index:Int,cursor:Int,playing:Boolean,pending:Int,level:Int?):PreviewFrame {
    val pos=score.index(cursor)
    val cue=score.cues.getOrNull(pos) ?: return PreviewFrame(0,-1,playing,0)
    val rgb=if(!playing && pos==index && pending!=cue.colors[channel])pending else score.rawColor(cursor,channel)
    val brightness=if(pos==index && level!=null && !playing)level else cue.brightness
    return PreviewFrame(mixRgb(0,rgb,brightness/100.0),pos,playing,
        if(playing && cursor<score.duration && score.format!=ScoreFormat.D8)cue.vibration else 0)
}

@Composable
internal fun LivePreview(player:Player,d:ScoreDraft,pending:Int,level:Int?){
    val device by player.state.collectAsState()
    val address=device.address
    val target=device.target
    val available=device.ready && !device.rf && !device.low && !device.finding
    val ble=player.ble
    val color by rememberUpdatedState(pending)
    val brightness by rememberUpdatedState(level)
    var enabled by remember(d,address,target,available){mutableStateOf(false)}
    LifecycleEventEffect(Lifecycle.Event.ON_STOP){enabled=false;d.preview=false}
    val hint=when{
        !device.ready->"请先在控制页连接设备"
        device.rf->"荧光棒由场控接管"
        device.low->"低电量保护中"
        device.finding->"请先停止查找"
        device.tx->target.label+" · 播放时可短振"
        !device.power->"开启预览将点亮荧光棒"
        else->"同步灯色和亮度，直连不振动"
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f)){
            Text("设备预览")
            Text(if(device.simulated)"模拟设备 · $hint" else hint,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(enabled,{enabled=it},enabled=available)
    }
    if(enabled && available)LaunchedEffect(d,address,target){
        var pulse:Pulse?=null
        try{
            if(!device.tx && !device.power){
                ble.power(true)
                if(withTimeoutOrNull(5000){player.state.first{it.power || !it.ready}}?.power!=true){
                    enabled=false
                    return@LaunchedEffect
                }
            }
            var last=-1
            var lastColor=-1
            snapshotFlow{previewFrame(d.data,d.channel,d.index,d.cursor,d.preview,color,brightness)}.collect { frame ->
                val s=player.state.value
                if(!enabled || !s.ready || s.address!=address || s.target!=target || s.low || s.finding || s.rf || (!s.tx && !s.power)){
                    enabled=false
                    return@collect
                }
                val at=if(frame.playing)frame.index else -1
                val entering=last!=at
                if(entering){
                    pulse?.cancel()
                    pulse=if(s.tx && frame.vibration>0)Pulse(frame.vibration) else null
                    last=at
                }
                if(frame.color!=lastColor || entering && pulse!=null){
                    if(s.tx)ble.txUpdate(frame.color,0,s.brightness,true,pulse=pulse)
                    else if(d.data.labels.isNotEmpty())ble.scoreFrame(frame.color,0)
                    else ble.color(frame.color)
                    lastColor=frame.color
                }
            }
        }finally{
            pulse?.cancel()
            ble.cancelPreview(address)
        }
    }
}
