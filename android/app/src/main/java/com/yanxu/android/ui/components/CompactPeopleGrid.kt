package com.yanxu.android.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.data.*
import org.json.JSONObject

@Composable fun CompactPeopleGrid(people:List<JSONObject>,onRemove:((Int)->Unit)?=null,onDetails:(Int)->Unit){
    people.withIndex().toList().chunked(2).forEach{pair->
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
            pair.forEach{(index,p)->
                SoftSurface(Modifier.weight(1f),radius=20.dp,padding=12.dp,spacing=6.dp){
                    Text(p.str("displayName").ifBlank{"临时客人 ${index+1}"},style=MaterialTheme.typography.titleLarge)
                    val note=p.str("notes").ifBlank{p.str("ageGroup")}
                    if(note.isNotBlank())Text(note,maxLines=2,style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
                    val actions:@Composable ()->Unit={
                        if(onRemove!=null)PersonCardAction("取消","取消${p.str("displayName")}"){onRemove(index)}
                        PersonCardAction("详情","${p.str("displayName")}详情"){onDetails(index)}
                    }
                    if(LocalDensity.current.fontScale>1.3f)Column(Modifier.fillMaxWidth()){actions()}else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                        if(onRemove!=null)PersonCardAction("取消","取消${p.str("displayName")}",Modifier.weight(1f)){onRemove(index)}
                        PersonCardAction("详情","${p.str("displayName")}详情",Modifier.weight(1f)){onDetails(index)}
                    }
                }
            }
            if(pair.size==1)Spacer(Modifier.weight(1f))
        }
    }
}
@Composable private fun PersonCardAction(label:String,description:String,modifier:Modifier=Modifier,onClick:()->Unit){
    Box(modifier.fillMaxWidth().heightIn(min=48.dp).clickable(role=Role.Button,onClick=onClick).semantics{contentDescription=description}.padding(horizontal=4.dp,vertical=10.dp),contentAlignment=Alignment.Center){Text(label,style=MaterialTheme.typography.labelMedium)}
}
@Composable fun PersonReadDetails(person:JSONObject,onEdit:(()->Unit)?=null,onArchive:(()->Unit)?=null,onClose:()->Unit){
    AlertDialog(onDismissRequest=onClose,title={Text(person.str("displayName"),style=MaterialTheme.typography.headlineSmall)},text={
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Text("${person.str("ageGroup")} ${person.str("hometown")}".trim())
            Text("过敏：${person.textList("allergies").joinToString("、").ifBlank{if(person.optBoolean("restrictionsConfirmed"))"未记录相关限制"else"未填写，请核对"}}")
            Text("明确禁食：${person.textList("dietaryRestrictions").joinToString("、").ifBlank{if(person.optBoolean("restrictionsConfirmed"))"未记录相关限制"else"未填写，请核对"}}")
            person.textList("cuisinePreferences").takeIf{it.isNotEmpty()}?.let{Text("菜系：${it.joinToString("、")}")}
            person.textList("flavorPreferences").takeIf{it.isNotEmpty()}?.let{Text("口味：${it.joinToString("、")}")}
            if(person.str("notes").isNotBlank())Text(person.str("notes"))
        }
    },confirmButton={TextButton(onClick=onClose){Text("关闭")}},dismissButton={Row{if(onEdit!=null)TextButton(onClick=onEdit){Text("编辑")};if(onArchive!=null)TextButton(onClick=onArchive){Text("归档")}}},containerColor=FoodColors.Surface)
}
