package com.yanxu.android.data
import org.json.JSONObject
import org.json.JSONArray

private fun JSONObject.nullString(key:String)=if(isNull(key))null else get(key).toString()
private fun JSONObject.nullLong(key:String)=if(isNull(key))null else optLong(key)
private fun JSONObject.nullInt(key:String)=if(isNull(key))null else optInt(key)
fun JSONObject.textList(key:String):List<String> = optJSONArray(key)?.let{a->(0 until a.length()).map{a.getString(it)}}.orEmpty()
fun JSONObject.toMeal()=MealData(getLong("id"),str("title"),str("occasion"),str("serveAt"),nullString("budgetAmount"),str("status"),getLong("version"),optBoolean("restrictionsConfirmed"),list("participants").map{it.toParticipant()},list("items").map{MenuItem(it.getLong("recipeId"),it.str("recipeName"),it.str("servings"),it.optBoolean("locked"),it.nullString("assetKey"),it.nullLong("menuItemId"))},optJSONObject("capabilities")?.let{c->MealCapabilities(c.optBoolean("canEditArrangement"),c.str("editArrangementReason"),c.optBoolean("canConfirmMenu"),c.str("confirmMenuReason"),c.optBoolean("canPlan"),c.str("planReason"),c.optBoolean("canStartCooking"),c.str("startCookingReason"),c.optBoolean("stockShortage"))},list("menuConflicts").map{it.toMenuConflict()},textList("unresolvedRestrictions"),if(isNull("targetDishCount"))null else optInt("targetDishCount").takeIf{it>0},list("menuWarnings").map{it.toMenuConflict()},list("unresolvedRestrictionDetails").map{UnresolvedRestriction(it.str("restriction"),it.str("participantName"),it.str("source"),it.nullString("participantKey"),it.nullLong("profileId"),it.str("status").ifBlank{"UNKNOWN"},it.str("severity").ifBlank{"HARD"})}).copy(cookingMode=str("cookingMode").ifBlank{"SOLO"})
internal fun JSONObject.toShoppingLine()=ShoppingLine(getLong("id"),getLong("ingredientId"),str("ingredientName"),str("category"),str("requestedQuantity"),str("unit"),nullString("estimatedUnitPrice"),str("priceSource"),str("priceUpdatedAt"),optBoolean("checked"),nullString("boughtQuantity"),nullString("actualUnitPrice"),optLong("version"),optBoolean("canPurchase"),str("purchaseReason"),optBoolean("canUndo"),str("undoReason"),str("reversibleQuantity").ifBlank{"0"},nullString("consumedQuantity"),str("suggestedPurchaseQuantity").ifBlank{"0"},list("consumptionRecords").map{ShoppingConsumption(it.nullLong("mealId"),it.str("sourceType"),it.str("quantity"))},
    requiredQuantity = nullString("requiredQuantity"), coveredByStockQuantity = str("coveredByStockQuantity").ifBlank { "0" })
fun JSONObject.toShopping()=ShoppingData(nullLong("batchId"),str("status"),list("lines").map{it.toShoppingLine()},nullString("estimatedTotal"),optInt("unpricedCount"),optBoolean("budgetExceeded"),(if(has("purchasedLines"))list("purchasedLines")else list("lines").filter{it.optBoolean("checked")}).map{it.toShoppingLine()},optLong("mealVersion"),
    inStockLines = list("inStockLines").map { InStockLine(it.getLong("ingredientId"), it.str("ingredientName"),
        it.str("category"), it.str("unit"), it.str("requiredQuantity"), it.str("coveredByStockQuantity")) })
fun JSONObject.toCookingTask()=CookingTask(getLong("id"),str("dishName"),optInt("stepOrder"),str("instruction"),optInt("durationSeconds"),optInt("remainingSeconds"),optBoolean("activeCook"),str("equipmentType"),str("reminderNote"),str("state"),getLong("version"),str("actualStartedAt"),nullInt("plannedStartSeconds"),nullInt("plannedEndSeconds"),optBoolean("canStart"),str("blockedReason"),optJSONArray("dependsOnOrders")?.let{a->(0 until a.length()).map{a.getInt(it)}}.orEmpty(),str("shortTitle"),str("heatLevel"),str("technique"),str("completionCriteria"),str("troubleshooting"),str("safetyNote"),nullLong("dueAtEpochMillis"),str("timerSource"),nullLong("menuItemId"))
fun JSONObject.toCookingAction()=CookingAction(getJSONObject("task").toCookingTask(),str("action"),str("label"),optBoolean("canExecute"),str("reason"))
fun JSONObject.toSchedule()=ScheduleData(getLong("mealId"),getLong("mealVersion"),nullLong("planId"),nullInt("planVersion"),str("mode"),str("solverStatus"),str("planState"),nullInt("estimatedFinishSeconds"),str("suggestedStartAt"),str("estimatedFinishAt"),nullLong("latenessSeconds"),list("tasks").map{it.toCookingTask()},optJSONObject("currentAction")?.toCookingAction(),optJSONObject("nextAction")?.toCookingAction(),list("parallelWaiting").map{it.toCookingAction()},str("blockedReason"),nullLong("serverNowEpochMillis"),optInt("completedTaskCount"),optInt("totalTaskCount"),optBoolean("kitchenChanged"))

