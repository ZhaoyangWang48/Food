package com.yanxu.android.data

import java.math.BigDecimal

data class Participant(val name:String,val age:String,val allergies:List<String>,val restrictions:List<String>,val profileId:Long?=null,val notes:String="",val hometown:String?=null,val cuisinePreferences:List<String> = emptyList(),val flavorPreferences:List<String> = emptyList(),val participantKey:String?=null,val gender:String="UNSPECIFIED",val avatarMode:String="AUTO",val avatarKey:String?=null,val dislikedIngredientIds:List<Long> = emptyList(),val dislikedIngredients:List<Pair<Long,String>> = emptyList(),val allergySelection:String?=null,val dietarySelection:String?=null)
data class MenuItem(val recipeId:Long,val name:String,val servings:String,val locked:Boolean,val assetKey:String?=null,val menuItemId:Long?=null)
data class MealData(val id:Long,val title:String,val occasion:String,val serveAt:String,val budget:String?,val status:String,val version:Long,val restrictionsConfirmed:Boolean,val participants:List<Participant>,val items:List<MenuItem>,val capabilities:MealCapabilities?=null,val menuConflicts:List<MenuConflict> = emptyList(),val unresolvedRestrictions:List<String> = emptyList(),val targetDishCount:Int?=null,val menuWarnings:List<MenuConflict> = emptyList(),val unresolvedRestrictionDetails:List<UnresolvedRestriction> = emptyList(),val cookingMode:String="SOLO")
data class ShoppingConsumption(val mealId:Long?,val sourceType:String,val quantity:String)
data class ShoppingLine(val id:Long,val ingredientId:Long,val name:String,val category:String,val quantity:String,val unit:String,val estimate:String?,val source:String,val priceDate:String,val checked:Boolean,val bought:String?,val actualPrice:String?,val version:Long=0,val canPurchase:Boolean=false,val purchaseReason:String="",val canUndo:Boolean=false,val undoReason:String="",val reversibleQuantity:String="0",val consumedQuantity:String?=null,val suggestedPurchaseQuantity:String="0",val consumptionRecords:List<ShoppingConsumption> = emptyList(),
    val requiredQuantity:String?=null,val coveredByStockQuantity:String="0")
data class InStockLine(val ingredientId:Long,val name:String,val category:String,val unit:String,
    val requiredQuantity:String,val coveredByStockQuantity:String)
data class ShoppingData(val batchId:Long?,val status:String,val lines:List<ShoppingLine>,val total:String?,val unpriced:Int,val overBudget:Boolean,val purchasedLines:List<ShoppingLine> = emptyList(),val mealVersion:Long=0,
    val inStockLines:List<InStockLine> = emptyList())
data class CookingTask(val id:Long,val dish:String,val order:Int,val instruction:String,val duration:Int,val remaining:Int,val active:Boolean,val equipment:String,val reminder:String,val state:String,val version:Long,val startedAt:String,val start:Int?,val end:Int?,val canStart:Boolean=false,val blockedReason:String="",val dependencies:List<Int> = emptyList(),val shortTitle:String="",val heatLevel:String="",val technique:String="",val completionCriteria:String="",val troubleshooting:String="",val safetyNote:String="",val dueAtEpochMillis:Long?=null,val timerSource:String="",val menuItemId:Long?=null) {
    val title:String get()=shortTitle.ifBlank{instruction}
}
data class CookingAction(val task:CookingTask,val action:String,val label:String,val canExecute:Boolean,val reason:String="")
data class ScheduleData(val mealId:Long,val mealVersion:Long,val planId:Long?,val version:Int?,val mode:String,val solver:String,val state:String,val finishSeconds:Int?,val suggestedStart:String,val finishAt:String,val lateness:Long?,val tasks:List<CookingTask>,val currentAction:CookingAction?=null,val nextAction:CookingAction?=null,val parallelWaiting:List<CookingAction> = emptyList(),val blockedReason:String="",val serverNowEpochMillis:Long?=null,val completedTaskCount:Int=0,val totalTaskCount:Int=0,val kitchenChanged:Boolean=false)

fun stageOf(meal:MealData,plan:ScheduleData?):Int=when {
    meal.status=="COMPLETED"->5
    meal.status=="COOKING"->4
    meal.status=="SHOPPING" || meal.capabilities?.stockShortage == true->2
    meal.status=="READY"->if(plan?.state=="ACTIVE" && !plan.kitchenChanged)4 else 3
    meal.participants.isEmpty()->0
    else->1
}
fun statusLabel(value:String)=when(value){"DRAFT"->"准备中";"SHOPPING"->"待采购";"READY"->"已备妥";"COOKING"->"正在做饭";"COMPLETED"->"已完成";"CANCELLED"->"已取消";"USABLE"->"已发布";"ARCHIVED"->"已归档";"RUNNING"->"进行中";"NOT_STARTED"->"未开始";"OPTIMAL"->"已求得最优方案";"FEASIBLE"->"已有可行方案";"INFEASIBLE"->"未找到可行方案";"UNKNOWN"->"本次尚未判定";"FAILED"->"处理失败";"INTERRUPTED"->"处理已中断";"APPLIED"->"已采用";"PROPOSED"->"待确认";"ACTIVE"->"正式计划";"NONE"->"尚无计划";else->value}
fun remainingSeconds(serverRemaining:Int,fetchedAt:Long,now:Long):Long=(serverRemaining-(now-fetchedAt).coerceAtLeast(0)/1000).coerceAtLeast(0)
fun clockText(seconds:Long):String="%02d:%02d".format(seconds/60,seconds%60)
fun numberText(value:String?):String=value?.toBigDecimalOrNull()?.stripTrailingZeros()?.toPlainString().orEmpty()
fun positiveNumber(value:String,label:String):BigDecimal=value.toBigDecimalOrNull()?.takeIf{it>BigDecimal.ZERO}?:throw IllegalArgumentException("${label}须为大于零的数字")
fun nonNegativeNumber(value:String,label:String):BigDecimal?=if(value.isBlank())null else value.toBigDecimalOrNull()?.takeIf{it>=BigDecimal.ZERO}?:throw IllegalArgumentException("${label}须为零或正数")
fun displayTime(value:String)=value.replace('T',' ').take(16).ifBlank{"未设置"}

data class MealCapabilities(val canEditArrangement:Boolean,val editArrangementReason:String,val canConfirmMenu:Boolean,val confirmMenuReason:String,val canPlan:Boolean,val planReason:String,val canStartCooking:Boolean,val startCookingReason:String,val stockShortage:Boolean=false)
data class MenuConflict(val recipeId:Long,val recipeName:String,val restriction:String,val participantName:String,val matchedIngredient:String,val source:String="UNKNOWN",val severity:String="HARD",val participantKey:String?=null,val profileId:Long?=null)
data class UnresolvedRestriction(val restriction:String,val participantName:String,val source:String,val participantKey:String?=null,val profileId:Long?=null,val status:String="UNKNOWN",val severity:String="HARD")
fun MealData.canEditArrangement()=capabilities?.canEditArrangement ?: (status in listOf("DRAFT","SHOPPING","READY"))
