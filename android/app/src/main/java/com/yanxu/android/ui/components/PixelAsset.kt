package com.yanxu.android.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.yanxu.android.data.PixelAssetRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** Full image, nearest-neighbour sampling, transparent margin. Unknown keys never become paths. */
@Composable fun PixelAsset(assetKey:String?,label:String,modifier:Modifier=Modifier,trimTransparent:Boolean=false,fallback:@Composable ()->Unit={Artwork(Art.Prep,Modifier.fillMaxSize())}) {
    BundledArtwork(PixelAssetRegistry.path(assetKey), label, modifier, trimTransparent, fallback)
}

@Composable internal fun BundledArtwork(
    path: String?,
    label: String,
    modifier: Modifier,
    trimTransparent: Boolean = false,
    fallback: @Composable () -> Unit,
) {
    val context=LocalContext.current.applicationContext
    val cacheKey=path?.let { if(trimTransparent) "$it#subject" else it }
    val loaded by produceState<Pair<String,Bitmap>?>(initialValue=cacheKey?.let{p->PixelBitmapCache.get(p)?.let{p to it}},key1=cacheKey){
        value=path?.let{p->PixelBitmapCache.load(context,p,trimTransparent)?.let{cacheKey!! to it}}
    }
    // produceState may retain its previous value until the new producer runs in a reused list slot.
    val bitmap=loaded?.takeIf{it.first==cacheKey}?.second
    BoxWithConstraints(modifier,contentAlignment=Alignment.Center){
        val inset=minOf(maxWidth,maxHeight)*0.06f
        if(bitmap==null)fallback() else Image(bitmap.asImageBitmap(),contentDescription=label,
            modifier=Modifier.fillMaxSize().padding(inset),contentScale=ContentScale.Fit,filterQuality=FilterQuality.None)
    }
}

@Composable fun KitchenAsset(resource:String,modifier:Modifier=Modifier)=PixelAsset(
    PixelAssetRegistry.kitchen(resource),resource,modifier){Artwork(Art.PrepareTools,Modifier.fillMaxSize())}

private object PixelBitmapCache {
    private val cache=object:LruCache<String,Bitmap>(8*1024*1024){override fun sizeOf(key:String,value:Bitmap)=value.allocationByteCount}
    private val mutex=Mutex()
    fun get(path:String):Bitmap?=cache.get(path)
    suspend fun load(context:Context,path:String,trimTransparent:Boolean):Bitmap?=withContext(Dispatchers.IO){mutex.withLock{
        val key=if(trimTransparent) "$path#subject" else path
        cache.get(key)?.let{return@withLock it}
        try {
            val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            context.assets.open(path).use{BitmapFactory.decodeStream(it,null,bounds)}
            if(bounds.outWidth !in 1..2048||bounds.outHeight !in 1..2048)return@withLock null
            val options = BitmapFactory.Options().apply {
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.assets.open(path).use{BitmapFactory.decodeStream(it,null,options)}
                ?.let { if(trimTransparent) visibleSubject(it) else it }?.also{cache.put(key,it)}
        }catch(_:IOException){null}catch(_:IllegalArgumentException){null}
    }}

    /** Ignore faint export noise around a dish, retaining a two-pixel antialias margin. */
    private fun visibleSubject(bitmap:Bitmap):Bitmap {
        val pixels=IntArray(bitmap.width*bitmap.height)
        bitmap.getPixels(pixels,0,bitmap.width,0,0,bitmap.width,bitmap.height)
        var left=bitmap.width; var top=bitmap.height; var right=-1; var bottom=-1
        for(y in 0 until bitmap.height) for(x in 0 until bitmap.width) {
            if((pixels[y*bitmap.width+x] ushr 24)>=32) {
                left=minOf(left,x); right=maxOf(right,x); top=minOf(top,y); bottom=maxOf(bottom,y)
            }
        }
        if(right<left)return bitmap
        left=(left-2).coerceAtLeast(0); top=(top-2).coerceAtLeast(0)
        right=(right+2).coerceAtMost(bitmap.width-1); bottom=(bottom+2).coerceAtMost(bitmap.height-1)
        return Bitmap.createBitmap(bitmap,left,top,right-left+1,bottom-top+1)
    }
}
