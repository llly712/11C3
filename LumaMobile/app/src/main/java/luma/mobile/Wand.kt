package luma.mobile

import android.animation.ValueAnimator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.isActive
import kotlin.math.*

/** Local visualisation only. The stick reports the preset but not its current phase. */
@Composable
fun Wand(rgb:Int, power:Boolean, brightness:Int, preset:Int, modifier:Modifier,
         scenes:Map<Int,ByteArray> = emptyMap()) {
    val preview=remember(scenes) { ScenePreview(scenes) }
    val tint by animateColorAsState(Color(rgb or 0xff000000.toInt()),tween(110),label="灯罩")
    val beam by animateFloatAsState(if(power) 1f else 0f,tween(320),label="扩散")
    val intensity by animateFloatAsState(brightness.coerceIn(0,100).toFloat(),tween(95),label="亮度")
    val owner=LocalLifecycleOwner.current
    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(owner,preset,power,brightness>0) {
        elapsed=if(preset==1) 1000L else 0L
        if(power && brightness>0 && preset in 1..4 && ValueAnimator.areAnimatorsEnabled()) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val start=withFrameMillis { it }
                while(isActive) withFrameMillis { elapsed=it-start }
            }
        }
    }
    var tilt by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val angle by animateFloatAsState(if(dragging) tilt else 0f,
        if(dragging) spring(.88f,2600f) else spring(.53f,180f),label="握柄")
    val material=remember { WandMaterial() }
    Canvas(modifier.semantics { contentDescription="荧光棒效果预览，横向拖动旋转" }
        .pointerInput(Unit) {
            detectHorizontalDragGestures(
                onDragStart={ tilt=angle; dragging=true },
                onDragCancel={ dragging=false },
                onDragEnd={ dragging=false }
            ) { change, dx ->
                change.consume()
                tilt=(tilt + dx*62f/size.width).coerceIn(-25f,25f)
            }
        }) {
        val selected=preset in 1..4
        val light=when {
            selected -> Color(preview.frame(preset,elapsed,intensity.roundToInt(),true) or 0xff000000.toInt())
            preset==0 -> Color.Black
            else -> tint
        }
        val peak=maxOf(light.red,light.green,light.blue)
        val level=sqrt(peak*(if(selected) 1f else intensity/100f))*beam
        // Normalize the emitter so reducing gain changes the radiant energy without shifting its hue.
        val hue=if(peak>0f) Color(light.red/peak,light.green/peak,light.blue/peak) else Color.White
        val spin=-51f+angle*.53f
        val radians=spin*PI/180
        val unit=min(size.width/242f,size.height/(230*abs(sin(radians))+31).toFloat())
        translate(center.x-size.width*.035f,center.y-size.height*.016f) {
            scale(unit,unit,Offset.Zero) {
                val sky=Color(0xFF66CCFF).copy(.38f+.24f*level)
                star(-31f,-51f,4.3f,sky)
                star(60f,3f,3.3f,sky)
                rotate(12f,Offset(43f,26f)){
                    drawOval(sky,Offset(40f,27f),Size(5.5f,4f))
                    drawLine(sky,Offset(45f,29f),Offset(45f,19f),1.4f,StrokeCap.Round)
                    drawLine(sky,Offset(45f,19f),Offset(49f,21f),2f,StrokeCap.Round)
                }
                rotate(-13f,Offset(-65f,-23f)) {
                    drawOval(sky,Offset(-70f,-22f),Size(6f,4.4f))
                    drawLine(sky,Offset(-65f,-20f),Offset(-65f,-31f),1.6f,StrokeCap.Round)
                    drawLine(sky,Offset(-65f,-30f),Offset(-60f,-28f),2.3f,StrokeCap.Round)
                }
                // Floor shadow stays downstage while the grip rolls under the user's finger.
                val tailX=(-106*cos(radians)).toFloat()
                val tailY=(-106*sin(radians)).toFloat()
                bloom(tailX+32,tailY+10,76f,8f,Color(0x42455B7D))
                bloom(tailX+5,tailY+11,21f,4.3f,Color(0x55405A76))
                rotate(spin,Offset.Zero) {
                    material.draw(this, hue, level, angle, beam)
                }
            }
        }
    }
}

private fun DrawScope.star(x:Float,y:Float,r:Float,color:Color) {
    val path=Path().apply {
        moveTo(x,y-r)
        cubicTo(x+r*.18f,y-r*.2f,x+r*.16f,y-r*.13f,x+r*.85f,y)
        cubicTo(x+r*.16f,y+r*.13f,x+r*.18f,y+r*.2f,x,y+r)
        cubicTo(x-r*.18f,y+r*.2f,x-r*.16f,y+r*.13f,x-r*.85f,y)
        cubicTo(x-r*.16f,y-r*.13f,x-r*.18f,y-r*.2f,x,y-r)
        close()
    }
    drawPath(path,color)
}

