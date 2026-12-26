package luma.mobile

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.core.*

/** STEP board perimeter 37.19 x 19.15 mm, R0.99. Cable and aerial follow DSC_5274. */
@Composable internal fun Board(modifier:Modifier,rgb:Int,active:Boolean){
    val led by animateFloatAsState(if(active) 1f else 0f, tween(150), label="发射板指示灯")
    var lean by remember { mutableFloatStateOf(0f) }
    val angle by animateFloatAsState(lean,spring(.62f,420f))
    val tint by animateColorAsState(Color(rgb or 0xff000000.toInt()))
    Canvas(modifier.pointerInput(Unit){
        detectDragGestures(onDragEnd={lean=0f},onDragCancel={lean=0f}){c,d->c.consume();lean=(lean+d.x*.06f).coerceIn(-12f,12f)}
    }){
        val f=minOf(size.width/346f,size.height/230f)
        val pcb=Color(0xff151c2b)
        val steel=Color(0xffacb9c6)
        val light=Color(0xffe6eaf0)
        val dark=Color(0xff323a47)
        val gold=Color(0xffcf943e)
        val metal=Brush.horizontalGradient(listOf(steel,light,steel,dark),0f,19f)
        fun rect(x:Float,y:Float,w:Float,h:Float,c:Color,r:Float=1f)=drawRoundRect(c,Offset(x,y),Size(w,h),CornerRadius(r))
        fun cylinder(y:Float,w:Float,h:Float,vararg colors:Long)=drawRoundRect(Brush.horizontalGradient(colors.map{Color(it)},-w/2,w/2),Offset(-w/2,y),Size(w,h),CornerRadius(2f))
        translate(size.width/2-172*f,size.height/2-120*f){
            scale(f,f,Offset.Zero){
                rotate(-6f+angle,Offset(165f,110f)){
                    val cable=Path().apply{moveTo(36f,96f);cubicTo(90f,15f,219f,-7f,257f,61f)}
                    drawPath(cable,pcb,style=Stroke(4f))
                    drawPath(cable,steel.copy(alpha=.45f),style=Stroke(.9f))
                    translate(257f,60f){
                        rotate(-26f,Offset.Zero){
                            cylinder(-6f,8f,22f,0xff151c2b,0xff323a47,0xff000000)
                            cylinder(11f,17f,28f,0xffcf943e,0xffffe7a3,0xffcf943e,0xff72461a)
                            for(i in 0..3) rect(-9f,14f+i*2,18f,.8f,Color(0xff96611d))
                            cylinder(25f,23f,19f,0xff76461a,0xffcf943e,0xffffe2a1,0xffcf943e,0xff916127)
                            cylinder(43f,24f,89f,0xff000000,0xff323a47,0xff151c2b,0xff000000)
                            rect(-11f,48f,22f,1f,dark)
                        }
                    }
                    translate(20f,81f){
                        drawCircle(Brush.radialGradient(listOf(if(active)tint.copy(alpha=.32f) else Color.Black.copy(alpha=.14f),Color.Transparent),Offset(88f,61f),96f),96f,Offset(88f,61f))
                        rect(0f,4f,168f,87f,Color(0xff070d17),5f)
                        rect(0f,0f,168f,87f,pcb,5f)
                        for(i in 0..7) {
                            rect(41f+i*8,5f,5f,6f,steel)
                            rect(41f+i*8,60f,5f,6f,steel)
                            rect(35f,12f+i*6,6f,3f,steel)
                            rect(101f,12f+i*6,6f,3f,steel)
                        }
                        rect(40f,9f,62f,54f,dark,3f)
                        drawRoundRect(Brush.linearGradient(listOf(light,steel,Color(0xff808b96)),Offset(41f,8f),Offset(97f,62f)),Offset(40f,8f),Size(61f,53f),CornerRadius(3f))
                        for(i in 0..5) rect(51f,38f+i*2.6f,if(i%2==0)34f else 25f,.8f,dark.copy(alpha=.52f))
                        for(i in 0..2) drawCircle(dark,2.6f+i*2,Offset(56f,23f),style=Stroke(1f))
                        for(i in 0..3)for(j in 0..4){
                            val x=111f+i*10
                            val y=7f+j*10
                            rect(x,y,7f,5f,steel)
                            rect(x+1.5f,y,4f,5f,if((i+j)%3==0)gold else dark)
                        }
                        rect(6f,29f,23f,28f,dark)
                        for(i in 0..4) rect(8f,31f+i*5,18f,1.5f,steel)
                        drawCircle(gold,7f,Offset(16f,15f))
                        drawCircle(pcb,4f,Offset(16f,15f))
                        for(p in listOf(Offset(13f,74f),Offset(34f,74f),Offset(157f,24f))){
                            rect(p.x-8,p.y-8,16f,16f,steel,3f)
                            drawCircle(dark,6f,p)
                            drawCircle(pcb,4f,p)
                        }
                        translate(110f,54f){
                            scale(1.8f,1f,Offset.Zero){drawRect(metal,Offset.Zero,Size(19f,35f))}
                            rect(0f,32f,34f,4f,light)
                            rect(3f,34f,28f,3f,pcb)
                        }
                        val dot=Offset(156f,70f)
                        rect(150f,64f,12f,12f,steel)
                        drawCircle(dark,4.5f,dot)
                        if(led>0f){
                            drawCircle(Brush.radialGradient(listOf(Color.Cyan,Color(0xaa006aff),Color.Transparent),dot,29f),29f,dot,alpha=led)
                            drawCircle(Color.White,4.5f,dot,alpha=led)
                        }
                    }
                }
            }
        }
    }
}
