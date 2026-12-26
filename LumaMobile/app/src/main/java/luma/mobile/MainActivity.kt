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

import android.app.Application
import android.os.Bundle
import android.content.Intent
import android.provider.Settings
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts

class Luma:Application(){
    val ble by lazy { Ble(this) }
    val player by lazy { Player(this,ble) }
}
class MainActivity:ComponentActivity(){
    private val app get() = application as Luma
    override fun onResume(){super.onResume();app.ble.resume()}
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark=isSystemInDarkTheme()
            val colors=if(dark) darkColorScheme(primary=Color(0xff66ccff),background=Color(0xff10151c),surface=Color(0xff181f28),primaryContainer=Color(0xff103852))
            else lightColorScheme(primary=Color(0xff0078aa),background=Color(0xfff6f9fd),surface=Color.White,onBackground=Color(0xff172131),primaryContainer=Color(0xffd9f3ff))
            MaterialTheme(colorScheme=colors){ Root(app.ble,app.player) }
        }
    }
}
@Composable private fun Root(ble:Ble,player:Player){
    var page by rememberSaveable { mutableIntStateOf(0) }
    var picker by rememberSaveable { mutableStateOf(false) }
    val state by ble.state.collectAsStateWithLifecycle()
    val snack=remember{SnackbarHostState()}
    LaunchedEffect(state.error,picker){
        if(!picker) state.error?.let { snack.showSnackbar(it);ble.clearError() }
    }
    BackHandler(page!=0){page=0}
    Scaffold(snackbarHost={SnackbarHost(snack)},bottomBar={
        Column(Modifier.navigationBarsPadding()){
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.35f))
            BoxWithConstraints(Modifier.fillMaxWidth().height(68.dp)){
                val unit=maxWidth/3
                val x by animateDpAsState(unit*page+(unit-60.dp)/2,spring(stiffness=480f))
                Box(Modifier.offset(x,6.dp).size(60.dp,32.dp).background(MaterialTheme.colorScheme.primaryContainer,CircleShape))
                Row {
                    listOf(Icons.Rounded.Tune,Icons.Rounded.MusicNote,Icons.Rounded.Settings).forEachIndexed { i,icon->
                        val color by animateColorAsState(if(page==i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        Column(Modifier.weight(1f).fillMaxHeight().clickable { page=i }.padding(top=10.dp),horizontalAlignment=Alignment.CenterHorizontally){
                            Icon(icon,null,tint=color)
                            Text(listOf("控制","灯谱","设置")[i],Modifier.padding(top=5.dp),fontSize=12.sp,color=color)
                        }
                    }
                }
            }
        }
    }){ padding->
        AnimatedContent(page,Modifier.padding(padding).fillMaxSize(),transitionSpec={
            val sign=if(targetState>initialState) 1 else -1
            (fadeIn(tween(220))+slideInHorizontally(tween(250)){sign*it/14}) togetherWith
                (fadeOut(tween(155))+slideOutHorizontally(tween(210)){-sign*it/14})
        }){ p->
            when(p){
                0->if(state.tx) TxHome(ble,state,player){picker=true} else Home(ble,player){picker=true}
                1->PlayerPage(player){picker=true}
                else->if(state.tx) TxSettings(ble,state,player){picker=true} else SettingsPage(ble){picker=true}
            }
        }
    }
    if(picker) DeviceSheet(ble,state){ picker=false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun DeviceSheet(ble:Ble,s:StickState,close:()->Unit){
    val ctx=LocalContext.current
    var denied by remember { mutableStateOf(false) }
    val grant=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        denied=it.values.any{v->!v}
        if(!denied)ble.scan()
    }
    val allowed=ble.permissions.all{ctx.checkSelfPermission(it)==0}
    LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME){
        if(ble.permissions.all{ctx.checkSelfPermission(it)==0} && (!s.simulated || denied)){
            denied=false
            ble.scan()
        }
    }
    DisposableEffect(Unit){onDispose { ble.stopScan() }}
    ModalBottomSheet(onDismissRequest=close){
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=24.dp).padding(bottom=24.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                Text("连接设备",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                if(s.scanning){
                    val wave=rememberInfiniteTransition()
                    val radius by wave.animateFloat(0f,1f,infiniteRepeatable(tween(1400)))
                    val color=MaterialTheme.colorScheme.primary
                    Box(contentAlignment=Alignment.Center){
                        Canvas(Modifier.size(48.dp)){drawCircle(color.copy(alpha=.28f*(1-radius)),size.width*radius/2)}
                        Icon(Icons.Rounded.BluetoothSearching,null,tint=color)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            WifiJoin(ble,close)
            s.error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
            if(denied)Text("需要蓝牙权限才能查找附近的设备")
            if(!s.scanning){
                Button(onClick={
                    when {
                        denied -> ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+ctx.packageName)))
                        !allowed -> grant.launch(ble.permissions)
                        s.error?.contains("开启蓝牙")==true -> ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                        s.error?.contains("定位")==true -> ctx.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                        else -> ble.scan()
                    }
                }){Text(if(denied)"打开权限设置" else if(!allowed)"允许并搜索" else if(s.error?.contains("开启")==true)"打开系统设置" else "重新搜索")}
            } else Text("正在搜索附近的设备…")
            if(s.devices.isEmpty() && !s.simulated && allowed && s.error==null){
                Text("短按棒身按键，30 秒内更容易找到荧光棒",Modifier.padding(top=8.dp),
                    color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
            }
            s.devices.forEach { d-> key(d.address){
                val visible=remember{MutableTransitionState(false).apply{targetState=true}}
                AnimatedVisibility(visible){
                    ListItem(headlineContent={Text(if(d.tx)"发射板 · "+d.name else d.name)}, trailingContent={Text("${d.rssi} dBm")},modifier=Modifier.clickable{ble.connect(d.address);close()})
                }
            }}
            Spacer(Modifier.height(16.dp))
            HorizontalDivider()
            if(s.address.isNotBlank())TextButton(onClick={ble.disconnect();close()}){Text("断开并忘记设备")}
            if(s.simulated && !s.tx)TextButton(onClick={ble.simulateRadio(!s.rf);close()}){Text("模拟场控切换")}
            TextButton(onClick={ble.simulateTx();close()}){Text("体验模拟发射板")}
            TextButton(onClick={ble.simulate();close()}){Icon(Icons.Rounded.Visibility,null);Text("  体验模拟设备")}
        }
    }
}
