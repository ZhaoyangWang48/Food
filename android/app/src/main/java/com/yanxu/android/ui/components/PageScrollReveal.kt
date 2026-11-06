package com.yanxu.android.ui.components

import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import kotlin.math.roundToInt

/** Page-owned scrolling lets reduced-motion requests jump without launching an animation. */
internal class PageScrollReveal(val state:ScrollState){
    var viewport:LayoutCoordinates?=null

    suspend fun reveal(target:LayoutCoordinates,reducedMotion:Boolean){
        val container=viewport?.takeIf{it.isAttached}?:return
        if(!target.isAttached)return
        val viewportTop=container.localToRoot(Offset.Zero).y
        val top=target.localToRoot(Offset.Zero).y-viewportTop
        val bottom=top+target.size.height
        val viewportHeight=container.size.height.toFloat()
        val distance=when{
            target.size.height>viewportHeight||top<0f->top
            bottom>viewportHeight->bottom-viewportHeight
            else->0f
        }
        if(distance==0f)return
        val destination=(state.value+distance).roundToInt().coerceIn(0,state.maxValue)
        if(reducedMotion)state.scrollTo(destination)else state.animateScrollTo(destination,tween(220))
    }
}

internal val LocalPageScrollReveal=staticCompositionLocalOf<PageScrollReveal?>{null}
