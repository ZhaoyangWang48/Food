package com.yanxu.android.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.yanxu.android.data.*

@Composable fun MealRestrictionNotices(meal:MealData){
    meal.menuConflicts.forEach{
        Notice("${restrictionSourceLabel(it.source)} · ${it.participantName}：${it.recipeName}含${it.matchedIngredient}（${it.restriction}），请替换这道菜。")
    }
    meal.menuWarnings.forEach{
        PersonRestrictionLine("不喜欢","${it.participantName} · ${it.recipeName}含${it.matchedIngredient}；软偏好提醒，可以保留这道菜。")
    }
    if(meal.unresolvedRestrictionDetails.isNotEmpty())meal.unresolvedRestrictionDetails.forEach{
        Notice("${restrictionSourceLabel(it.source)} · ${it.participantName}：${it.restriction}的食材映射未知，请核对。")
    }else meal.unresolvedRestrictions.forEach{Notice("需要核对：$it")}
}
