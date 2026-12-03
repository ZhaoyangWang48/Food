package com.yanxu.android

import com.yanxu.android.data.CookingCommand
import com.yanxu.android.data.FoodRepository
import com.yanxu.android.data.LocalApi
import com.yanxu.android.data.MenuItem
import com.yanxu.android.data.ShoppingPurchaseRules
import com.yanxu.android.data.objects
import com.yanxu.android.data.str
import org.json.JSONArray
import org.json.JSONObject

/** A dated ticket can be created from this undated, genuinely completed meal. All writes use the signed-in workspace. */
internal suspend fun prepareTicketReviewMeal(title: String): Long {
    val repository = FoodRepository()
    if (LocalApi.arrayRequest("/kitchens").length() == 0) {
        LocalApi.objectRequest("POST", "/kitchens", JSONObject().put("name", "饭票回归厨房")
            .put("stoveBurners", 1).put("woks", 1).put("steamers", 1).put("riceCookers", 1).put("ovens", 1))
    }
    val stock = LocalApi.arrayRequest("/inventory").objects().associate { it.getLong("ingredientId") to it.str("quantity").toBigDecimal() }
    val vegetables = LocalApi.arrayRequest("/ingredients").objects().associateBy { it.str("name") }
    val ingredient = listOf("南瓜", "胡萝卜", "土豆", "冬瓜", "黄瓜", "番茄", "洋葱").mapNotNull(vegetables::get)
        .first { (stock[it.getLong("id")]?.signum() ?: 0) == 0 }
    val name = ingredient.getString("name")
    val item = JSONObject().put("ingredientId", ingredient.getLong("id")).put("displayName", name)
        .put("quantity", 50).put("unit", ingredient.getString("baseUnit"))
    val menu = listOf("丁", "片").map { cut ->
        val dish = "蒸${name}${cut}"
        val step = JSONObject().put("stepOrder", 1).put("shortTitle", "蒸熟装盘")
            .put("instructionText", "将${name}洗净切${cut}，蒸熟装盘。").put("durationSeconds", 300).put("activeCook", true)
        val recipe = LocalApi.objectRequest("POST", "/recipes", JSONObject().put("name", dish).put("servings", 1)
            .put("sourceNote", title).put("ingredients", JSONArray().put(item)).put("steps", JSONArray().put(step)))
        val recipeId = recipe.getLong("id")
        LocalApi.objectRequest("POST", "/recipes/$recipeId/publish")
        MenuItem(recipeId, dish, "1", false)
    }
    val guests = listOf("阿禾", "阿橙", "小满").map { JSONObject().put("displayName", it).put("ageGroup", "成人") }
    val created = LocalApi.objectRequest("POST", "/meals", JSONObject().put("title", title).put("occasion", "家庭聚餐")
        .put("guests", JSONArray(guests)).put("restrictionsConfirmed", true).put("targetDishCount", menu.size))
    val id = created.getLong("id")
    repository.saveMenu(repository.meal(id), menu, false)
    LocalApi.objectRequest("POST", "/meals/$id/confirm")
    val line = repository.shopping(id).lines.single()
    check(line.ingredientId == ingredient.getLong("id"))
    repository.setPurchased(id, line.id, ShoppingPurchaseRules.command(line, ShoppingPurchaseRules.suggested(line), ""))
    val proposal = repository.propose(repository.meal(id), "SPEED")
    repository.adopt(proposal)
    repository.cookingCommand(CookingCommand(id, repository.meal(id).version, "START_MEAL"))
    repeat(menu.size) {
        val plan = repository.schedule(id)
        val running = plan.tasks.single { it.state == "RUNNING" }
        repository.cookingCommand(CookingCommand(id, plan.mealVersion, "ADVANCE", running.id, running.version))
    }
    check(repository.meal(id).status == "COMPLETED")
    return id
}
