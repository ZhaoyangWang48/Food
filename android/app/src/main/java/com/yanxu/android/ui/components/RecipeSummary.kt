package com.yanxu.android.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yanxu.android.theme.FoodColors

/** Illustrations communicate a preparation family; they are not photos of the actual dish. */
fun recipeArt(name:String,category:String=""):Art=when {
    name.contains("米饭")||name.contains("粥")->Art.Rice
    name.contains("蒸")->Art.Steam
    name.contains("煎")->Art.Pan
    name.contains("炸")->Art.Fry
    name.contains("炒")->Art.Wok
    else->Art.Prep
}

@Composable fun RecipeSummary(name:String,role:String,ingredients:List<String>,totalSeconds:Int,activeSeconds:Int,difficulty:String,art:Art=recipeArt(name,role)){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Artwork(art,Modifier.size(72.dp))
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text(name,style=MaterialTheme.typography.titleLarge)
            Text(role.ifBlank{"家常菜"},style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
        }
    }
    if(ingredients.isNotEmpty())Text(ingredients.take(4).joinToString(" · "),style=MaterialTheme.typography.bodyLarge)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.Top){
        AppIcon(Glyph.Clock,Modifier.size(20.dp))
        Text(if(totalSeconds>0)"步骤约 ${(totalSeconds+59)/60} 分钟 · 动手 ${(activeSeconds+59)/60} 分钟"else"时长待补充",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
    }
    if(difficulty.isNotBlank())Text("难度 · $difficulty",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
}
