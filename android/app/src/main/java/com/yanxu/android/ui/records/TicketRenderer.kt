package com.yanxu.android.ui.records

import android.content.Context
import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import org.json.JSONObject
import com.yanxu.android.data.list

/** Immutable ticket_v1 assets and template 1 are retained when new templates are added. */
object TicketRenderer {
    data class Rendered(val bitmap:Bitmap,val stampTop:Int)
    fun render(context:Context,document:JSONObject,includeStamp:Boolean=true):Rendered {
        require(document.optInt("templateVersion",1)==1){"请更新应用以打开此饭票模板"}
        val source=document.getJSONObject("source");val o=document.getJSONObject("options")
        require(source.optString("assetVersion")=="ticket_v1"){"缺少此饭票的素材版本，请更新应用"}
        fun chosen(key:String)=o.getJSONArray(key).let{a->(0 until a.length()).map{a.get(it).toString()}.toSet()}
        val people=source.list("people").filter{it.getString("key") in chosen("people")}
        val dishes=source.list("dishes").filter{it.getLong("id").toString() in chosen("dishes")}
        val brown=Color.rgb(76,52,38);val cream=Color.rgb(255,246,222);var stampTop=0
        fun draw(c:Canvas?):Int {
            var y=50f;val paint=Paint(Paint.ANTI_ALIAS_FLAG)
            fun text(value:String,size:Float=24f,center:Boolean=false,width:Int=560,x:Float=40f) {
                val p=TextPaint(Paint.ANTI_ALIAS_FLAG).apply{color=brown;textSize=size;typeface=Typeface.create("sans-serif",if(size>=32)Typeface.BOLD else Typeface.NORMAL)}
                val layout=StaticLayout.Builder.obtain(value,0,value.length,p,width).setAlignment(if(center)Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL).setLineSpacing(5f,1f).setIncludePad(false).build()
                if(c!=null){c.save();c.translate(x,y);layout.draw(c);c.restore()};y+=layout.height+14
            }
            fun rule(){paint.color=Color.rgb(185,156,117);paint.strokeWidth=2f;for(x in 40..590 step 14)c?.drawLine(x.toFloat(),y,x+7f,y,paint);y+=28}
            fun asset(key:String,x:Float,top:Float,size:Float) {
                if(c==null)return
                if(key=="dish.plate"){
                    paint.color=Color.rgb(190,174,143);c.drawOval(x+12,top+48,x+size-12,top+size-28,paint)
                    paint.color=Color.rgb(245,235,207);c.drawOval(x+20,top+54,x+size-20,top+size-38,paint)
                    paint.color=Color.rgb(190,174,143);c.drawRect(x+size/2-4,top+78,x+size/2+4,top+size-60,paint);return
                }
                require(key.matches(Regex("(avatar|dish)\\.[a-z_.]+"))){"素材标识不正确"}
                val b=context.assets.open("ticket_v1/$key.png").use{BitmapFactory.decodeStream(it)} ?: error("无法读取历史素材")
                paint.isFilterBitmap=false;c.drawBitmap(b,null,RectF(x,top,x+size,top+size),paint);b.recycle()
            }
            text("宴 序",44f,true);y+=8;text(source.getString("title"),32f,true)
            text("${o.getString("date")} · ${source.getString("occasion")}",22f,true);rule()
            if(people.isNotEmpty()){
                text("围 坐 的 人",20f)
                people.chunked(4).forEach{row->val top=y;var bottom=top+128
                    row.forEachIndexed{col,p->asset(p.getString("assetKey"),40f+col*140,top,112f);y=top+116
                        if(p.getString("key") in chosen("namedPeople"))text(p.getString("name"),20f,true,132,34f+col*140)
                        bottom=maxOf(bottom,y)
                    };y=bottom+14
                };rule()
            }
            if(dishes.isNotEmpty()){
                text(if(dishes.size<source.list("dishes").size)"选 录 菜 品" else "这 一 餐 的 菜 单",20f)
                dishes.chunked(2).forEach{row->val top=y;var bottom=top
                    row.forEachIndexed{col,d->asset(d.getString("assetKey"),65f+col*280,top,190f);y=top+186;text(d.getString("name"),24f,true,260,40f+col*280);bottom=maxOf(bottom,y)};y=bottom+12
                };rule()
            }
            if(o.optString("message").isNotBlank()){text("想 留 下 的 一 句 话",20f);text(o.getString("message"),27f);y+=14;rule()}
            stampTop=y.toInt()-12
            if(c!=null){val top=y
                paint.color=if(includeStamp)Color.rgb(161,64,44)else Color.rgb(190,164,130);paint.style=Paint.Style.STROKE;paint.strokeWidth=5f
                c.save();c.rotate(-4f,320f,top+55);c.drawRect(204f,top,436f,top+100,paint);paint.style=Paint.Style.FILL
                val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=paint.color;textSize=36f;textAlign=Paint.Align.CENTER;typeface=Typeface.DEFAULT_BOLD}
                c.drawText(if(includeStamp)o.optString("stamp")else "点此选章",320f,top+62,p);c.restore()
            };y+=128
            if(includeStamp&&o.optString("nextDish").isNotBlank()){text("下次的约定",19f,true);text(o.getString("nextDish"),25f,true)}
            return (y+36).toInt()
        }
        val height=draw(null)
        require(height<=12000){"内容过长，请减少所选人物或菜品后再出票"}
        val bitmap=Bitmap.createBitmap(640,height,Bitmap.Config.ARGB_8888);val canvas=Canvas(bitmap)
        val paper=Paint().apply{color=cream};canvas.drawRect(0f,12f,640f,height-12f,paper)
        for(x in 0 until 640 step 20){canvas.drawRect(x.toFloat(),0f,x+10f,12f,paper);canvas.drawRect(x.toFloat(),height-12f,x+10f,height.toFloat(),paper)}
        draw(canvas);return Rendered(bitmap,stampTop)
    }
}
