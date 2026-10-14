package com.yanxu.android.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.yanxu.android.theme.LocalReduceMotion
import com.yanxu.android.ui.components.dining3d.DiningThreeDimensional

/** Share the same seat identities and motion between GPU rendering and compatibility view. */
@Composable internal fun DiningScene(motion:DiningMotionState,theme:DiningTheme,style:String){
    var ready by remember{mutableStateOf(false)}
    var failed by remember{mutableStateOf(false)}
    val reduced=LocalReduceMotion.current
    val opacity by animateFloatAsState(if(ready&&!failed)1f else 0f,tween(if(reduced)0 else 180),label="dining-3d-ready")
    Box(Modifier.fillMaxWidth().height(motion.height.value.dp)){
        if(failed||opacity<1f)DiningMotionCanvas(motion,theme,style,Modifier.graphicsLayer{alpha=if(failed)1f else 1f-opacity})
        if(!failed)DiningThreeDimensional(motion,theme,style,Modifier.fillMaxSize().graphicsLayer{alpha=opacity},onFailure={failed=true},onStatus={status->
            // A status report never causes a frame-by-frame Compose update loop.
            if(status.ready&&!ready)ready=true
        })
    }
}