private fun DrawScope.bloom(x:Float,y:Float,rx:Float,ry:Float,color:Color) {
    val point=Offset(x,y)
    scale(rx/ry,1f,point) {
        drawCircle(Brush.radialGradient(0f to color,.48f to color.copy(color.alpha*.44f),
            1f to color.copy(0f),center=point,radius=ry),ry,point)
    }
}

/** Turned profiles in local coordinates, with a satin white grip and frosted diffuser. */
private class WandMaterial {
    private val white=Color.White
    private val pearl=Brush.verticalGradient(
        0f to Color(0xffcdd5de),.08f to Color(0xffe8edf3),.29f to white,
        .48f to Color(0xfff8f9fc),.74f to Color(0xffdce0e8),.95f to Color(0xffbbc2cc),
        1f to Color(0xffd8dfe6),startY=-11f,endY=11f)
    private fun section(a:Float,b:Float,r:Float)=Path().apply {
        moveTo(a,-r);lineTo(b,-r)
        cubicTo(b-4.5f,-r,b-4.5f,r,b,r)
        lineTo(a,r);cubicTo(a-4.5f,r,a-4.5f,-r,a,-r);close()
    }
    private val grip=section(-109f,-14f,11.2f)
    private val seam=section(-102f,-101.4f,11.2f)
    private val rim=section(-14.7f,-13.5f,11.2f)
    private val diffuser=Path().apply {
        moveTo(-19f,-11f);lineTo(106f,-10.7f)
        cubicTo(114f,-10.7f,114f,10.7f,106f,10.7f)
        lineTo(-19f,11f);close()
    }
    private val button=Brush.verticalGradient(listOf(white,Color(0xffe8ebf0),Color(0xffced3da)),-3.7f,3.7f)
    fun draw(scope:DrawScope,light:Color,level:Float,angle:Float,beam:Float)=with(scope){
        val g=level.coerceIn(0f,1f)
        val milk=lerp(light,white,.32f)
        val edge=lerp(light,Color(0xff527497),.12f)
        bloom(-62f,6f,61f,16f,Color(0x14334c70))
        if(g>0f){
            bloom(48f,0f,76f+39f*beam,22f+45f*beam,light.copy(.32f*g))
            bloom(48f,0f,73f,21f,light.copy(.46f*g))
        }
        val sleeve=Brush.verticalGradient(
            0f to lerp(Color(0xffb9c7d6),edge,g),
            .12f to lerp(Color(0xffe2edf6),light,g),
            .29f to lerp(white,milk,g),
            .57f to lerp(Color(0xffe2e9f0),lerp(light,white,.16f),g),
            .86f to lerp(Color(0xffbfcedc),light,g),
            1f to lerp(Color(0xffa0b2c5),edge,g),startY=-11f,endY=11f)
        drawPath(diffuser,sleeve)
        clipPath(diffuser) {
            bloom(-13f,-1f,44f,14f,white.copy(.52f*g))
            bloom(62f,-4f,73f,6f,white.copy(.24f*g))
            drawLine(white.copy(.22f),Offset(-15f,-8.2f),Offset(104f,-8f),.8f,StrokeCap.Round)
            drawOval(white.copy(.20f),Offset(104f,-10.6f),Size(8f,21.2f))
        }
        drawPath(diffuser,white.copy(.32f),style=Stroke(.55f))
        drawPath(grip,pearl)
        drawPath(seam,Color(0x20909bac))
        drawPath(rim,white.copy(.56f))
        if(g>0) bloom(-15f,0f,14f,12f,light.copy(.24f*g))
        drawOval(Color(0xffdce2e9),Offset(-113f,-11.1f),Size(8f,22.2f))
        drawOval(Brush.horizontalGradient(listOf(Color(0xffa4adb9),Color(0xffd9dfe6)),-113f,-106f),
            Offset(-112.6f,-10.1f),Size(6.8f,20.2f))
        val roll=(angle-1)*.041f
        translate(-41f,10f*sin(roll)){
            scale(1f,cos(roll).coerceAtLeast(.26f),Offset.Zero){
                drawRoundRect(white.copy(.74f),Offset(-.6f,-3.45f),Size(17f,8.2f),CornerRadius(4.1f))
                drawRoundRect(Color(0xff98a3b0),Offset(-.45f,-4f),Size(16.8f,8f),CornerRadius(4f))
                drawRoundRect(button,Offset(.15f,-3.4f),Size(15.55f,6.8f),CornerRadius(3.4f))
            }
        }
    }
}
