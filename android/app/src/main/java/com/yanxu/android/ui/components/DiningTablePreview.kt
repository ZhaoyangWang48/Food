package com.yanxu.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.theme.LocalReduceMotion
import kotlin.math.*

enum class DiningTheme(val label:String){HOME("家常圆桌"),FESTIVE("春节团圆"),BUSINESS("商务宴请"),BIRTHDAY("生日相聚"),MOON("中秋团圆"),PICNIC("轻松聚会")}
fun diningTheme(occasion:String,style:String):DiningTheme {
    val context="$occasion $style"
    return when {
        listOf("春节","年夜","新年").any(context::contains)->DiningTheme.FESTIVE
        listOf("商务","宴请","正式").any(context::contains)->DiningTheme.BUSINESS
        context.contains("生日")->DiningTheme.BIRTHDAY
        context.contains("中秋")->DiningTheme.MOON
        listOf("自带菜","户外","野餐","轻松").any(context::contains)->DiningTheme.PICNIC
        else->DiningTheme.HOME
    }
}
/** Equal, bounded seating groups avoid overlapping rings for a large party. */
fun diningSeatGroups(peopleCount:Int):List<Int> {
    val count=peopleCount.coerceAtLeast(0)
    if(count==0)return listOf(0)
    val tables=(count+11)/12
    return List(tables){count/tables+if(it<count%tables)1 else 0}
}

@Composable fun DiningTablePreview(occasion:String,style:String,peopleCount:Int,onAdd:(()->Unit)?=null,onRemove:(()->Unit)?=null,modifier:Modifier=Modifier){
    val theme=diningTheme(occasion,style)
    val groups=remember(peopleCount){diningSeatGroups(peopleCount)}
    val reduced=LocalReduceMotion.current
    SoftSurface(modifier.fillMaxWidth().semantics{contentDescription="${theme.label}，${peopleCount.coerceAtLeast(0)} 个座位，$style"},padding=16.dp,spacing=8.dp){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){
                Text(theme.label,style=MaterialTheme.typography.titleMedium)
                Text("${peopleCount.coerceAtLeast(0)} 位用餐人员"+(if(groups.size>1)" · ${groups.size} 桌"else ""),style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            }
            if(onRemove!=null)IconButton(onClick=onRemove,enabled=peopleCount>0,modifier=Modifier.semantics{contentDescription="减少用餐人数"}){Canvas(Modifier.size(24.dp)){drawLine(FoodColors.Ink,Offset(3.dp.toPx(),size.height/2),Offset(size.width-3.dp.toPx(),size.height/2),2.dp.toPx(),StrokeCap.Round)}}
            if(onAdd!=null)IconButton(onClick=onAdd,modifier=Modifier.semantics{contentDescription="增加用餐人数"}){AppIcon(Glyph.Plus)}
        }
        BoxWithConstraints(Modifier.fillMaxWidth()){
            val motion=rememberDiningMotion(peopleCount.coerceAtLeast(0),maxWidth.value,reduced)
            DiningScene(motion,theme,style)
        }
        if(groups.size>1)Text("人数较多，按每桌最多12位展示",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
    }
}

