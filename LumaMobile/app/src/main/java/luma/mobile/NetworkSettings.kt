@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package luma.mobile

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp

@Composable private fun NetworkField(value:String,title:String,secret:Boolean=false,change:(String)->Unit){
    var visible by remember {mutableStateOf(false)}
    OutlinedTextField(value,change,Modifier.fillMaxWidth(),singleLine=true,label={Text(title)},
        keyboardOptions=KeyboardOptions(keyboardType=if(secret) KeyboardType.Password else KeyboardType.Text),
        visualTransformation=if(secret && !visible)PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon=if(!secret)null else {{IconButton({visible=!visible}){
            Icon(if(visible)Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,if(visible)"隐藏" else "显示")
        }}})
}

@Composable internal fun WifiJoin(ble:Ble,close:()->Unit,initial:String?=null){
    val ctx=LocalContext.current
    var open by remember {mutableStateOf(false)}
    OutlinedButton({open=true},Modifier.fillMaxWidth()){
        Icon(Icons.Rounded.Wifi,null)
        Text(if(initial==null)"  通过 Wi-Fi 连接发射板" else "  切换到 Wi-Fi")
    }
    if(open) ModalBottomSheet({open=false},sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)){
        var host by remember {mutableStateOf(initial?:ble.lastIp)}
        var code by remember {mutableStateOf(ble.lastCode)}
        Column(Modifier.verticalScroll(rememberScrollState()).imePadding().padding(24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Text("连接发射板",style=MaterialTheme.typography.headlineSmall)
            Text("首次使用请先通过蓝牙连接，在发射板设置中开启 Wi-Fi。手机需连上发射板热点或同一路由器。")
            TextButton({ctx.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))}){Text("打开手机 Wi-Fi 设置")}
            NetworkField(host,"发射板 IP 地址"){host=it.trim()}
            NetworkField(code,"连接码",true){code=it.trim()}
            Text("连接码由你在配网时设置，与 Wi-Fi 密码分开。",style=MaterialTheme.typography.bodySmall)
            Button({
                open=false
                close()
                ble.connectWifi(host,code)
            },Modifier.fillMaxWidth(),enabled=NetProtocol.validCode(code)&&runCatching{NetProtocol.address(host)}.isSuccess){Text("连接")}
        }
    }
}

@Composable internal fun NetworkSettings(ble:Ble,s:StickState,player:Player){
    var open by remember(s.address){mutableStateOf(false)}
    val ip=s.network.substringAfter(':',"")
    val mode=s.network.getOrNull(1)?.digitToIntOrNull()
    val label=when{
        s.wireless -> s.address
        mode==0 -> "已关闭"
        mode==3 -> "启动失败，请重新设置"
        mode==1 -> "发射板热点 · "+if(ip=="0.0.0.0")"正在启动" else ip
        mode==2 -> "路由器 · "+if(ip=="0.0.0.0")"正在连接，请检查网络" else ip
        else -> "未读取到配置，请确认固件支持 Wi-Fi"
    }
    HorizontalDivider()
    ListItem({Text("Wi-Fi")},leadingContent={Icon(Icons.Rounded.Wifi,null)},
        supportingContent={Text(if(s.savingNet)"正在保存…" else label)},
        trailingContent={if(!s.wireless && mode!=null)Icon(Icons.Rounded.ChevronRight,null)},
        modifier=Modifier.clickable(enabled=!s.wireless && mode!=null && !s.savingNet){open=true})
    if(s.wireless)Text("修改网络时请切回蓝牙连接。",style=MaterialTheme.typography.bodySmall)
    else if(!s.simulated && mode in 1..2 && ip!="0.0.0.0")WifiJoin(ble,{player.stop()},ip)
    if(!open)return
    ModalBottomSheet({open=false},sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)){
        var selected by remember{mutableIntStateOf(if(mode==2)2 else 1)}
        var name by remember(selected){mutableStateOf(if(selected==1)"11C3-"+s.address.takeLast(5).replace(":","") else "")}
        var password by remember(selected){mutableStateOf("")}
        var code by remember{mutableStateOf("")}
        var error by remember{mutableStateOf("")}
        Column(Modifier.verticalScroll(rememberScrollState()).imePadding().padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Text("发射板 Wi-Fi",style=MaterialTheme.typography.headlineSmall)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                listOf("关闭","开热点","连路由器").forEachIndexed{i,label->
                    FilterChip(selected==i,{selected=i;error=""},{Text(label)})
                }
            }
            if(selected!=0){
                Text(if(selected==1)"发射板创建热点，手机直接连接。" else "请使用 2.4 GHz 网络。手机和发射板需在同一个局域网。")
                NetworkField(name,if(selected==1)"热点名称" else "Wi-Fi 名称"){name=it}
                NetworkField(password,"Wi-Fi 密码",true){password=it}
                NetworkField(code,"自设连接码",true){code=it}
                Text("请记住 12–32 位字母或数字连接码。下次连接只需地址和连接码。首次配置时请允许系统蓝牙配对。",style=MaterialTheme.typography.bodySmall)
            }else Text("关闭后会清除发射板保存的网络和连接码，蓝牙仍可使用。")
            if(error.isNotEmpty())Text(error,color=MaterialTheme.colorScheme.error)
            Button({
                val steps=runCatching{NetProtocol.setup(selected,name,password,code)}.getOrElse{
                    error=it.message?:"请检查输入";return@Button
                }
                player.stop()
                ble.configureNetwork(steps,code)
                open=false
            },Modifier.fillMaxWidth()){Text(if(selected==0)"关闭并清除" else "保存并应用")}
        }
    }
}
