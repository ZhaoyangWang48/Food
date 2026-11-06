package com.yanxu.android.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import kotlin.math.*

/** Raster-contour circle: each row has a deliberate horizontal pixel run.
 * Sampling follows the requested grid, not a fixed 64-vertex coarse polygon. */
private fun pixelDisk(center:Offset,radius:Float,unit:Float):Path = Path().apply {
    val rows=ceil(radius/unit).toInt()
    fun extent(row:Int):Float{
        val y=(row+.5f)*unit
        return round(sqrt((radius*radius-y*y).coerceAtLeast(0f))/unit)*unit
    }
    moveTo(center.x,center.y-rows*unit)
    for(row in -rows until rows){
        val x=center.x+extent(row)
        lineTo(x,center.y+row*unit);lineTo(x,center.y+(row+1)*unit)
    }
    for(row in rows-1 downTo -rows){
        val x=center.x-extent(row)
        lineTo(x,center.y+(row+1)*unit);lineTo(x,center.y+row*unit)
    }
    close()
}

internal fun DrawScope.drawPixelDiningChair(center:Offset,width:Float){
    val u=width/72f
    fun rect(x:Float,y:Float,w:Float,h:Float,color:Long)=drawRect(Color(color),Offset(center.x+x*u,center.y+y*u),Size(w*u,h*u))
    // Same low-backed silhouette, now on a 72-cell grid: fitted crest rail,
    // inset panel, narrow posts, mortise shoulders and individually capped arms.
    rect(-30f,-15f,60f,43f,0xFF503A2A)
    rect(-27f,-19f,54f,48f,0xFF503A2A)
    rect(-23f,-21f,46f,50f,0xFF503A2A)
    rect(-28f,-14f,56f,39f,0xFF9E6535)
    rect(-25f,-17f,50f,8f,0xFFB67C40)
    rect(-22f,-19f,44f,3f,0xFFD89A51)
    rect(-24f,-14f,48f,2f,0xFFE1AC65)
    rect(-23f,-10f,46f,33f,0xFF724A2C)
    rect(-21f,-8f,42f,29f,0xFFC08A4B)
    rect(-19f,-6f,38f,25f,0xFFB77B40)
    rect(-18f,-5f,35f,1f,0xFFD49853)
    rect(-17f,0f,11f,1f,0xFFA56B36)
    rect(7f,10f,10f,1f,0xFFD49853)
    for(x in listOf(-28f,23f)){
        rect(x,-11f,5f,39f,0xFF62422B)
        rect(x+1f,-10f,3f,37f,0xFFC18A48)
        rect(x+1f,-10f,1f,29f,0xFFE0A259)
        rect(x+1f,11f,3f,2f,0xFF8C572E)
    }
    for(x in listOf(-36f,26f)){
        rect(x,5f,10f,21f,0xFF503A2A)
        rect(x+1f,6f,8f,17f,0xFFAA713A)
        rect(x+1f,6f,8f,3f,0xFFE0A259)
        rect(x+2f,10f,2f,12f,0xFFC18A48)
        rect(x+2f,21f,6f,2f,0xFF78502E)
    }
}

internal fun DrawScope.drawPixelDiningNameplate(selected:Boolean,wooden:Boolean=false){
    val unit=.85f*density
    fun contour(inset:Float):Path{
        val l=inset;val t=inset;val r=size.width-inset;val b=size.height-inset
        val step=unit*2
        return Path().apply{
            moveTo(l+step,t);lineTo(r-step,t);lineTo(r-step,t+unit);lineTo(r-unit,t+unit)
            lineTo(r-unit,t+step);lineTo(r,t+step);lineTo(r,b-step);lineTo(r-unit,b-step)
            lineTo(r-unit,b-unit);lineTo(r-step,b-unit);lineTo(r-step,b);lineTo(l+step,b)
            lineTo(l+step,b-unit);lineTo(l+unit,b-unit);lineTo(l+unit,b-step);lineTo(l,b-step)
            lineTo(l,t+step);lineTo(l+unit,t+step);lineTo(l+unit,t+unit);lineTo(l+step,t+unit);close()
        }
    }
    drawPath(contour(0f),if(wooden)Color(if(selected)0xFF8C4933 else 0xFFAC8050)else Color(0xFF65472D))
    drawPath(contour(unit),if(wooden)Color(0xFFDCB47A)else if(selected)Color(0xFFE0AC56)else Color(0xFFD4AF74))
    drawPath(contour(unit*2),if(wooden)Color(if(selected)0xFFF0CB90 else 0xFFE8C38C)else if(selected)Color(0xFFFFE6A9)else Color(0xFFFFF3D4))
    if(wooden){
        // Quiet wood edges leave the central name area clear and preserve its measured size.
        drawRect(Color(0xFFF6DCA9),Offset(unit*4,unit*2),Size(size.width-unit*8,unit))
        drawRect(Color(0xFFD2A56D),Offset(unit*4,size.height-unit*3),Size(size.width-unit*8,unit))
        drawRect(Color(0xFFDFB67C),Offset(unit*5,unit*4),Size(unit*7,unit))
        drawRect(Color(0xFFDFB67C),Offset(size.width-unit*12,size.height-unit*5),Size(unit*6,unit))
    }
}