private fun DrawScope.drawDiningTable(c:Offset,d:Float,theme:DiningTheme,style:String){
    val trim=when(theme){DiningTheme.FESTIVE->Color(0xFFAE4A43);DiningTheme.BUSINESS->Color(0xFF354B5D);DiningTheme.BIRTHDAY->Color(0xFF8B9EAD);DiningTheme.MOON->Color(0xFFAD9768);DiningTheme.PICNIC->Color(0xFF769085);else->Color(0xFF879893)}
    val cloth=when(theme){DiningTheme.BUSINESS->Color(0xFFDCE3E9);DiningTheme.FESTIVE->Color(0xFFF1E8E4);DiningTheme.BIRTHDAY->Color(0xFFEBEFF4);DiningTheme.PICNIC->Color(0xFFE6EDE7);else->Color(0xFFF0F2F3)}
    val radius=d*.315f
    // Soft contact shadow + bevel; all paths are fixed complexity per actual seat.
    drawOval(Color(0xFF71808A).copy(alpha=.12f),c+Offset(-radius*1.1f,radius*.65f),Size(radius*2.2f,radius*.8f))
    drawCircle(trim.copy(alpha=.42f),radius,c+Offset(0f,d*.018f))
    drawCircle(Brush.radialGradient(listOf(Color.White,cloth,cloth.copy(alpha=.95f)),c-Offset(radius*.36f,radius*.4f),radius*1.7f),radius,c)
    drawCircle(Color.White.copy(alpha=.9f),radius*.985f,c,style=Stroke(d*.007f))
    drawCircle(trim.copy(alpha=.28f),radius*.9f,c,style=Stroke(d*.004f))
    // Small theme objects stay within the illustration; no red-tinted page surfaces.
    when(theme){
        DiningTheme.FESTIVE->{for(x in listOf(-.045f,.045f)){val p=c+Offset(d*x,0f);drawLine(Color(0xFFC3A46B),p-Offset(0f,d*.061f),p+Offset(0f,d*.063f),d*.009f,StrokeCap.Round);drawOval(Brush.linearGradient(listOf(Color(0xFFE4A588),trim)),p-Offset(d*.033f,d*.035f),Size(d*.066f,d*.07f));drawLine(Color(0xFFC3A46B),p+Offset(-d*.018f,d*.019f),p+Offset(d*.018f,d*.019f),d*.004f)}}
        DiningTheme.BUSINESS->{drawCircle(Color.White,d*.085f,c);drawCircle(trim.copy(alpha=.25f),d*.085f,c,style=Stroke(d*.003f));repeat(6){i->val a=i*PI/3;drawOval(trim.copy(alpha=.8f),c+Offset(cos(a).toFloat()*d*.033f-d*.013f,sin(a).toFloat()*d*.033f-d*.021f),Size(d*.026f,d*.042f))};drawCircle(Color(0xFFC5AF7A),d*.02f,c)}
        DiningTheme.BIRTHDAY->{drawOval(Color.White,c-Offset(d*.085f,d*.017f),Size(d*.17f,d*.093f));drawRoundRect(Brush.verticalGradient(listOf(Color.White,Color(0xFFCCD6E2))),c-Offset(d*.065f,d*.03f),Size(d*.13f,d*.08f),CornerRadius(d*.012f));repeat(3){i->val p=c+Offset((i-1)*d*.03f,-d*.065f);drawLine(trim,p,p+Offset(0f,d*.035f),d*.008f);drawOval(Color(0xFFD6AC63),p-Offset(d*.005f,d*.016f),Size(d*.01f,d*.018f))}}
        DiningTheme.MOON->{drawCircle(Color(0xFFCBB485),d*.065f,c);drawCircle(cloth,d*.057f,c+Offset(d*.028f,-d*.017f));for(x in listOf(-.08f,.08f))drawCircle(Color(0xFFB5A58A),d*.018f,c+Offset(d*x,d*.042f))}
        DiningTheme.PICNIC->{repeat(7){i->val x=c.x+(i-3)*d*.022f;drawLine(trim.copy(alpha=.22f),Offset(x,c.y-d*.072f),Offset(x,c.y+d*.072f),d*.01f);val y=c.y+(i-3)*d*.022f;drawLine(trim.copy(alpha=.22f),Offset(c.x-d*.072f,y),Offset(c.x+d*.072f,y),d*.01f)}}
        DiningTheme.HOME->{drawOval(Color(0xFFB6C6BE),c-Offset(d*.025f,d*.047f),Size(d*.05f,d*.093f));repeat(4){i->val p=c+Offset((if(i%2==0)-1 else 1)*d*.024f,(i-1.5f)*d*.027f);drawOval(trim.copy(alpha=.72f),p-Offset(d*.024f,d*.011f),Size(d*.048f,d*.022f))}}
    }
    if(style.contains("丰盛"))drawCircle(trim.copy(alpha=.17f),d*.13f,c,style=Stroke(d*.003f))
}


