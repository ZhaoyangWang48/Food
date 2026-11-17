package com.yanxu.android.ui.components

import android.graphics.Paint
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import kotlin.math.roundToInt
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import com.yanxu.android.theme.*

fun Modifier.softShadow(radius:Dp=28.dp,small:Boolean=false,depth:Float=1f):Modifier=drawWithCache {
    // Cache low-frequency shadows once; do not rasterise two Gaussian blurs on every animation frame.
    val pad=32.dp.roundToPx();val width=size.width.toInt()+pad*2;val height=size.height.toInt()+pad*2
    val bitmap=android.graphics.Bitmap.createBitmap((width/2).coerceAtLeast(1),(height/2).coerceAtLeast(1),android.graphics.Bitmap.Config.ARGB_8888)
    val canvas=android.graphics.Canvas(bitmap).apply{scale(.5f,.5f);translate(pad.toFloat(),pad.toFloat())}
    val dark=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=FoodColors.Surface.toArgb();setShadowLayer((if(small)7.dp else 14.dp).toPx(),(if(small)3.dp else 5.dp).toPx(),(if(small)4.dp else 7.dp).toPx(),FoodColors.Shadow.copy(alpha=.48f*depth).toArgb()) }
    val light=Paint(Paint.ANTI_ALIAS_FLAG).apply {color=FoodColors.Surface.toArgb();setShadowLayer(10.dp.toPx(),-4.dp.toPx(),-4.dp.toPx(),Color.White.toArgb())}
    canvas.drawRoundRect(0f,0f,size.width,size.height,radius.toPx(),radius.toPx(),light)
    canvas.drawRoundRect(0f,0f,size.width,size.height,radius.toPx(),radius.toPx(),dark)
    val shadow=bitmap.asImageBitmap()
    onDrawBehind {drawImage(shadow,dstOffset=IntOffset(-pad,-pad),dstSize=IntSize(width,height),filterQuality=FilterQuality.Low)}
}
@Composable fun SoftSurface(modifier:Modifier=Modifier,radius:Dp=28.dp,inset:Boolean=false,padding:Dp=20.dp,spacing:Dp=12.dp,content:@Composable ColumnScope.()->Unit) {
    if (LocalFarmhouse.current) {
        val shape = RoundedCornerShape(minOf(radius, 12.dp))
        Column(
            modifier.clip(shape).background(if (inset) FarmColors.Shade else FarmColors.Surface)
                .border(1.dp, FarmColors.Border, shape).padding(padding),
            verticalArrangement = Arrangement.spacedBy(spacing),
            content = content,
        )
        return
    }
    val shape=RoundedCornerShape(radius)
    Column(modifier.then(if(inset)Modifier else Modifier.softShadow(radius)).clip(shape)
        .background(Brush.linearGradient(listOf(if(inset)FoodColors.Deep else Color(0xFFF9FAFB),FoodColors.Surface,FoodColors.Deep)))
        .border(1.3.dp,Brush.linearGradient(listOf(Color.White,Color.White.copy(alpha=.15f))),shape)
        .then(if(inset)Modifier.drawWithContent {drawContent();drawRoundRect(Brush.verticalGradient(listOf(FoodColors.Shadow.copy(alpha=.18f),Color.Transparent)),cornerRadius=CornerRadius(radius.toPx()),style=Stroke(5.dp.toPx()))}else Modifier)
        .padding(padding),verticalArrangement=Arrangement.spacedBy(spacing),content=content)
}
@Composable fun ActionButton(text:String,onClick:()->Unit,modifier:Modifier=Modifier,primary:Boolean=true,enabled:Boolean=true,busy:Boolean=false,icon:Glyph?=null,large:Boolean=false) {
    if (LocalFarmhouse.current) {
        FarmButton(text, onClick, modifier, primary, enabled, busy, icon, large)
        return
    }
    val source=remember {MutableInteractionSource()};val pressed by source.collectIsPressedAsState();val reduced=LocalReduceMotion.current
    var touchX by remember {mutableFloatStateOf(0f)}
    LaunchedEffect(source){source.interactions.collect{if(it is PressInteraction.Press)touchX=it.pressPosition.x}}
    val scale by animateFloatAsState(if(pressed&&!reduced).985f else 1f,tween(if(reduced)0 else if(pressed)90 else 180),label="press")
    val sheen by animateFloatAsState(if(pressed&&!reduced)1f else 0f,tween(if(reduced)0 else 180),label="glass")
    val shape=RoundedCornerShape(20.dp);val ink=if(primary&&enabled)Color.White else FoodColors.Ink
    Box(modifier.fillMaxWidth().defaultMinSize(minHeight=if(large)64.dp else 56.dp).graphicsLayer {scaleX=scale;scaleY=scale}
        .softShadow(20.dp,!primary,if(pressed).55f else 1f).clip(shape).background(if(!enabled)FoodColors.Deep else if(primary){if(pressed)FoodColors.Pressed else FoodColors.Primary}else FoodColors.Surface)
        .drawBehind {glassEdge(20.dp.toPx(),sheen,touchX,primary&&enabled)}
        .clickable(enabled=enabled&&!busy,interactionSource=source,indication=null,role=Role.Button,onClick=onClick)
        .semantics {if(busy)stateDescription="正在提交"}.padding(horizontal=16.dp,vertical=14.dp),contentAlignment=Alignment.Center) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            if(busy)CircularProgressIndicator(Modifier.size(22.dp),color=ink,strokeWidth=2.dp)else if(icon!=null&&icon!=Glyph.Arrow)AppIcon(icon,Modifier.size(24.dp),ink)
            Text(if(busy)"正在提交" else text,Modifier.weight(1f,false),color=ink,style=actionButtonTextStyle(primary,large),textAlign=androidx.compose.ui.text.style.TextAlign.Center)
            if(!busy&&icon==Glyph.Arrow)AppIcon(icon,Modifier.size(24.dp),ink)
        }
    }
}

