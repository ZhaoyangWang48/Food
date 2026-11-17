package com.yanxu.android.ui.meal

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.readableError
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode

/** Keeps menu actions in the recipe detail while preserving the caller's draft and scroll position. */
@Composable
fun RecipeReadDialog(id: Long, menuActions: (@Composable ColumnScope.() -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null, onClose: () -> Unit) {
    var recipe by remember(id) { mutableStateOf<JSONObject?>(null) }
    var categories by remember { mutableStateOf(emptyMap<Long, String>()) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var attempt by remember(id) { mutableIntStateOf(0) }
    LaunchedEffect(id, attempt) {
        try {
            recipe = LocalApi.objectRequest("GET", "/recipes/$id")
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = readableError(e)
        }
    }
    LaunchedEffect(Unit) {
        try {
            categories = LocalApi.arrayRequest("/ingredients").objects().associate { it.optLong("id") to it.str("category") }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The stored recipe still carries quantities, units and names.
        }
    }
    PersonPanel(recipe?.str("name") ?: "菜谱详情", onClose) {
        FarmPage(footer = if (recipe?.str("status") == "USABLE") footer else null) {
            error?.let { Notice(it) { attempt++ } }
            val current = recipe
            if (current == null && error == null) BusyState()
            if (current != null) {
                RecipeDetailsContent(current, categories, allowPortionPreview = menuActions == null, menuActions = menuActions)
            }
        }
    }
}

@Composable
fun RecipeDetailsContent(
    recipe: JSONObject,
    ingredientCategories: Map<Long, String> = emptyMap(),
    allowPortionPreview: Boolean = true,
    menuActions: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val id = recipe.optLong("id")
    val name = recipe.str("name").ifBlank { "未命名菜谱" }
    val steps = recipe.list("steps")
    val ingredients = recipe.list("ingredients")
    val base = recipe.str("servings").toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
    var portionsText by rememberSaveable(id, base?.toPlainString()) {
        mutableStateOf(base?.stripTrailingZeros()?.toPlainString().orEmpty())
    }
    val portions = portionsText.toBigDecimalOrNull()
    var showSteps by rememberSaveable(id) { mutableStateOf(false) }
    var seasoningsOpen by rememberSaveable(id) { mutableStateOf(false) }
    var sourceOpen by rememberSaveable(id) { mutableStateOf(false) }
    val totalSeconds = steps.sumOf { it.optLong("durationSeconds").coerceAtLeast(0) }
    val equipment = steps.map { it.str("equipmentType") }.filter(String::isNotBlank).distinct()
    val summary = listOfNotNull(
        if (totalSeconds > 0) "步骤用时约 ${(totalSeconds + 59) / 60} 分钟" else null,
        equipment.joinToString("、").ifBlank { null },
        recipe.str("category").ifBlank { null },
    ).joinToString(" · ")

    val titleWidth = rememberTextMeasurer().measure(AnnotatedString(name),
        style = MaterialTheme.typography.headlineMedium, softWrap = false, maxLines = 1).size.width
    val headerWidth = with(LocalDensity.current) { (LocalConfiguration.current.screenWidthDp - 120).dp.toPx() }
    RecipePhoto(name, Modifier.fillMaxWidth().height(if (showSteps) 118.dp else if (menuActions != null) 144.dp else 210.dp),
        recipe.str("assetKey"), trimTransparent = true)
    if (titleWidth > headerWidth) Text(name, Modifier.fillMaxWidth().testTag("recipe-detail-name"), style = MaterialTheme.typography.titleLarge)
    if (summary.isNotBlank()) Text(summary, style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
    menuActions?.let { FarmPanel(Modifier.fillMaxWidth(), content = it) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FarmChoice("食材", !showSteps, { showSteps = false }, Modifier.weight(1f))
        FarmChoice("做法", showSteps, { showSteps = true }, Modifier.weight(1f))
    }
    if (showSteps) {
        RecipeSteps(steps, id)
    } else {
        if (allowPortionPreview && portions != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("参考份数", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                FarmStepper(
                    "参考份数", portionsText,
                    if (portions > BigDecimal.ONE) ({ portionsText = (portions - BigDecimal.ONE).stripTrailingZeros().toPlainString() }) else null,
                    { portionsText = (portions + BigDecimal.ONE).stripTrailingZeros().toPlainString() },
                )
            }
        } else if (base != null) {
            Text("菜谱基准 ${base.stripTrailingZeros().toPlainString()} 份", style = MaterialTheme.typography.labelMedium, color = FarmColors.Quiet)
        }
        val seasoning = ingredients.filter { ingredientCategories[it.optLong("ingredientId")] == "调味料" }
        val main = ingredients.filterNot { ingredientCategories[it.optLong("ingredientId")] == "调味料" }
        if (ingredients.isEmpty()) Text("暂无食材用量", color = FarmColors.Quiet)
        if (main.isNotEmpty()) IngredientAmounts(main, base, portions)
        if (seasoning.isNotEmpty()) FarmExpandable("调味料", Glyph.Leaf, seasoningsOpen, { seasoningsOpen = !seasoningsOpen }, "${seasoning.size} 项") {
            IngredientAmounts(seasoning, base, portions)
        }
    }
    val sourceNote = recipe.str("sourceNote")
    val sampleNote = recipePhotoSampleNote(name)
    val credit = recipePhotoCredit(name)
    val source = recipePhotoSource(name)
    val uriHandler = LocalUriHandler.current
    if (sourceNote.isNotBlank() || sampleNote != null || credit != null || source != null) {
        FarmExpandable("菜谱与图片来源", Glyph.Info, sourceOpen, { sourceOpen = !sourceOpen }) {
            if (sourceNote.isNotBlank()) Text(sourceNote, color = FarmColors.Quiet)
            sampleNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet) }
            credit?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet) }
            source?.let { url -> TextButton(onClick = { runCatching { uriHandler.openUri(url) } }) { Text("图片来源与许可") } }
        }
    }
}