@Composable internal fun DiningMotionCanvas(motion:DiningMotionState,theme:DiningTheme,style:String,modifier:Modifier=Modifier){
    Canvas(modifier.fillMaxWidth().height(motion.height.value.dp)){
        motion.tables.forEach{table->
            val alpha=table.presence.value
            if(alpha>0f){
                val c=Offset(table.x.value.dp.toPx(),table.y.value.dp.toPx())
                val d=table.diameter.value.dp.toPx()
                if(alpha<1f){drawContext.canvas.saveLayer(Rect(c-Offset(d,d),c+Offset(d,d)),Paint().apply{this.alpha=alpha})}
                drawDiningTable(c,d,theme,style)
                if(alpha<1f)drawContext.canvas.restore()
            }
        }
        motion.seats.forEach{seat->
            val presence=seat.presence.value
            if(presence>0f)drawDiningSeat(Offset(seat.x.value.dp.toPx(),seat.y.value.dp.toPx()),seat.diameter.value.dp.toPx(),seat.angle.value,seat.radius.value,presence,theme)
        }
    }
}
private fun DrawScope.drawDiningSeat(c:Offset,d:Float,a:Float,radial:Float,presence:Float,theme:DiningTheme){
    val trim=when(theme){DiningTheme.FESTIVE->Color(0xFFAE4A43);DiningTheme.BUSINESS->Color(0xFF354B5D);DiningTheme.BIRTHDAY->Color(0xFF8B9EAD);DiningTheme.MOON->Color(0xFFAD9768);DiningTheme.PICNIC->Color(0xFF769085);else->Color(0xFF879893)}
    val cloth=when(theme){DiningTheme.BUSINESS->Color(0xFFDCE3E9);DiningTheme.FESTIVE->Color(0xFFF1E8E4);DiningTheme.BIRTHDAY->Color(0xFFEBEFF4);DiningTheme.PICNIC->Color(0xFFE6EDE7);else->Color(0xFFF0F2F3)}
    val radians=Math.toRadians(a.toDouble())
    val direction=Offset(cos(radians).toFloat(),sin(radians).toFloat())
    val seat=c+direction*(d*.43f*radial)
    rotate(a+90f,seat){scale(.72f+.28f*presence,pivot=seat){
        val w=d*.105f;val h=d*.11f
        drawRoundRect(Color(0xFF74818B).copy(alpha=.2f*presence),seat+Offset(-w/2+1,h*.15f),Size(w,h),CornerRadius(w*.30f))
        drawRoundRect(Brush.linearGradient(listOf(trim.copy(alpha=.75f*presence),trim.copy(alpha=presence)),seat-Offset(w/2,h/2),seat+Offset(w/2,h/2)),seat-Offset(w/2,h/2),Size(w,h),CornerRadius(w*.30f))
        drawRoundRect(Brush.linearGradient(listOf(Color.White.copy(alpha=presence),cloth.copy(alpha=presence)),seat-Offset(w*.38f,h*.25f),seat+Offset(w*.38f,h*.35f)),seat-Offset(w*.38f,h*.25f),Size(w*.76f,h*.62f),CornerRadius(w*.22f))
        drawLine(Color.White.copy(alpha=.75f*presence),seat+Offset(-w*.3f,-h*.39f),seat+Offset(w*.3f,-h*.39f),d*.006f,StrokeCap.Round)
    }}
    val p=c+direction*(d*.315f*.70f)
    val pr=d*.030f*presence
    drawCircle(Color(0xFF87939B).copy(alpha=.18f*presence),pr,p+Offset(d*.003f,d*.006f))
    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha=presence),Color(0xFFDFE6EB).copy(alpha=presence)),p,pr.coerceAtLeast(.01f)),pr,p)
    drawCircle(Color.White.copy(alpha=presence),pr*.72f,p,style=Stroke(d*.0025f))
    val napkin=c+Offset(cos(radians+.14).toFloat(),sin(radians+.14).toFloat())*(d*.315f*.76f)
    rotate(a+90f,napkin){drawRoundRect(trim.copy(alpha=.56f*presence),napkin-Offset(d*.009f,d*.021f),Size(d*.018f,d*.042f)*presence,CornerRadius(d*.004f))}
}