/** Achromatic, edge-only reflections leave the text band at the original fill colour. */
fun DrawScope.glassEdge(radius:Float,motion:Float=0f,touchX:Float=0f,accent:Boolean=false){
    // Feather the neutral bevel inward; the centre stays at the exact base colour.
    for(i in 0..15){
        val edge=(.7f+i*.48f).dp.toPx()
        val fade=kotlin.math.exp(-i*.24f)
        drawRoundRect(Brush.verticalGradient(0f to Color.White.copy(alpha=.74f*fade),.3f to Color.White.copy(alpha=.11f*fade),.65f to Color.Black.copy(alpha=(if(accent).10f else .025f)*fade),1f to Color.White.copy(alpha=.65f*fade)),Offset(edge,edge),Size((size.width-2*edge).coerceAtLeast(0f),(size.height-2*edge).coerceAtLeast(0f)),CornerRadius((radius-edge).coerceAtLeast(0f)),style=Stroke(1.dp.toPx()))
    }
    val glowX=16.dp.toPx()+(touchX.coerceIn(0f,size.width)-16.dp.toPx())*motion*.22f
    drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha=.38f),Color.Transparent),Offset(glowX,3.dp.toPx()),24.dp.toPx()))
    drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha=.24f),Color.Transparent),Offset(size.width-12.dp.toPx(),size.height-3.dp.toPx()),24.dp.toPx()))
}

