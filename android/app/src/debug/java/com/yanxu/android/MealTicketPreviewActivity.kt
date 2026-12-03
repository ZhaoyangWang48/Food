package com.yanxu.android

import android.graphics.*
import com.yanxu.android.theme.useWarmSystemBars
import android.os.Bundle
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.yanxu.android.theme.FarmhouseTheme
import java.io.File

/** Stage 1 only: explicitly synthetic layout fixture. No API, repository or persistence. */
class MealTicketPreviewActivity : ComponentActivity() {
    private val brown = Color.rgb(76, 52, 38)
    private val cream = Color.rgb(255, 246, 222)
    private val red = Color.rgb(161, 64, 44)
    private val dishKeys = listOf("tomato_egg", "steamed_bass", "wintermelon_rib_soup", "cucumber_wood_ear", "mapo_tofu", "roasted_pumpkin")
    private val dishNames = listOf("番茄炒蛋", "清蒸鲈鱼", "冬瓜排骨汤", "黄瓜拌木耳", "麻婆豆腐", "烤南瓜")
    private val names = listOf("阿宁", "小禾", "林女士", "外婆")
    private val avatarKeys = listOf("adult.masculine", "child.neutral", "adult.feminine", "elder.feminine")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        useWarmSystemBars()
        // Saved as review artifacts in app-private storage, never a user-facing save claim.
        val folder = File(filesDir, "ticket-stage1").apply { mkdirs() }
        for (long in listOf(false, true)) File(folder, if(long) "long.png" else "regular.png").outputStream().use {
            ticket(long, names.indices.toSet(), "第一次给家里做六道菜，最后大家一起收了桌子。", "下次想吃糖醋排骨", "一起吃饭").compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        val initial = intent.getStringExtra("mode") ?: "edit"
        setContent { FarmhouseTheme {
            var mode by remember { mutableStateOf(initial) }
            var long by remember { mutableStateOf(initial == "long") }
            var shown by remember { mutableStateOf(names.indices.toSet()) }
            var message by remember { mutableStateOf("第一次给家里做六道菜，最后大家一起收了桌子。") }
            var next by remember { mutableStateOf("下次想吃糖醋排骨") }
            var stamp by remember { mutableStateOf(if(initial == "stamp" || initial == "long" || initial == "finished") "一起吃饭" else "") }
            val bitmap = remember(long, shown, message, next, stamp) { ticket(long, shown, message, next, stamp) }
            Surface(Modifier.fillMaxSize(), color=androidx.compose.ui.graphics.Color(0xFFF0E9D9)) {
                Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text("像素饭票", style=MaterialTheme.typography.headlineLarge)
                    Text("阶段 1 · 合成样例，非真实已完成餐次", style=MaterialTheme.typography.labelSmall)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick={mode="edit"}) {Text("编辑")}
                        TextButton(onClick={mode="finished";stamp="一起吃饭"}) {Text("成品")}
                        TextButton(onClick={long=!long;mode="finished";stamp="一起吃饭"}) {Text(if(long)"常规内容" else "长内容")}
                    }
                    if(mode=="edit") {
                        Text("留下这一顿的记忆", style=MaterialTheme.typography.titleLarge)
                        Text("2026.11.05 · 家人小聚 · 4 人 · 6 道菜")
                        Text("点击称呼，预览显示或隐藏", style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) { names.forEachIndexed { i,n ->
                            FilterChip(selected=i in shown,onClick={shown=if(i in shown)shown-i else shown+i},label={Text(n)})
                        }}
                        OutlinedTextField(message, {if(it.codePointCount(0,it.length)<=100)message=it}, label={Text("给这一顿写句话")}, supportingText={Text("${message.codePointCount(0,message.length)} / 100")},modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(next,{if(it.codePointCount(0,it.length)<=30)next=it},label={Text("下次想吃什么（选填）")},modifier=Modifier.fillMaxWidth())
                        Button(onClick={mode="printing";stamp=""},modifier=Modifier.fillMaxWidth()){Text("看看出票画面",color=androidx.compose.ui.graphics.Color(0xFFFFF6DE))}
                        Text("饭票预览",style=MaterialTheme.typography.titleMedium)
                    }
                    if(mode=="printing") {
                        Column(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color(0xFF66513D)).padding(18.dp)) {
                            Text("YANXU  /  记忆打印机",color=androidx.compose.ui.graphics.Color(0xFFFFF6DE))
                            Spacer(Modifier.height(12.dp))
                            Box(Modifier.fillMaxWidth().height(8.dp).background(androidx.compose.ui.graphics.Color(0xFF30271F)))
                        }
                        Text("出票关键帧 · 动画在阶段 2 实现")
                        Image(bitmap.asImageBitmap(),"出票中的饭票",Modifier.fillMaxWidth().height(260.dp),contentScale=androidx.compose.ui.layout.ContentScale.Crop,alignment=androidx.compose.ui.Alignment.TopCenter)
                        Button(onClick={mode="stamp"}){Text("直接查看完整饭票",color=androidx.compose.ui.graphics.Color(0xFFFFF6DE))}
                    } else {
                        Image(bitmap.asImageBitmap(),"完整饭票预览",Modifier.fillMaxWidth().aspectRatio(bitmap.width.toFloat()/bitmap.height))
                    }
                    if(mode=="stamp" || mode=="finished" || mode=="long") {
                        Text("亲手留下一枚印记",style=MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) { listOf("一起吃饭","家常好味","下次再聚").forEach { s ->
                            FilterChip(selected=stamp==s,onClick={stamp=s},label={Text(s)})
                        }}
                        Button(onClick={},enabled=false,modifier=Modifier.fillMaxWidth()){Text("保存图片 / 系统分享 · 阶段 2 接入")}
                        TextButton(onClick={mode="printing";stamp=""}){Text("重看出票关键帧")}
                    }
                }
            }
        }}
    }

    private fun ticket(long: Boolean, shown:Set<Int>, message:String, next:String, stamp:String):Bitmap {
        // Measure and draw the exact same layout in logical pixels; output includes the whole ticket.
        fun draw(c:Canvas?):Int {
            var y=50f
            val paint=Paint(Paint.ANTI_ALIAS_FLAG)
            fun text(value:String,size:Float=24f,center:Boolean=false,color:Int=brown,width:Int=560,x:Float=40f) {
                val p=TextPaint(Paint.ANTI_ALIAS_FLAG).apply {this.color=color;textSize=size;typeface=Typeface.create("sans-serif",if(size>=32)Typeface.BOLD else Typeface.NORMAL)}
                val layout=StaticLayout.Builder.obtain(value,0,value.length,p,width).setAlignment(if(center)Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL).setLineSpacing(5f,1f).setIncludePad(false).build()
                if(c!=null){c.save();c.translate(x,y);layout.draw(c);c.restore()};y+=layout.height+14
            }
            fun rule(){paint.color=Color.rgb(185,156,117);paint.strokeWidth=2f; for(x in 40..590 step 14)c?.drawLine(x.toFloat(),y,x+7f,y,paint);y+=28}
            fun asset(key:String,x:Float,top:Float,size:Float) {
                if(c==null)return
                val b=assets.open("pixel_v1/$key.png").use(BitmapFactory::decodeStream)
                paint.isFilterBitmap=false;c.drawBitmap(b,null,RectF(x,top,x+size,top+size),paint);b.recycle()
            }
            text("宴 序",44f,true);y+=8
            text(if(long)"一家人的周末晚餐，和很久没见的朋友慢慢聊" else "今天，也好好吃饭了",32f,true)
            text("2026.11.05  ·  家人小聚",22f,true);rule()
            text("围 坐 的 人",20f)
            val count=if(long)12 else 4
            repeat((count+3)/4){row ->
                val top=y
                repeat(4){col->val i=row*4+col; if(i<count){asset("avatar.${avatarKeys[i%4]}",40f+col*140,top,112f)
                    y=top+116; if(i%4 in shown)text(if(long && i==4)"同名来宾·长称呼" else names[i%4],20f,true,width=132,x=34f+col*140)
                }}
                y=top+if(long)184 else 158
            };rule();text("这 一 餐 的 菜 单",20f)
            repeat(if(long)6 else 3){row->
                val top=y;var bottom=top
                repeat(2){col->val i=(row*2+col)%6
                    asset("dish.${dishKeys[i]}",65f+col*280,top,190f)
                    y=top+186;text(if(long && row==3)"家常风味·${dishNames[i]}（少盐版）" else dishNames[i],24f,true,width=260,x=40f+col*280);bottom=maxOf(bottom,y)
                };y=bottom+12
            };rule();text("想 留 下 的 一 句 话",20f)
            text(if(long)"今天一家人围坐在桌边，聊了近况，也交换了下一次的菜单。长长的菜名、中文标点、“引号”和常用表情😊，都应该完整留下。饭后一起收拾厨房，再慢慢喝一杯茶。愿每一次相聚，都有热饭和笑声。" else message,27f)
            y+=14;rule()
            val top=y
            if(c!=null){
                paint.color=if(stamp.isEmpty())Color.rgb(190,164,130)else red;paint.style=Paint.Style.STROKE;paint.strokeWidth=5f
                c.save();c.rotate(-4f,320f,top+55);c.drawRect(204f,top,436f,top+100,paint);paint.style=Paint.Style.FILL
                val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=paint.color;textSize=36f;textAlign=Paint.Align.CENTER;typeface=Typeface.DEFAULT_BOLD}
                c.drawText(stamp.ifEmpty{"在此盖章"},320f,top+62,p);c.restore()
            };y=top+128
            if(stamp.isNotEmpty()&&next.isNotBlank()){text("下次的约定",19f,true);text(next,25f,true)}
            y+=20
            return y.toInt()+16
        }
        val height=draw(null)
        val result=Bitmap.createBitmap(640,height,Bitmap.Config.ARGB_8888)
        val c=Canvas(result);val p=Paint().apply{color=cream};c.drawRect(0f,12f,640f,height-12f,p)
        for(x in 0 until 640 step 20){c.drawRect(x.toFloat(),0f,x+10f,12f,p);c.drawRect(x.toFloat(),height-12f,x+10f,height.toFloat(),p)}
        draw(c);return result
    }
}
