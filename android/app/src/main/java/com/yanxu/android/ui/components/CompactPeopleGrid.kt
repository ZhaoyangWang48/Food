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
                    PersonAvatar(p)
                    Text(p.str("displayName").ifBlank{"临时客人 ${index+1}"},style=MaterialTheme.typography.titleLarge)
                    Text("${p.str("ageGroup").ifBlank{"年龄未填写"}} · ${personGenderChoices[p.str("gender")]?:"未填写"}",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
                    PersonRestrictionLine("过敏",compactPersonList(p.personTextValues("allergies"),"未填写，请核对"))
                    PersonRestrictionLine("明确禁食",compactPersonList(p.personTextValues("dietaryRestrictions"),"未填写，请核对"))
                    PersonRestrictionLine("不喜欢",compactPersonList(p.dislikedNameValues(),"未填写"))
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
            PersonAvatar(person,96)
            Text("${person.str("ageGroup")} ${person.str("hometown")}".trim())
            Text("性别：${personGenderChoices[person.str("gender")]?:"未填写"}")
            PersonRestrictionLine("过敏",restrictionSummary(person.personTextValues("allergies")))
            PersonRestrictionLine("明确禁食",restrictionSummary(person.personTextValues("dietaryRestrictions")))
            PersonRestrictionLine("不喜欢",person.dislikedNames())
            person.textList("cuisinePreferences").takeIf{it.isNotEmpty()}?.let{Text("菜系：${it.joinToString("、")}")}
            person.textList("flavorPreferences").takeIf{it.isNotEmpty()}?.let{Text("口味：${it.joinToString("、")}")}
            if(person.str("notes").isNotBlank())Text(person.str("notes"))
        }
    },confirmButton={TextButton(onClick=onClose){Text("关闭")}},dismissButton={Row{if(onEdit!=null)TextButton(onClick=onEdit){Text("编辑")};if(onArchive!=null)TextButton(onClick=onArchive){Text("归档")}}},containerColor=FoodColors.Surface)
}
