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
@Composable fun PixelAsset(assetKey:String?,label:String,modifier:Modifier=Modifier,fallback:@Composable ()->Unit={Artwork(Art.Prep,Modifier.fillMaxSize())}) {
    val context=LocalContext.current.applicationContext
    val path=PixelAssetRegistry.path(assetKey)
    val loaded by produceState<Pair<String,Bitmap>?>(initialValue=path?.let{p->PixelBitmapCache.get(p)?.let{p to it}},key1=path){
        value=path?.let{p->PixelBitmapCache.load(context,p)?.let{p to it}}
    }
    // produceState may retain its previous value until the new producer runs in a reused list slot.
    val bitmap=loaded?.takeIf{it.first==path}?.second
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
    suspend fun load(context:Context,path:String):Bitmap?=withContext(Dispatchers.IO){mutex.withLock{
        cache.get(path)?.let{return@withLock it}
        try {
            val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            context.assets.open(path).use{BitmapFactory.decodeStream(it,null,bounds)}
            if(bounds.outWidth !in 1..2048||bounds.outHeight !in 1..2048)return@withLock null
            val options=BitmapFactory.Options().apply{inScaled=false;inPreferredConfig=Bitmap.Config.ARGB_8888}
            context.assets.open(path).use{BitmapFactory.decodeStream(it,null,options)}?.also{cache.put(path,it)}
        }catch(_:IOException){null}catch(_:IllegalArgumentException){null}
    }}
}
