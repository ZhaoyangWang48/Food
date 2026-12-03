package com.yanxu.android.ui.records

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.readableError
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

internal data class NutritionAmounts(val kcal: String?, val protein: String?, val fat: String?, val carbs: String?) {
    val macros get() = listOf("蛋白质" to protein, "脂肪" to fat, "碳水" to carbs)
    fun macroText() = macros.joinToString(" · ") { (name, value) -> "$name ${value?.let { "$it g" } ?: "—"}" }
}

internal data class MenuDishEstimate(
    val name: String, val servings: String, val status: String, val amounts: NutritionAmounts,
    val missing: List<String>,
) {
    val servingLabel get() = if (servings.isBlank()) "份量未记录" else "$servings 份"
    val energyLabel get() = amounts.kcal?.let { if (status == "PARTIAL") "已知 $it kcal" else "$it kcal" } ?: "暂无法估算"
}

internal data class MenuEstimate(
    val status: String, val dishCount: Int, val unknownCount: Int, val amounts: NutritionAmounts,
    val missing: List<String>, val dishes: List<MenuDishEstimate>,
)

private fun JSONObject.amounts() = NutritionAmounts(
    numberText(str("kcal")).ifBlank { null }, numberText(str("proteinGrams")).ifBlank { null },
    numberText(str("fatGrams")).ifBlank { null }, numberText(str("carbsGrams")).ifBlank { null },
)

internal fun JSONObject.menuEstimate(): MenuEstimate {
    val dishes = list("dishes").map { dish ->
        MenuDishEstimate(dish.str("recipeName"), numberText(dish.str("servings")), dish.str("status"),
            dish.amounts(), dish.textList("missingIngredients"))
    }
    return MenuEstimate(str("status"), optInt("dishCount", dishes.size), optInt("unknownDishCount"),
        amounts(), textList("missingIngredients"), dishes)
}

/** The completed kitchen and the history detail both refer to the selected meal, regardless of photo records. */
@Composable
internal fun CompletedMenuNutrition(mealId: Long) {
    var menu by remember(mealId) { mutableStateOf<MenuEstimate?>(null) }
    var error by remember(mealId) { mutableStateOf<String?>(null) }
    var loading by remember(mealId) { mutableStateOf(true) }
    var retry by remember(mealId) { mutableIntStateOf(0) }
    LaunchedEffect(mealId, retry) {
        loading = true
        error = null
        try {
            menu = LocalApi.objectRequest("GET", "/meals/$mealId/nutrition").optJSONObject("menu")?.menuEstimate()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = if (e is ApiException && e.status == 404) "整桌营养暂时无法读取" else readableError(e)
        } finally {
            loading = false
        }
    }
    key(mealId) {
        when {
            loading -> Text("正在估算整桌营养…", color = FarmColors.Quiet, style = MaterialTheme.typography.bodySmall)
            error != null -> Notice(error.orEmpty()) { retry++ }
            else -> MenuNutritionCard(menu)
        }
    }
}

@Composable
internal fun MenuNutritionCard(menu: MenuEstimate?) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    FarmPanel(Modifier.fillMaxWidth().testTag("menu-nutrition"), padding = 14.dp) {
        Text("整桌营养", style = MaterialTheme.typography.titleLarge)
        if (menu == null || menu.dishCount == 0) {
            Text(if (menu == null) "当前服务尚未提供整桌估算" else "本餐还没有菜单菜品",
                style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
            return@FarmPanel
        }
        val partial = menu.status == "PARTIAL"
        Text("按这桌 ${menu.dishCount} 道菜的菜单份量估算", color = FarmColors.Quiet, style = MaterialTheme.typography.bodySmall)
        Text(menu.amounts.kcal?.let { if (partial) "已知合计 $it kcal" else "合计 $it kcal" } ?: "整桌热量暂无法估算",
            style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"), color = FarmColors.OliveDark)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            menu.amounts.macros.forEach { (label, amount) ->
                Column(Modifier.weight(1f)) {
                    Text(label, color = FarmColors.Quiet, style = MaterialTheme.typography.bodySmall)
                    Text(amount?.let { "$it g" } ?: "—", style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
                }
            }
        }
        if (menu.unknownCount > 0) Text("${menu.unknownCount} 道菜暂无法估算", color = FarmColors.Quiet, style = MaterialTheme.typography.bodySmall)
        if (menu.missing.isNotEmpty()) Text("整桌暂缺数据：${menu.missing.joinToString("、")}",
            color = FarmColors.Quiet, style = MaterialTheme.typography.bodySmall)
        if (menu.dishes.isNotEmpty()) {
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.align(Alignment.End)) {
                Text(if (expanded) "收起逐菜明细" else "查看逐菜明细")
            }
            if (expanded) menu.dishes.forEach { dish ->
                HorizontalDivider(color = FarmColors.Border)
                Text(dish.name, style = MaterialTheme.typography.titleMedium)
                Text("${dish.servingLabel} · ${dish.energyLabel}", style = MaterialTheme.typography.bodyMedium)
                if (dish.amounts.kcal != null) Text(dish.amounts.macroText(), style = MaterialTheme.typography.bodySmall)
                if (dish.missing.isNotEmpty()) Text("该菜暂缺：${dish.missing.joinToString("、")}", color = FarmColors.Quiet,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
