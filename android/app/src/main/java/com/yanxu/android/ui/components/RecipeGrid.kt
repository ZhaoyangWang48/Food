package com.yanxu.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yanxu.android.theme.FoodColors

/** Keep selection surfaces small; detailed cooking information belongs in the in-place dialog. */
data class RecipeTileAction(val label:String,val enabled:Boolean=true,val onClick:()->Unit)

@Composable fun <T> RecipeTileGrid(items:List<T>,itemKey:(T)->Any,content:@Composable (T)->Unit){
    val fontScale=LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()){
        // Two dishes per row on ordinary phone sizes. Preserve readable controls at accessibility sizes.
        val columns=if(fontScale>1.7f&&maxWidth<360.dp)1 else 2
        Column(verticalArrangement=Arrangement.spacedBy(14.dp)){
            items.chunked(columns).forEach{row->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    row.forEach{item->key(itemKey(item)){Box(Modifier.weight(1f)){content(item)}}}
                    repeat(columns-row.size){Spacer(Modifier.weight(1f))}
                }
            }
        }
    }
}

@Composable fun RecipeTile(name:String,actions:List<RecipeTileAction>,modifier:Modifier=Modifier,locked:Boolean=false,assetKey:String?=null,warnings:List<String> = emptyList()){
    val fontScale=LocalDensity.current.fontScale
    SoftSurface(modifier.fillMaxWidth().semantics{stateDescription=if(locked)"已锁定"else"未锁定"},radius=22.dp,padding=10.dp,spacing=8.dp){
        RecipePhoto(name,Modifier.fillMaxWidth().aspectRatio(1.35f).clip(RoundedCornerShape(15.dp)),assetKey)
        Text(name,Modifier.fillMaxWidth(),style=MaterialTheme.typography.titleMedium,textAlign=TextAlign.Center)
        warnings.forEach{Text("偏好提醒：$it",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)}
        BoxWithConstraints(Modifier.fillMaxWidth()){
            val singleRow=actions.size<=2||(maxWidth>=148.dp&&fontScale<=1.3f)
            Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
                actions.chunked(if(singleRow)actions.size.coerceAtLeast(1)else 2).forEach{row->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                        row.forEach{action->RecipeTileButton(name,action,Modifier.weight(1f))}
                    }
                }
            }
        }
    }
}

@Composable private fun RecipeTileButton(name:String,action:RecipeTileAction,modifier:Modifier){
    val shape=RoundedCornerShape(12.dp)
    Box(modifier.heightIn(min=48.dp).clip(shape)
        .background(FoodColors.Surface)
        .border(1.dp,FoodColors.Line,shape)
        .clickable(enabled=action.enabled,role=Role.Button,onClick=action.onClick)
        .semantics{contentDescription="$name，${action.label}"}
        .padding(horizontal=4.dp,vertical=10.dp),contentAlignment=Alignment.Center){
        Text(action.label,style=MaterialTheme.typography.labelMedium,color=if(action.enabled)FoodColors.Ink else FoodColors.Secondary,textAlign=TextAlign.Center)
    }
}
