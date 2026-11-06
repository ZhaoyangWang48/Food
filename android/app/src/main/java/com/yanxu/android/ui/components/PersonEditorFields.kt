package com.yanxu.android.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.ui.main.readableError
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

@Composable fun PersonAvatar(person:JSONObject,size:Int=64){
    val key=personAvatarKey(person.str("ageGroup"),person.str("gender"),person.str("avatarMode"),person.str("avatarKey"))
    PixelAsset(key,"${person.str("displayName")}头像",Modifier.size(size.dp))
}

@Composable fun PersonRestrictionLine(label:String,value:String){
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.Top){
        AppIcon(when(label){"明确禁食"->Glyph.Close;"不喜欢"->Glyph.Leaf;else->Glyph.Info},Modifier.size(18.dp))
        Text("$label：$value",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
    }
}

fun JSONObject.dislikedNameValues():List<String> {
    val names=list("dislikedIngredients").map{it.str("name")}.filter(String::isNotBlank)
    return if(names.isNotEmpty())names else longList("dislikedIngredientIds").map{"标准食材 #$it"}
}
fun JSONObject.dislikedNames():String=dislikedNameValues().joinToString("、").ifBlank{"未填写"}

/** Shared by the active catalog and meal snapshot editors. Changes never infer gender. */
@Composable fun PersonEditorFields(person:JSONObject,onChange:(JSONObject)->Unit,ingredients:List<JSONObject>?=null){
    var loaded by remember{mutableStateOf(emptyList<JSONObject>())}
    var ingredientError by remember{mutableStateOf<String?>(null)}
    var attempt by remember{mutableIntStateOf(0)}
    var search by remember{mutableStateOf("")}
    var showIngredients by remember{mutableStateOf(false)}
    LaunchedEffect(ingredients,attempt){if(ingredients==null)try{loaded=LocalApi.arrayRequest("/ingredients").objects();ingredientError=null}catch(e:CancellationException){throw e}catch(e:Exception){ingredientError=readableError(e)}}
    val catalog=ingredients?:loaded
    fun set(key:String,value:Any){onChange(JSONObject(person.toString()).put(key,value))}
    InputField("称呼",person.str("displayName"),{set("displayName",it)})
    Text("年龄段",style=MaterialTheme.typography.titleMedium)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){personAgeChoices.forEach{age->TextButton(onClick={set("ageGroup",age)},modifier=Modifier.weight(1f)){Text(age)}}}
    InputField("年龄段（也可自由填写）",person.str("ageGroup"),{set("ageGroup",it)})
    ChoiceField("性别（可不填）",person.str("gender").ifBlank{"UNSPECIFIED"},personGenderChoices.toList()){set("gender",it)}
    Text("头像预览",style=MaterialTheme.typography.titleMedium)
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        PersonAvatar(person,80)
        Column{Text(if(person.str("avatarMode")=="MANUAL")"手动头像"else"自动头像");Text(if(person.str("avatarMode")=="MANUAL")"手选仅改变头像外观，不会修改年龄或性别。"else"仅使用已填写的年龄段和性别；未知年龄使用通用头像。",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)}
    }
    Segments(listOf("自动","手选"),if(person.str("avatarMode")=="MANUAL")1 else 0,{index->
        onChange(JSONObject(person.toString()).put("avatarMode",if(index==0)"AUTO"else"MANUAL").put("avatarKey",if(index==0)JSONObject.NULL else personAvatarKey(person.str("ageGroup"),person.str("gender"),person.str("avatarMode"),person.str("avatarKey"))))
    })
    if(person.str("avatarMode")=="MANUAL")personAvatarChoices.entries.chunked(2).forEach{pair->
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){pair.forEach{(key,label)->
            OutlinedButton(onClick={set("avatarKey",key)},modifier=Modifier.weight(1f).testTag(key)){
                Column(horizontalAlignment=Alignment.CenterHorizontally){PixelAsset(key,label,Modifier.size(48.dp));Text(if(person.str("avatarKey")==key)"✓ $label"else label,style=MaterialTheme.typography.labelSmall)}
            }
        }}}
    InputField("籍贯",person.str("hometown"),{set("hometown",it)})
    fun text(key:String)=if(person.opt(key) is JSONArray)person.textList(key).joinToString(",")else person.str(key)
    InputField("过敏食材（硬限制，逗号分隔）",text("allergies"),{set("allergies",it)})
    InputField("明确禁食（硬限制，逗号分隔）",text("dietaryRestrictions"),{set("dietaryRestrictions",it)})
    Text("未填写代表尚未提供信息，请核对；不会视为无过敏或无禁食。",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
    Text("不喜欢的食材 · 软偏好",style=MaterialTheme.typography.titleMedium)
    Text(person.dislikedNames(),style=MaterialTheme.typography.bodyMedium)
    Text("只从标准食材选择，影响推荐顺序，不作为过敏或禁食阻断。",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
    TextButton(onClick={showIngredients=!showIngredients}){Text(if(showIngredients)"收起标准食材"else"选择不喜欢的标准食材")}
    if(showIngredients){
        ingredientError?.let{Notice("标准食材读取失败，已选食材保留：$it"){attempt++}}
        InputField("搜索标准食材",search,{search=it})
        val selected=person.longList("dislikedIngredientIds")
        val retained=selected.filter{id->catalog.none{it.optLong("id")==id}}.map{id->
            person.list("dislikedIngredients").firstOrNull{it.optLong("id")==id}?:JSONObject().put("id",id).put("name","已选标准食材 #$id")
        }
        val choices=(catalog+retained).filter{it.str("name").contains(search)}
        if(choices.isEmpty())Text("暂无匹配的标准食材",color=FoodColors.Secondary)
        choices.forEach{ingredient->val id=ingredient.getLong("id");CheckRow(ingredient.str("name"),id in selected,{checked->
            val ids=if(checked)(selected+id).distinct()else selected-id
            val names=(catalog+retained).filter{it.optLong("id") in ids}.distinctBy{it.optLong("id")}.map{JSONObject().put("id",it.getLong("id")).put("name",it.str("name"))}
            onChange(JSONObject(person.toString()).put("dislikedIngredientIds",JSONArray(ids)).put("dislikedIngredients",JSONArray(names)))
        })}
    }
    InputField("菜系偏好（逗号分隔）",text("cuisinePreferences"),{set("cuisinePreferences",it)})
    InputField("口味偏好（原有文本保留）",text("flavorPreferences"),{set("flavorPreferences",it)})
    InputField("备注（原有文本保留）",person.str("notes"),{set("notes",it)},multiline=true)
}