internal fun DrawScope.drawPixelDiningTable(center:Offset,radius:Float,people:Int){
    // 256 logical cells across the tabletop, close to the reused portrait density.
    // All furniture keeps its previous physical footprint; details gain structure.
    val u=radius/128f
    fun rect(x:Float,y:Float,w:Float,h:Float,color:Long)=drawRect(Color(color),Offset(center.x+x*u,center.y+y*u),Size(w*u,h*u))
    fun grain(x:Float,y:Float,length:Int,color:Long){
        // A coherent stepped wood fibre, with long quiet runs rather than noise.
        val run=length/4
        rect(x,y,run.toFloat(),1f,color)
        rect(x+run,y-1f,run.toFloat(),1f,color)
        rect(x+run*2,y-2f,run.toFloat(),1f,color)
        rect(x+run*3,y-1f,(length-run*3).toFloat(),1f,color)
    }
    drawPath(pixelDisk(center,radius,u),Color(0xFF483629))
    drawPath(pixelDisk(center,radius-2*u,u),Color(0xFF925829))
    drawPath(pixelDisk(center,radius-4*u,u),Color(0xFFE4A04F))
    drawPath(pixelDisk(center,radius-6*u,u),Color(0xFFB87A3C))
    drawPath(pixelDisk(center,radius-8*u,u),Color(0xFFF0B669))
    val face=pixelDisk(center,radius-10*u,u)
    drawPath(face,Color(0xFFCC8C47))
    clipPath(face){
        // Wide fitted planks, fine seams and only a handful of longer fibres per plank.
        for(row in -2..2){
            val y=row*48f-24f
            rect(-128f,y,256f,47f,if(row%2==0)0xFFD59650 else 0xFFCE8D46)
            rect(-128f,y,256f,1f,0xFF9D672F)
            rect(-128f,y+1f,256f,1f,0xFFE6A65D)
            val join=if(row%2==0)-58f else 49f
            rect(join,y+2f,1f,45f,0xFFB57A39)
            rect(join+1f,y+3f,1f,43f,0xFFDDA05A)
            grain(-106f,y+11f,52,0xFFC18540)
            grain(-44f,y+18f,68,0xFFE0A05A)
            grain(41f,y+32f,54,0xFFBE803D)
            grain(-91f,y+37f,31,0xFFE0A05A)
            grain(13f,y+8f,34,0xFFC18540)
        }
        // Two restrained elongated grain eyes; structural wood, not random stippling.
        for((x,y) in listOf(-69f to -47f,66f to 55f)){
            grain(x-12f,y-3f,28,0xFFBA7C39)
            grain(x-9f,y+4f,22,0xFFBA7C39)
            rect(x-5f,y,10f,1f,0xFFAE7134)
            rect(x-2f,y+1f,4f,1f,0xFFE0A05A)
        }
    }
    // Small place settings convey seats without implying a selected menu.
    val angles=if(people==2)listOf(PI,0.0)else List(people){-PI/2+2*PI*it/people}
    angles.forEach{a->
        val plate=Offset(center.x+cos(a).toFloat()*radius*.68f,center.y+sin(a).toFloat()*radius*.68f)
        // Fine ceramic rim, bevel and inset well; footprint remains 17.5% of radius.
        drawPath(pixelDisk(plate,22.4f*u,u),Color(0xFF604A33))
        drawPath(pixelDisk(plate,21.2f*u,u),Color(0xFFE3CDA3))
        drawPath(pixelDisk(plate,19.8f*u,u),Color(0xFFFFF7DF))
        drawPath(pixelDisk(plate,16.5f*u,u),Color(0xFFE9D5AF))
        drawPath(pixelDisk(plate,15.3f*u,u),Color(0xFFF8EACA))
        drawPath(pixelDisk(plate,13.5f*u,u),Color(0xFFFFF3D6))
        // Paired slim chopsticks with grip bands and tapered tips, on the same grid.
        for(dx in listOf(26f,32f)){
            for(row in -19..18){
                val lean=if(row< -6)0f else if(row<8)1f else 2f
                val stickX=plate.x+(dx+lean)*u
                drawRect(Color(0xFF684326),Offset(stickX,plate.y+row*u),Size(if(row>12)u else 2*u,u))
                if(row<10)drawRect(Color(0xFFBC8245),Offset(stickX+u,plate.y+row*u),Size(u,u))
                if(row in listOf(-14,-11))drawRect(Color(0xFFE2AD66),Offset(stickX,plate.y+row*u),Size(2*u,u))
            }
        }
    }
    // The centre plaque keeps its previous dimensions, with fitted corners and a fine rim.
    rect(-40f,-19f,80f,38f,0xFF79502D)
    rect(-42f,-16f,84f,32f,0xFF79502D)
    rect(-39f,-18f,78f,36f,0xFFCF9852)
    rect(-41f,-15f,82f,30f,0xFFCF9852)
    rect(-38f,-16f,76f,32f,0xFFE9BA76)
    rect(-39f,-14f,78f,28f,0xFFE9BA76)
    rect(-36f,-15f,72f,1f,0xFFF3D093)
}
