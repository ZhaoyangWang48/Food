package com.yanxu.android.ui.meal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.readableError
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/** A large in-place card keeps the current selection and scroll position behind it. */
@Composable fun RecipeReadDialog(id:Long,menuActions:(@Composable ColumnScope.()->Unit)?=null,onClose:()->Unit){
    var recipe by remember(id){mutableStateOf<JSONObject?>(null)}
    var error by remember(id){mutableStateOf<String?>(null)}
    var attempt by remember(id){mutableIntStateOf(0)}
    LaunchedEffect(id,attempt){try{recipe=LocalApi.objectRequest("GET","/recipes/$id");error=null}catch(e:CancellationException){throw e}catch(e:Exception){error=readableError(e)}}
    Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Box(Modifier.fillMaxSize().padding(horizontal=16.dp,vertical=24.dp),contentAlignment=Alignment.Center){
            SoftSurface(Modifier.widthIn(max=680.dp).fillMaxWidth().fillMaxHeight(.88f),padding=18.dp){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Text(recipe?.str("name")?:"菜谱详情",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                    TextButton(onClick=onClose){Text("关闭")}
                }
                HorizontalDivider(color=FoodColors.Line)
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(14.dp)){
                    menuActions?.invoke(this)
                    error?.let{Notice(it){attempt++}}
                    if(recipe==null&&error==null)BusyState()
                    recipe?.let{RecipeDetailsContent(it)}
                }
            }
        }
    }
}

@Composable fun RecipeDetailsContent(recipe:JSONObject){
    val steps=recipe.list("steps")
    val active=steps.filter{it.optBoolean("activeCook")}.sumOf{it.optInt("durationSeconds")}
    RecipePhoto(recipe.str("name"),Modifier.fillMaxWidth().height(180.dp),recipe.str("assetKey"))
    val uriHandler=LocalUriHandler.current
    if(!recipe.str("assetKey").isNullOrBlank())Text("像素菜品示意；缺失时使用下列来源的照片兜底。",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
    recipePhotoSampleNote(recipe.str("name"))?.let{Text(it,style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)}
    recipePhotoCredit(recipe.str("name"))?.let{credit->
        Text(credit,style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
        recipePhotoSource(recipe.str("name"))?.let{source->TextButton(onClick={uriHandler.openUri(source)}){Text("图片来源与许可")}}
    }
    Text("基准 ${numberText(recipe.str("servings"))} 份 · ${recipe.str("category")} · ${recipe.str("difficulty")}",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
    Text("${steps.size} 个步骤 · 动手约 ${(active+59)/60} 分钟",style=MaterialTheme.typography.titleMedium)
    Text("食材用量",style=MaterialTheme.typography.titleLarge)
    recipe.list("ingredients").forEach{ingredient->
        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            PixelAsset(ingredient.str("assetKey"),ingredient.str("displayName"),Modifier.size(48.dp))
            Text("${ingredient.str("displayName")}  ${numberText(ingredient.str("quantity"))} ${ingredient.str("unit")}${if(ingredient.optBoolean("optionalItem"))"（可选）"else""}")
        }
        ingredient.str("specification").takeIf(String::isNotBlank)?.let{Text(it,style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)}
    }
    HorizontalDivider(color=FoodColors.Line)
    Text("制作步骤",style=MaterialTheme.typography.titleLarge)
    steps.forEach{step->key(step.optInt("stepOrder")){
        var expanded by rememberSaveable(recipe.optLong("id"),step.optInt("stepOrder")){mutableStateOf(false)}
        Column(verticalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.fillMaxWidth()){
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                AppIcon(if(step.optBoolean("activeCook"))Glyph.Chef else Glyph.Clock,Modifier.size(24.dp))
                Text("${step.optInt("stepOrder")}. ${step.str("shortTitle").ifBlank{if(step.optBoolean("activeCook"))"操作"else"等待与检查"}}",style=MaterialTheme.typography.titleMedium)
            }
            Text(step.str("instructionText"))
            Text(listOf(if(step.optBoolean("activeCook"))"动手操作"else"可并行等待",clockText(step.optLong("durationSeconds")),step.str("equipmentType"),step.str("heatLevel")).filter(String::isNotBlank).joinToString(" · "),style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            if(step.str("completionCriteria").isNotBlank())Text("完成判断：${step.str("completionCriteria")}",style=MaterialTheme.typography.bodyMedium)
            if(step.str("safetyNote").isNotBlank())Text("注意：${step.str("safetyNote")}",style=MaterialTheme.typography.bodyMedium)
            val extras=listOf("technique" to "关键技巧","troubleshooting" to "出错时","reminderNote" to "检查提醒").filter{step.str(it.first).isNotBlank()}
            if(extras.isNotEmpty())TextButton(onClick={expanded=!expanded}){Text(if(expanded)"收起技巧与提醒"else"查看技巧与提醒")}
            if(expanded)extras.forEach{(field,label)->Text("$label：${step.str(field)}",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)}
            HorizontalDivider(color=FoodColors.Line)
        }
    }}
    if(recipe.str("sourceNote").isNotBlank())Text("来源：${recipe.str("sourceNote")}",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
}
