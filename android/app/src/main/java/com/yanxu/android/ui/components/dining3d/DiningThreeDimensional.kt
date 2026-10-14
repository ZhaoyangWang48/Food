package com.yanxu.android.ui.components.dining3d

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.TextureView
import android.view.View
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.yanxu.android.ui.components.DiningMotionState
import com.yanxu.android.ui.components.DiningTheme

/** TextureView composes inside ordinary Compose clipping, scrolling and modal layers. */
class DiningTextureView internal constructor(
    context:Context,
    onFailure:(String)->Unit,
    onStatus:(Dining3DStatus)->Unit
):TextureView(context),TextureView.SurfaceTextureListener {
    private val renderer=DiningGLRenderer(onFailure,onStatus)
    val rendererStatus:Dining3DStatus get()=renderer.status
    init {
        tag="dining-realtime-3d"
        isOpaque=false
        isFocusable=false
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        surfaceTextureListener=this
    }
    internal fun scene(scene:Dining3DScene)=renderer.update(scene)
    internal fun close()=renderer.close()
    override fun onSurfaceTextureAvailable(surface:SurfaceTexture,width:Int,height:Int)=renderer.surfaceAvailable(surface,width,height)
    override fun onSurfaceTextureSizeChanged(surface:SurfaceTexture,width:Int,height:Int)=renderer.resize(width,height)
    override fun onSurfaceTextureDestroyed(surface:SurfaceTexture):Boolean {renderer.surfaceDestroyed(surface);return false}
    override fun onSurfaceTextureUpdated(surface:SurfaceTexture) = Unit
}

/**
 * Snapshot the Compose animation on the UI thread. The renderer never reads mutable Animatables,
 * Compose lists, theme objects, or view geometry from its EGL thread.
 */
@Composable
internal fun DiningThreeDimensional(
    motion:DiningMotionState,
    theme:DiningTheme,
    style:String,
    modifier:Modifier=Modifier,
    onFailure:(String)->Unit={},
    onStatus:(Dining3DStatus)->Unit={}
) {
    val context=LocalContext.current
    val failure=rememberUpdatedState(onFailure)
    val status=rememberUpdatedState(onStatus)
    val native=remember(context){DiningTextureView(context,{failure.value(it)},{status.value(it)})}
    BoxWithConstraints(modifier) {
        val scene=Dining3DScene(
            width=maxWidth.value,
            height=motion.height.value,
            theme=theme,
            style=style,
            tables=motion.tables.map{Table3D(it.id,it.x.value,it.y.value,it.diameter.value,it.presence.value)},
            seats=motion.seats.map{Seat3D(it.id,it.x.value,it.y.value,it.diameter.value,it.angle.value,it.radius.value,it.presence.value)}
        )
        AndroidView(
            factory={native},
            modifier=Modifier.fillMaxSize(),
            onReset=null,
            onRelease={it.close()},
            update={it.scene(scene)}
        )
    }
}