private val LocalSlidingActiveIndex=staticCompositionLocalOf{0}
@Composable fun SlidingSelection(selected:Int,count:Int,accent:Boolean=false,onSelect:((Int)->Unit)?=null,content:@Composable ()->Unit){
    val reduced=LocalReduceMotion.current
    var drag by remember{mutableStateOf<Float?>(null)}
    var trackWidth by remember{mutableFloatStateOf(0f)}
    val selectedNow by rememberUpdatedState(selected)
    val onSelectNow by rememberUpdatedState(onSelect)
    val target=drag?:selected.toFloat()
    val offset by animateFloatAsState(target,tween(if(reduced||drag!=null)0 else 260),label="selection")
    val visual=if(drag!=null)target.roundToInt().coerceIn(0,count-1)else selected
    Box(Modifier.fillMaxWidth().onSizeChanged{trackWidth=it.width.toFloat()}.then(if(onSelect==null)Modifier else Modifier.pointerInput(count){
        detectHorizontalDragGestures(onDragStart={drag=selectedNow.toFloat()},onDragCancel={drag=null},onDragEnd={
            val destination=(drag?:selectedNow.toFloat()).roundToInt().coerceIn(0,count-1)
            drag=null
            if(destination!=selectedNow)onSelectNow?.invoke(destination)
        }){change,amount->
            if(trackWidth>0){change.consume();drag=((drag?:selectedNow.toFloat())+amount/(trackWidth/count)).coerceIn(0f,(count-1).toFloat())}
        }
    })){
        Canvas(Modifier.matchParentSize().clearAndSetSemantics{}){
            val width=size.width/count
            translate(left=width*offset){
                val r=23.dp.toPx()
                drawRoundRect(if(accent)FoodColors.Primary else FoodColors.Surface,size=Size(width,size.height),cornerRadius=CornerRadius(r))
                inset(left=0f,top=0f,right=size.width-width,bottom=0f){glassEdge(r,if(drag!=null)1f else 0f,width/2,accent)}
            }
        }
        CompositionLocalProvider(LocalSlidingActiveIndex provides visual){content()}
    }
}
@Composable fun IconAction(icon:Glyph,label:String,onClick:()->Unit,modifier:Modifier=Modifier) {
            Box(modifier.size(48.dp).softShadow(20.dp,true).clip(RoundedCornerShape(20.dp)).background(FoodColors.Surface).clickable(onClick=onClick,role=Role.Button).semantics {contentDescription=label},contentAlignment=Alignment.Center){AppIcon(icon)}
}
@Composable fun EntryRow(title:String,icon:Glyph,subtitle:String?=null,onClick:()->Unit) {
    if (LocalFarmhouse.current) {
        FarmPanel(Modifier.fillMaxWidth(), padding = 6.dp) { FarmRow(title, icon, onClick, subtitle) }
        return
    }
    SoftSurface(Modifier.fillMaxWidth().clickable(onClick=onClick,role=Role.Button),padding=16.dp) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(18.dp)) {
            Box(Modifier.size(54.dp).softShadow(17.dp,true).clip(RoundedCornerShape(17.dp)).background(FoodColors.Surface),contentAlignment=Alignment.Center){AppIcon(icon,Modifier.size(30.dp))}
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){Text(title,style=MaterialTheme.typography.titleLarge);if(!subtitle.isNullOrBlank())Text(subtitle,style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)}
            AppIcon(Glyph.Next,Modifier.size(22.dp))
        }
    }
}
@Composable fun Segments(labels:List<String>,selected:Int,onSelect:(Int)->Unit,accent:Boolean=false) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(25.dp)).background(FoodColors.Deep).padding(4.dp)) {
        SlidingSelection(selected,labels.size,accent,onSelect){val visual=LocalSlidingActiveIndex.current;Row(Modifier.fillMaxWidth()){labels.forEachIndexed{i,label->Box(Modifier.weight(1f).heightIn(min=48.dp).clickable(role=Role.Tab){onSelect(i)}.semantics{this.selected=i==selected}.padding(horizontal=8.dp,vertical=12.dp),contentAlignment=Alignment.Center){Text(label,style=compactActionTextStyle(),color=if(accent&&i==visual)Color.White else if(i==selected)FoodColors.Ink else FoodColors.Secondary)}}}}
    }
}
@Composable fun PageColumn(modifier:Modifier=Modifier,state:ScrollState=rememberScrollState(),spacing:Dp=24.dp,content:@Composable ColumnScope.()->Unit){
    val reveal=remember(state){PageScrollReveal(state)}
    CompositionLocalProvider(LocalPageScrollReveal provides reveal){
        Column(modifier.fillMaxSize().onGloballyPositioned{reveal.viewport=it}.verticalScroll(state).padding(horizontal=20.dp).padding(top=12.dp,bottom=28.dp),verticalArrangement=Arrangement.spacedBy(spacing),content=content)
    }
}
@Composable fun Notice(message:String,retry:(()->Unit)?=null){SoftSurface(Modifier.fillMaxWidth(),radius=20.dp,padding=16.dp){Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){AppIcon(Glyph.Info);Text(message,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)};if(retry!=null)TextButton(onClick=retry){Text("重新连接")}}}
@Composable fun BusyState(){Box(Modifier.fillMaxWidth().padding(32.dp),contentAlignment=Alignment.Center){CircularProgressIndicator(color=FoodColors.Secondary)}}
@Composable fun ConfirmDialog(title:String,message:String,action:String,busy:Boolean=false,onDismiss:()->Unit,onConfirm:()->Unit,error:String?=null){AlertDialog(onDismissRequest={if(!busy)onDismiss()},title={Text(title)},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){Text(message);error?.let{Text(it)}}},containerColor=if(LocalFarmhouse.current) FarmColors.Surface else FoodColors.Surface,tonalElevation=0.dp,confirmButton={TextButton(enabled=!busy,onClick=onConfirm){Text(if(busy)"正在提交" else action)}},dismissButton={TextButton(enabled=!busy,onClick=onDismiss){Text(if(title.contains("未保存")||title.contains("放弃"))"继续编辑"else"取消")}})}
@Composable fun Decoration(modifier:Modifier=Modifier){Canvas(modifier.size(85.dp).clearAndSetSemantics{}){
    val grey=FoodColors.Decoration.copy(alpha=.25f);val w=size.width;val h=size.height
    drawPath(Path().apply{moveTo(w*.17f,h*.95f);cubicTo(w*.4f,h*.65f,w*.6f,h*.3f,w*.85f,h*.06f)},grey,style=Stroke(2.dp.toPx(),cap=StrokeCap.Round))
    for(i in 0..3){val x=w*(.28f+i*.15f);val y=h*(.78f-i*.19f)
        drawPath(Path().apply{moveTo(x,y);cubicTo(x-w*.27f,y-h*.02f,x-w*.2f,y-h*.28f,x-w*.1f,y-h*.3f);cubicTo(x+w*.04f,y-h*.2f,x+w*.01f,y-h*.09f,x,y)},grey)
        drawPath(Path().apply{moveTo(x,y);cubicTo(x+w*.08f,y-h*.22f,x+w*.29f,y-h*.18f,x+w*.33f,y-h*.16f);cubicTo(x+w*.24f,y+h*.01f,x+w*.09f,y+h*.02f,x,y)},grey)
    }
}}
