package com.yanxu.android.ui.components
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import com.yanxu.android.theme.FarmColors
enum class Glyph{Home,Book,Person,People,Chef,Settings,Back,Next,Arrow,Clock,Basket,List,Refresh,Leaf,Plus,Check,Camera,Photo,Share,Info,Kitchen,Edit,Close,Search,Box,Protein,Tomato,Eye,EyeOff}
@Composable fun AppIcon(icon:Glyph,modifier:Modifier=Modifier.size(24.dp),color:Color=FarmColors.Quiet){Canvas(modifier){val factor=size.width/24f;scale(factor,factor,pivot=Offset.Zero){
    val s=Stroke(1.8f,cap=StrokeCap.Round,join=StrokeJoin.Round)
    fun line(a:Float,b:Float,c:Float,d:Float)=drawLine(color,Offset(a,b),Offset(c,d),1.8f,StrokeCap.Round)
    fun path(vararg p:Float){drawPath(Path().apply{moveTo(p[0],p[1]);for(i in 2 until p.size step 2)lineTo(p[i],p[i+1])},color,style=s)}
    fun circle(x:Float,y:Float,r:Float)=drawCircle(color,r,Offset(x,y),style=s)
    when(icon){
        Glyph.Home->{drawPath(Path().apply{moveTo(3f,10f);lineTo(12f,2.5f);lineTo(21f,10f);lineTo(21f,21f);lineTo(15f,21f);lineTo(15f,14f);lineTo(9f,14f);lineTo(9f,21f);lineTo(3f,21f);close()},color)}
        Glyph.Book->{drawPath(Path().apply{moveTo(12f,5f);cubicTo(9f,2f,5f,2f,2f,4f);lineTo(2f,21f);cubicTo(5f,19f,9f,19f,12f,22f);cubicTo(15f,19f,19f,19f,22f,21f);lineTo(22f,4f);cubicTo(19f,2f,15f,2f,12f,5f);close()},color,style=s);line(12f,5f,12f,22f)}
        Glyph.Person,Glyph.People->{circle(12f,6f,4f);drawArc(color,180f,180f,false,Offset(4f,13f),Size(16f,17f),style=s);if(icon==Glyph.People){circle(3f,10f,2.5f);circle(21f,10f,2.5f);line(1f,16f,1f,21f);line(23f,16f,23f,21f)}}
        Glyph.Chef->{drawPath(Path().apply{moveTo(7f,13f);cubicTo(-2f,13f,0f,3f,7f,5f);cubicTo(9f,-1f,17f,0f,18f,5f);cubicTo(25f,4f,25f,13f,19f,14f);lineTo(18f,22f);lineTo(6f,22f);close()},color,style=s);line(10f,17f,10f,22f);line(14f,17f,14f,22f)}
        Glyph.Settings->{circle(12f,12f,4f);drawPath(Path().apply{for(i in 0..31){val a=i*Math.PI/16;val r=if(i%4<2)11f else 8.5f;val x=12+r*kotlin.math.cos(a).toFloat();val y=12+r*kotlin.math.sin(a).toFloat();if(i==0)moveTo(x,y)else lineTo(x,y)};close()},color,style=s)}
        Glyph.Back->path(15f,4f,7f,12f,15f,20f)
        Glyph.Next->path(9f,4f,17f,12f,9f,20f)
        Glyph.Arrow->{line(2f,12f,21f,12f);path(14f,5f,21f,12f,14f,19f)}
        Glyph.Clock->{circle(12f,12f,10f);path(12f,5f,12f,12f,16f,15f)}
        Glyph.Basket->{path(2f,6f,6f,6f,8f,17f,19f,17f,22f,8f,7f,8f);circle(10f,21f,1f);circle(18f,21f,1f)}
        Glyph.List->{for(i in 0..2){circle(3f,5f+i*7,.7f);line(8f,5f+i*7,22f,5f+i*7)}}
        Glyph.Refresh->{drawArc(color,40f,260f,false,Offset(3f,3f),Size(18f,18f),style=s);path(21f,3f,21f,10f,15f,9f)}
        Glyph.Leaf->{drawPath(Path().apply{moveTo(3f,21f);cubicTo(0f,6f,10f,0f,22f,2f);cubicTo(22f,18f,13f,24f,3f,21f);close()},color,style=s);line(3f,21f,17f,7f)}
        Glyph.Protein->{drawPath(Path().apply{moveTo(3f,20f);cubicTo(0f,16f,5f,7f,12f,4f);cubicTo(24f,-1f,25f,12f,17f,16f);cubicTo(12f,18f,7f,24f,3f,20f);close()},color,style=s);drawPath(Path().apply{moveTo(4f,20f);cubicTo(6f,12f,13f,9f,19f,5f)},color,style=s)}
        Glyph.Tomato->{drawPath(Path().apply{moveTo(12f,7f);cubicTo(1f,2f,-1f,16f,6f,21f);cubicTo(11f,24f,21f,21f,22f,14f);cubicTo(23f,6f,18f,4f,12f,7f);close()},color,style=s);path(8f,3f,12f,8f,17f,3f);path(12f,1f,12f,8f,7f,9f);line(12f,8f,18f,9f)}
        Glyph.Plus->{line(12f,3f,12f,21f);line(3f,12f,21f,12f)}
        Glyph.Check->path(3f,12f,9f,18f,21f,5f)
        Glyph.Camera->{path(2f,7f,7f,7f,9f,3f,15f,3f,17f,7f,22f,7f,22f,21f,2f,21f,2f,7f);circle(12f,13f,4f)}
        Glyph.Photo->{
            drawRoundRect(color,Offset(2.5f,3.5f),Size(19f,17f),androidx.compose.ui.geometry.CornerRadius(3f),style=s)
            circle(8f,9f,1.5f)
            path(4f,18f,9f,13f,12f,16f,16f,11f,21f,16f)
        }
        Glyph.Share->{
            circle(5f,12f,2.5f);circle(18f,5f,2.5f);circle(18f,19f,2.5f)
            line(7.4f,10.8f,15.7f,6.2f);line(7.4f,13.2f,15.7f,17.8f)
        }
        Glyph.Info->{circle(12f,12f,10f);line(12f,10f,12f,17f);circle(12f,6f,.5f)}
        Glyph.Kitchen->{path(2f,7f,22f,7f,22f,22f,2f,22f,2f,7f);circle(7f,4f,2f);circle(17f,4f,2f);path(5f,12f,19f,12f,19f,19f,5f,19f,5f,12f)}
        Glyph.Edit->path(3f,21f,4f,15f,17f,2f,22f,7f,9f,20f,3f,21f)
        Glyph.Close->{line(5f,5f,19f,19f);line(19f,5f,5f,19f)}
        Glyph.Search->{circle(10f,10f,7f);line(15f,15f,22f,22f)}
        Glyph.Box->{path(2f,7f,12f,2f,22f,7f,22f,19f,12f,23f,2f,19f,2f,7f,12f,12f,22f,7f);line(12f,12f,12f,23f)}
        Glyph.Eye,Glyph.EyeOff->{
            drawPath(Path().apply {
                moveTo(2f, 12f); cubicTo(7f, 4f, 17f, 4f, 22f, 12f)
                cubicTo(17f, 20f, 7f, 20f, 2f, 12f)
            }, color, style = s)
            circle(12f, 12f, 2.7f)
            if (icon == Glyph.EyeOff) line(3f, 3f, 21f, 21f)
        }
    }
}}}
