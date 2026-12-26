package luma.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*

internal fun hexLabel(rgb:Int)=(rgb and 0xffffff).toString(16).uppercase().padStart(6,'0')
internal fun hexValue(input:String):Int? {
    val code=input.trim().removePrefix("#")
    return if(code.length==6 && code.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' })
        code.toInt(16) else null
}

/** Editors commit complete RGB values only. The remote waits for explicit confirmation. */
@Composable
internal fun HexColorRow(rgb:Int,confirm:Boolean=false,enabled:Boolean=true,apply:(Int)->Unit) {
    val focus=LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf(TextFieldValue(hexLabel(rgb))) }
    LaunchedEffect(rgb) {
        if(!focused || !confirm) {
            val text=hexLabel(rgb)
            if(value.text!=text) value=TextFieldValue(text,TextRange(text.length))
        }
    }
    val parsed=hexValue(value.text)
    val scheme=MaterialTheme.colorScheme
    fun commit() {
        if(parsed==null || !enabled)return
        focus.clearFocus()
        if(confirm)apply(parsed)
    }
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
        Text("色号",style=MaterialTheme.typography.bodyMedium,color=scheme.onSurfaceVariant)
        Spacer(Modifier.width(14.dp))
        BasicTextField(value,{ next ->
            val raw=next.text.trim()
            val text=raw.removePrefix("#").uppercase()
            if(text.length<=6 && text.all{it in '0'..'9'||it in 'A'..'F'}){
                value=if(raw==next.text && !raw.startsWith("#")) next.copy(text=text)
                    else TextFieldValue(text,TextRange(text.length))
                if(!confirm && text.length==6 && text!=hexLabel(rgb))
                    hexValue(text)?.let(apply)
            }
        },Modifier.weight(1f).height(46.dp).onFocusChanged {
            if(it.isFocused && !focused) value=value.copy(selection=TextRange(0,value.text.length))
            if(!it.isFocused && focused && !confirm) value=TextFieldValue(hexLabel(rgb))
            focused=it.isFocused
        }.border(1.dp,if(focused) scheme.primary else scheme.outlineVariant,RoundedCornerShape(14.dp)),
            singleLine=true,enabled=enabled,
            textStyle=LocalTextStyle.current.copy(fontFamily=FontFamily.Monospace,fontSize=16.sp,color=scheme.onSurface),
            cursorBrush=SolidColor(scheme.primary),
            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Ascii,imeAction=ImeAction.Done,autoCorrectEnabled=false),
            keyboardActions=KeyboardActions(onDone={commit()}),
            decorationBox={inner->
                Row(Modifier.fillMaxSize().padding(start=12.dp,end=4.dp),verticalAlignment=Alignment.CenterVertically){
                    Box(Modifier.size(22.dp).background(Color((parsed?:rgb) or 0xff000000.toInt()),CircleShape)
                        .border(1.dp,scheme.outline.copy(alpha=.2f),CircleShape))
                    Text("  #",color=scheme.onSurfaceVariant)
                    Box(Modifier.weight(1f)) {
                        if(value.text.isEmpty())Text("RRGGBB",fontSize=14.sp,color=scheme.outline)
                        inner()
                    }
                    if(focused) IconButton(onClick={value=TextFieldValue("")},modifier=Modifier.size(36.dp)){
                        Icon(Icons.Rounded.Clear,"清空色号",Modifier.size(17.dp))
                    }
                }
            })
        if(confirm){
            Spacer(Modifier.width(10.dp))
            Button(onClick={commit()},enabled=enabled && parsed!=null,contentPadding=PaddingValues(horizontal=15.dp)){Text("应用")}
        }
    }
    if(focused && parsed==null) Text("输入六位色号，例如 66CCFF",style=MaterialTheme.typography.bodySmall,color=scheme.onSurfaceVariant)
}
