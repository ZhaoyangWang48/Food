package com.yanxu.android

import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.yanxu.android.theme.*
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.PageHeader

/** Debug-only interactive visual review; no repository, network or meal writes. */
class DiningMotionPreviewActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val bars=SystemBarStyle.light(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle=bars,navigationBarStyle=bars)
        setContent{Theme{
            var count by rememberSaveable{mutableIntStateOf(3)}
            var occasion by rememberSaveable{mutableStateOf("家常便饭")}
            var reduced by rememberSaveable{mutableStateOf(false)}
            val context=LocalContext.current
            val systemReduced=runCatching{Settings.Global.getFloat(context.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,1f)==0f}.getOrDefault(false)
            CompositionLocalProvider(LocalReduceMotion provides (reduced||systemReduced),LocalHaptics provides false){
                Surface(Modifier.fillMaxSize(),color=FoodColors.Canvas){Column(Modifier.safeDrawingPadding()){
                    PageHeader("三维圆桌预览",::finish)
                    PageColumn{
                        Text("点击加减人数，查看三维桌椅的移动与进退场。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                        DiningTablePreview(occasion,"清爽家常",count,onAdd=if(count<36)({count++})else null,onRemove={count=(count-1).coerceAtLeast(0)})
                        ChoiceField("场合",occasion,listOf("家常便饭","春节团圆","商务宴请","生日聚会","中秋团圆","户外野餐").map{it to it}){occasion=it}
                        CheckRow("减少动态效果",reduced,{reduced=it})
                        Text("这里仅预览桌椅变化，不修改聚餐人员。",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
                    }
                }}
            }
        }}
    }
}