open class FoodRepository {
    open suspend fun profiles()=LocalApi.arrayRequest("/profiles").objects()
    open suspend fun meals()=(try { LocalApi.arrayRequest("/meals/summaries") }
        catch(e:ApiException) { if(e.status==404) LocalApi.arrayRequest("/meals") else throw e }).objects().map{it.toMeal()}
    open suspend fun meal(id:Long)=LocalApi.objectRequest("GET","/meals/$id").toMeal()
    open suspend fun shopping(id:Long)=LocalApi.objectRequest("GET","/meals/$id/shopping").toShopping()
    open suspend fun shoppingIngredientAssets() = LocalApi.arrayRequest("/ingredients").objects()
        .associate { it.getLong("id") to it.str("assetKey") }
    open suspend fun reconcileShopping(id:Long)=LocalApi.objectRequest("POST","/meals/$id/shopping/reconcile").toShopping()
    open suspend fun useHouseholdStock(line: ShoppingLine, operationKey: String) {
        LocalApi.objectRequest("POST", "/inventory/adjust", JSONObject().put("ingredientId", line.ingredientId)
            .put("deltaQuantity", line.quantity.toBigDecimal()).put("shoppingLineId", line.id)
            .put("expectedLineVersion", line.version).put("operationKey", operationKey).put("note", "家里已有"))
    }
    open suspend fun setPurchased(mealId:Long,lineId:Long,command:ShoppingPurchaseCommand)=LocalApi.objectRequest("PUT","/meals/$mealId/shopping/lines/$lineId/purchase",JSONObject().put("desiredState",command.desiredState).put("quantity",command.quantity.toBigDecimal()).put("actualUnitPrice",command.actualUnitPrice?.toBigDecimal()?:JSONObject.NULL).put("expectedVersion",command.expectedVersion).put("operationKey",command.operationKey)).toShopping()
    open suspend fun purchaseOperation(mealId:Long,operationKey:String)=LocalApi.objectRequest("GET","/meals/$mealId/purchase-operations/$operationKey").toShopping()
    open suspend fun schedule(id:Long)=LocalApi.objectRequest("GET","/meals/$id/schedule").toSchedule()
    open suspend fun proposal(mealId:Long,planId:Long)=LocalApi.objectRequest("GET","/meals/$mealId/schedule/proposals/$planId").toSchedule()
    open suspend fun rehearsal(mealId:Long,planId:Long)=LocalApi.objectRequest("GET","/meals/$mealId/schedule/plans/$planId/rehearsal").toRehearsalPlan()
    open suspend fun cookingOperation(mealId:Long,key:String)=LocalApi.objectRequest("GET","/meals/$mealId/cooking/operations/$key")
    open suspend fun cookingCommand(command:CookingCommand):JSONObject {
        val body=JSONObject().put("operationKey",command.operationKey).put("expectedMealVersion",command.mealVersion)
        val path=when(command.action){
            "START_MEAL"->"cooking/start"
            "ADVANCE"->{body.put("taskId",command.taskId).put("expectedTaskVersion",command.taskVersion).put("startNext",true);"cooking/advance"}
            else->{body.put("expectedVersion",command.taskVersion);"tasks/${command.taskId}/${if(command.action=="START")"start"else"complete"}"}
        }
        return LocalApi.objectRequest("POST","/meals/${command.mealId}/$path",body)
    }
    suspend fun saveMenu(meal:MealData,items:List<MenuItem>,allowUnlock:Boolean) {
        val body=JSONObject().put("expectedVersion",meal.version).put("allowUnlock",allowUnlock).put("items",JSONArray().apply{items.forEach{put(JSONObject().put("recipeId",it.recipeId).put("servings",positiveNumber(it.servings,"份量")).put("locked",it.locked))}})
        LocalApi.objectRequest("PUT","/meals/${meal.id}/menu",body)
    }
    suspend fun propose(meal:MealData,mode:String)=LocalApi.objectRequest("POST","/meals/${meal.id}/schedule/proposals",JSONObject().put("expectedMealVersion",meal.version).put("mode",mode)).toSchedule()
    suspend fun adopt(plan:ScheduleData)=LocalApi.objectRequest("POST","/meals/${plan.mealId}/schedule/proposals/${plan.planId}/adopt",JSONObject().put("expectedMealVersion",plan.mealVersion))
    suspend fun task(mealId:Long,task:CookingTask)=LocalApi.objectRequest("POST","/meals/$mealId/tasks/${task.id}/${if(task.state=="RUNNING")"complete" else "start"}",JSONObject().put("expectedVersion",task.version))
}
