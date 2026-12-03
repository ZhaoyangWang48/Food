package com.yanxu.android.ui.records

import android.content.Context
import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import org.json.JSONObject
import com.yanxu.android.data.PixelAssetRegistry
import com.yanxu.android.data.list
import com.yanxu.android.ui.components.recipeCoverPath
import java.io.FileNotFoundException

/** Immutable ticket_v1 assets and template 1 are retained when new templates are added. */
object TicketRenderer {
    data class Rendered(val bitmap:Bitmap,val stampTop:Int)
    fun render(context:Context,document:JSONObject,includeStamp:Boolean=true):Rendered {
        require(document.optInt("templateVersion",1)==1){"请更新应用以打开此饭票模板"}
        val source=document.getJSONObject("source");val o=document.getJSONObject("options")
        require(source.optString("assetVersion")=="ticket_v1"){"缺少此饭票的素材版本，请更新应用"}
        fun chosen(key:String)=o.getJSONArray(key).let{a->(0 until a.length()).map{a.get(it).toString()}.toSet()}
        val selectedPeople = chosen("people")
        val namedPeople = chosen("namedPeople")
        val selectedDishes = chosen("dishes")
        val allDishes = source.list("dishes")
        val people = source.list("people").filter { it.getString("key") in selectedPeople }
        val dishes = allDishes.filter { it.getLong("id").toString() in selectedDishes }
        val brown=Color.rgb(76,52,38);val cream=Color.rgb(255,246,222);var stampTop=0
        fun draw(c:Canvas?):Int {
            var y=50f;val paint=Paint(Paint.ANTI_ALIAS_FLAG)
            fun text(value:String,size:Float=24f,center:Boolean=false,width:Int=560,x:Float=40f) {
                val p=TextPaint(Paint.ANTI_ALIAS_FLAG).apply{color=brown;textSize=size;typeface=Typeface.create("sans-serif",if(size>=32)Typeface.BOLD else Typeface.NORMAL)}
                val layout=StaticLayout.Builder.obtain(value,0,value.length,p,width).setAlignment(if(center)Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL).setLineSpacing(5f,1f).setIncludePad(false).build()
                if(c!=null){c.save();c.translate(x,y);layout.draw(c);c.restore()};y+=layout.height+14
            }
            fun rule(){paint.color=Color.rgb(185,156,117);paint.strokeWidth=2f;for(x in 40..590 step 14)c?.drawLine(x.toFloat(),y,x+7f,y,paint);y+=28}
            fun asset(key: String, x: Float, top: Float, size: Float, dishName: String? = null) {
                if(c==null)return
                val b = if (dishName == null) {
                    require(key.matches(Regex("avatar\\.[a-z_.]+"))) { "素材标识不正确" }
                    readAsset(context, "ticket_v1/$key.png") ?: error("无法读取历史素材")
                } else {
                    val historical = key.takeIf { it.matches(Regex("dish\\.[a-z0-9_]+")) && it != "dish.plate" }
                    val registered = PixelAssetRegistry.path(historical)
                    // The original eight ticket sprites stay pinned. Other families use their bundled dish artwork.
                    val original = historical?.takeUnless { registered?.startsWith("recipe_covers/") == true }
                        ?.let { readAsset(context, "ticket_v1/$it.png") }
                    original ?: (registered ?: recipeCoverPath(dishName))?.let { readAsset(context, it) }
                }
                if (b == null) {
                    drawCoveredPlate(c, paint, x, top, size)
                    return
                }
                try {
                    val ratio = size / maxOf(b.width, b.height)
                    val width = b.width * ratio
                    val height = b.height * ratio
                    val left = x + (size - width) / 2
                    val upper = top + (size - height) / 2
                    paint.isFilterBitmap = false
                    c.drawBitmap(b, null, RectF(left, upper, left + width, upper + height), paint)
                } finally {
                    b.recycle()
                }
            }
            text("宴 序",44f,true);y+=8;text(source.getString("title"),32f,true)
            text("${o.getString("date")} · ${source.getString("occasion")}",22f,true);rule()
            if(people.isNotEmpty()){
                text("围 坐 的 人",20f)
                people.chunked(4).forEach{row->val top=y;var bottom=top+128
                    row.forEachIndexed { col, person ->
                        val assetLeft = if (people.size == 1) 264f else 40f + col * 140
                        asset(person.getString("assetKey"), assetLeft, top, 112f)
                        y = top + 116
                        if (person.getString("key") in namedPeople) {
                            val labelLeft = if (people.size == 1) 254f else 34f + col * 140
                            text(person.getString("name"), 20f, true, 132, labelLeft)
                        }
                        bottom=maxOf(bottom,y)
                    };y=bottom+14
                };rule()
            }
            if(dishes.isNotEmpty()){
                text(if(dishes.size<allDishes.size)"选 录 菜 品" else "这 一 餐 的 菜 单",20f)
                dishes.chunked(2).forEach{row->val top=y;var bottom=top
                    row.forEachIndexed { col, dish ->
                        val assetLeft = if (dishes.size == 1) 225f else 65f + col * 280
                        val labelLeft = if (dishes.size == 1) 190f else 40f + col * 280
                        asset(dish.getString("assetKey"), assetLeft, top, 190f, dish.getString("name"))
                        y = top + 186
                        text(dish.getString("name"), 24f, true, 260, labelLeft)
                        bottom = maxOf(bottom, y)
                    }
                    y = bottom + 12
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

    private fun readAsset(context: Context, path: String): Bitmap? = try {
        context.assets.open(path).use { BitmapFactory.decodeStream(it) }
    } catch (_: FileNotFoundException) {
        null
    }

    private fun drawCoveredPlate(canvas: Canvas, paint: Paint, x: Float, top: Float, size: Float) {
        canvas.save()
        canvas.translate(x, top)
        canvas.scale(size / 32f, size / 32f)

        // Layer the plate, lid and handle in the ticket's warm ceramic and olive tones.
        paint.color = Color.rgb(205, 183, 144)
        canvas.drawOval(2f, 18f, 30f, 27f, paint)
        paint.color = Color.rgb(156, 114, 65)
        canvas.drawOval(2f, 17f, 30f, 25f, paint)
        paint.color = Color.rgb(246, 230, 191)
        canvas.drawOval(3f, 17f, 29f, 23.5f, paint)
        paint.color = Color.rgb(65, 77, 33)
        canvas.drawArc(4f, 9f, 28f, 30f, 180f, 180f, true, paint)
        paint.color = Color.rgb(118, 139, 66)
        canvas.drawArc(5f, 10f, 26f, 27f, 180f, 180f, true, paint)
        paint.color = Color.rgb(168, 178, 103)
        canvas.drawOval(8f, 12f, 14f, 14.5f, paint)
        paint.color = Color.rgb(184, 128, 62)
        canvas.drawRoundRect(13f, 6f, 19f, 10f, 1f, 1f, paint)
        paint.color = Color.rgb(247, 205, 124)
        canvas.drawRoundRect(14f, 6.5f, 18f, 8f, .5f, .5f, paint)

        canvas.restore()
    }
}