@Composable
private fun IngredientAmounts(ingredients: List<JSONObject>, base: BigDecimal?, portions: BigDecimal?) {
    ingredients.forEachIndexed { index, item ->
        if (index > 0) HorizontalDivider(color = FarmColors.Border)
        val quantity = item.str("quantity").toBigDecimalOrNull()
        val amount = when {
            quantity == null -> ""
            base == null || portions == null || base.compareTo(portions) == 0 -> quantity.stripTrailingZeros().toPlainString()
            else -> {
                val scaled = quantity.multiply(portions).divide(base, 3, RoundingMode.HALF_UP)
                if (scaled.signum() == 0 && quantity.signum() > 0) "< 0.001" else scaled.stripTrailingZeros().toPlainString()
            }
        }
        FarmIngredientLine(
            name = item.str("displayName").ifBlank { "食材" },
            assetKey = item.str("assetKey"),
            amount = listOf(amount, item.str("unit")).filter(String::isNotBlank).joinToString(" "),
            note = listOf(if (item.optBoolean("optionalItem")) {
                if (item.optBoolean("usedInRecipe", true)) "可选，本版本使用" else "可选，本版本不使用"
            } else "", item.str("specification")).filter(String::isNotBlank).joinToString(" · "),
        )
    }
}

@Composable
private fun RecipeSteps(steps: List<JSONObject>, recipeId: Long) {
    var expanded by rememberSaveable(recipeId) { mutableStateOf(steps.firstOrNull()?.optInt("stepOrder") ?: 0) }
    if (steps.isEmpty()) Text("暂无制作步骤", color = FarmColors.Quiet)
    steps.forEach { step ->
        val order = step.optInt("stepOrder")
        key(order) {
            var more by rememberSaveable(recipeId, order) { mutableStateOf(false) }
            val active = step.optBoolean("activeCook")
            val title = step.str("shortTitle").ifBlank { if (active) "操作" else "等待与检查" }
            val meta = listOf(
                if (active) "动手操作" else "等待",
                step.optLong("durationSeconds").takeIf { it > 0 }?.let(::clockText).orEmpty(),
                step.str("equipmentType"), step.str("heatLevel"),
            ).filter(String::isNotBlank).joinToString(" · ")
            FarmPanel(Modifier.fillMaxWidth(), padding = 8.dp) {
                FarmExpandable("$order · $title", if (active) Glyph.Chef else Glyph.Clock, expanded == order, {
                    expanded = if (expanded == order) 0 else order
                }, meta) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        RecipeStepArtwork(step, Modifier.size(112.dp))
                        Text(step.str("instructionText"), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    }
                    step.str("completionCriteria").takeIf(String::isNotBlank)?.let {
                        Text("完成判断 · $it", style = MaterialTheme.typography.bodyLarge)
                    }
                    step.str("safetyNote").takeIf(String::isNotBlank)?.let { Text("安全检查 · $it", style = MaterialTheme.typography.bodyMedium) }
                    val details = listOf(
                        "technique" to "关键技巧",
                        "troubleshooting" to "补救方法", "reminderNote" to "检查提醒",
                    )
                    if (details.any { step.str(it.first).isNotBlank() }) {
                        FarmExpandable("技巧与提醒", Glyph.Info, more, { more = !more }) {
                            details.forEach { (field, label) ->
                                step.str(field).takeIf(String::isNotBlank)?.let { detail ->
                                    Text("$label · $detail", style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RecipeStepArtwork(step: JSONObject, modifier: Modifier = Modifier) {
    val title = step.str("shortTitle").ifBlank { step.str("instructionText").substringBefore('。') }
    val art = when {
        !step.optBoolean("activeCook", true) -> Art.WaitTools
        listOf("切", "剁").any(title::contains) -> Art.CutTools
        listOf("洗", "淘").any(title::contains) -> Art.WashTools
        listOf("拌", "腌", "打散", "备料", "搅").any(title::contains) -> Art.PrepareTools
        "炸" in title -> Art.FryTools
        "煎" in title -> Art.PanTools
        "炒" in title -> Art.WokTools
        "烤" in title || step.str("equipmentType") == "烤箱" -> Art.OvenTools
        "蒸" in title || step.str("equipmentType") == "蒸锅" -> Art.SteamTools
        listOf("炖", "煮", "焯").any(title::contains) -> Art.BoilTools
        listOf("装盘", "上菜").any(title::contains) -> Art.Cloche
        else -> null
    }
    if (art != null) Artwork(art, modifier)
    else Box(modifier, contentAlignment = Alignment.Center) { AppIcon(Glyph.List, Modifier.fillMaxSize().padding(18.dp), FarmColors.Quiet) }
}
