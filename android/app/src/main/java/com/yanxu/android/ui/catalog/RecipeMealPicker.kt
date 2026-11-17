package com.yanxu.android.ui.catalog

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.FoodViewModel
import com.yanxu.android.ui.main.readableError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

/** Adding from the library edits the server draft only. Final adoption stays in the menu. */
@Composable
internal fun RecipeMealPicker(recipeId: Long, vm: FoodViewModel, onClose: () -> Unit,
    onNavigateMeal: (Long) -> Unit, onCreateMeal: () -> Unit) {
    val scope = rememberCoroutineScope()
    var meals by remember { mutableStateOf<List<MealData>?>(null) }
    var selectedId by rememberSaveable(recipeId) { mutableStateOf<Long?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var pendingPath by rememberSaveable(recipeId) { mutableStateOf("") }
    var pendingBody by rememberSaveable(recipeId) { mutableStateOf("") }
    LaunchedEffect(refresh) {
        error = null
        try {
            val current = vm.state.meal?.id
            meals = vm.repository.meals().filter { it.canEditArrangement() }
                .sortedBy { if (it.id == current) 0 else 1 }
            if (selectedId == null) selectedId = meals?.firstOrNull { it.id == current }?.id
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = readableError(e) }
    }
    suspend fun post(path: String, body: JSONObject): JSONObject {
        pendingPath = path
        pendingBody = body.toString()
        return try {
            LocalApi.objectRequest("POST", path, body).also { pendingPath = ""; pendingBody = "" }
        } catch (e: ApiException) {
            if (e.status in 400..499 && e.status != 408) { pendingPath = ""; pendingBody = "" }
            throw e
        }
    }
    fun add() {
        val mealId = selectedId ?: return
        if (busy) return
        busy = true; error = null
        scope.launch {
            try {
                if (pendingBody.isNotBlank()) post(pendingPath, JSONObject(pendingBody))
                val root = "/meals/$mealId/menu-sessions"
                val (meal, recipe, latest) = coroutineScope {
                    val mealRead = async { vm.repository.meal(mealId) }
                    val recipeRead = async { LocalApi.objectRequest("GET", "/recipes/$recipeId") }
                    val sessionRead = async {
                        try { LocalApi.objectRequest("GET", "$root/latest") }
                        catch (e: ApiException) { if (e.status == 404) null else throw e }
                    }
                    Triple(mealRead.await(), recipeRead.await(), sessionRead.await())
                }
                require(meal.canEditArrangement()) { "这顿聚餐已不能改菜单，请返回选择其他聚餐。" }
                require(recipe.str("status") == "USABLE") { "这份菜谱当前不能加入菜单，请选择已发布版本。" }
                var session = latest
                if (session == null || session.str("stage") == "APPLIED") {
                    session = post(root, JSONObject(newMenuSessionFields(UUID.randomUUID().toString(), meal.version)))
                }
                var draft = requireNotNull(session)
                require(draft.getLong("mealVersion") == meal.version) { "本餐条件已变化，请先进入菜单同步条件，再加入菜谱。" }
                require(draft.str("runStatus") != "RUNNING") { "这顿聚餐正在生成菜单，请稍后再加入。" }
                suspend fun turn(action: String, extra: JSONObject = JSONObject()) {
                    val body = JSONObject().put("operationKey", UUID.randomUUID().toString())
                        .put("expectedSessionVersion", draft.getLong("version")).put("action", action)
                    extra.keys().forEach { body.put(it, extra.get(it)) }
                    draft = post("$root/${draft.getLong("id")}/turns", body)
                }
                // Never call ANSWER on ANCHORS: doing so would regenerate the selected dishes.
                while (draft.str("stage") in setOf("SCENE", "CONSTRAINTS")) turn("ANSWER")
                if (draft.list("items").none { it.optLong("recipeId") == recipeId }) {
                    if (draft.str("stage") == "REVIEW") turn("BACK")
                    require(draft.str("stage") in setOf("ANCHORS", "REFINE")) { "请先在菜单页核对这顿聚餐的草稿。" }
                    if (draft.str("recipeScope") != "ALL" && draft.list("candidates").none { it.optLong("recipeId") == recipeId }) {
                        turn("SET_RECIPE_SCOPE", JSONObject().put("recipeScope", "ALL"))
                    }
                    turn("SELECT_ANCHOR", JSONObject().put("recipeId", recipeId).put("locked", false))
                }
                vm.refresh()
                onNavigateMeal(mealId)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = readableError(e) }
            finally { busy = false }
        }
    }
    val selected = meals?.firstOrNull { it.id == selectedId }
    PersonPanel("加入哪顿聚餐", { if (!busy) onClose() }) {
        FarmPage(footer = if (selected != null) ({ FarmButton(
            if (pendingBody.isBlank()) "加入菜单草稿" else "核对并继续加入", ::add, busy = busy, icon = Glyph.Plus,
        ) }) else null) {
            error?.let { Notice(it) { if (!busy) refresh++ } }
            if (meals == null && error == null) BusyState()
            if (selected != null) {
                Text(selected.title, style = MaterialTheme.typography.titleLarge)
                Text("先加入草稿，确认整桌菜单后再采用。", color = FarmColors.Quiet)
            }
            meals.orEmpty().forEach { meal -> key(meal.id) {
                FarmChoice(meal.title, selectedId == meal.id, {
                    if (!busy && pendingBody.isBlank()) selectedId = meal.id
                }, Modifier.fillMaxWidth())
                Text("${displayTime(meal.serveAt)} · ${meal.participants.size} 人", color = FarmColors.Quiet)
            } }
            if (meals?.isEmpty() == true) Text("还没有可以调整菜单的聚餐", style = MaterialTheme.typography.titleLarge)
            HorizontalDivider(color = FarmColors.Border)
            FarmButton("新建聚餐", onCreateMeal, primary = false, enabled = !busy && pendingBody.isBlank(), icon = Glyph.Plus)
            Text("创建后从菜谱加入。", style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
            if (error != null && selected != null && pendingBody.isBlank()) {
                FarmRow("前往本餐菜单核对", Glyph.List, { onNavigateMeal(selected.id) })
            }
        }
    }
}
