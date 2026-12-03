package com.yanxu.android

import com.yanxu.android.theme.useWarmSystemBars
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.PixelAssetRegistry
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.components.*

/** Offline, debug-only. No repositories, profile inference, network calls, or meal writes. */
class PixelAssetsPreviewActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        useWarmSystemBars()
        val requested=intent.getStringExtra("assetKey")
        val category=intent.getStringExtra("category")
        val sizePx=intent.getIntExtra("sizePx",96).coerceIn(24,512)
        val background=intent.getStringExtra("background")?:"white"
        val tile=intent.getStringExtra("component")=="tile"
        setContent{FarmhouseTheme{
            val rows=if(requested!=null)mapOf(requested to (PixelAssetRegistry.labels[requested]?:"缺失素材兜底"))
                else PixelAssetRegistry.labels.filterKeys{category==null||it.startsWith("$category.")}
            val side=with(LocalDensity.current){sizePx.toDp()}
            Surface(Modifier.fillMaxSize()){
                Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
                    Text("像素素材组件预览",style=MaterialTheme.typography.titleLarge)
                    Text("${rows.size} 项 · $sizePx px · $background · v${PixelAssetRegistry.assetVersion}")
                    rows.forEach{(assetKey,label)->key(assetKey){
                        Text("$assetKey · $label")
                        Box(Modifier.fillMaxWidth().heightIn(min=side+16.dp).background(if(background=="dark")Color(0xFF222831)else Color.White),contentAlignment=Alignment.Center){
                            if(background=="checker")Canvas(Modifier.matchParentSize()){
                                val cell=12.dp.toPx()
                                for(y in 0..(size.height/cell).toInt())for(x in 0..(size.width/cell).toInt())
                                    drawRect(if((x+y)%2==0)Color(0xFFE0E0E0)else Color.White,Offset(x*cell,y*cell),Size(cell,cell))
                            }
                            if(tile)RecipeTile(label,listOf(RecipeTileAction("详情"){}),Modifier.width(176.dp),assetKey=assetKey)
                            else PixelAsset(assetKey,label,Modifier.size(side))
                        }
                    }}
                }
            }
        }}
    }
}
