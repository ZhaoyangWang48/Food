package com.yanxu.android.ui.catalog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import com.yanxu.android.ui.meal.RecipeCover
import com.yanxu.android.ui.meal.RecipeDetailsContent
import com.yanxu.android.ui.meal.RecipeReadDialog
import com.yanxu.android.ui.meal.RecipeStepArtwork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private val recipeSections = listOf("基础", "食材", "步骤", "核对")
private val stepEquipment = listOf(
    "" to "不占用厨具", "炒锅" to "炒锅与灶眼", "蒸锅" to "蒸锅与灶眼",
    "灶台" to "灶眼", "电饭煲" to "电饭煲", "烤箱" to "烤箱",
)

@Composable
fun RecipeLibrary(vm: FoodViewModel, onManage: (() -> Unit)? = null,
    onNavigateMeal: (Long) -> Unit = {}, onCreateMeal: () -> Unit = {}) {
    val reportDirty = LocalEditorDirty.current
    val registerSave = LocalEditorSave.current
    var draftJson by rememberSaveable { mutableStateOf<String?>(null) }
    var modified by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    var scopeName by rememberSaveable { mutableStateOf(RecipeScope.FEATURED.name) }
    val scope = RecipeScope.valueOf(scopeName)
    var section by rememberSaveable { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    var recipes by remember(scope) { mutableStateOf(emptyList<JSONObject>()) }
    var ingredients by remember { mutableStateOf(emptyList<JSONObject>()) }
    var loading by remember(scope) { mutableStateOf(true) }
    var catalogError by remember(scope) { mutableStateOf<String?>(null) }
    var ingredientError by remember { mutableStateOf<String?>(null) }
    var detailId by rememberSaveable { mutableStateOf<Long?>(null) }
    var detailCanAdd by rememberSaveable { mutableStateOf(false) }
    var addRecipeId by rememberSaveable { mutableStateOf<Long?>(null) }
    var archive by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var history by rememberSaveable { mutableStateOf(false) }
    var actionsOpen by rememberSaveable { mutableStateOf(false) }
    val record = remember(draftJson) { draftJson?.let(::JSONObject) }
    val id = record?.optLong("id")?.takeIf { it > 0 }
    val editable = record?.str("status") == "DRAFT"
    val listScroll = rememberLazyListState()
    val editorScroll = rememberScrollState()

    fun dirty(value: Boolean) {
        modified = value
        reportDirty(value)
    }

    fun edit(update: (JSONObject) -> Unit) {
        if (vm.state.submitting) return
        val copy = JSONObject(requireNotNull(draftJson))
        update(copy)
        draftJson = copy.toString()
        dirty(true)
    }

    fun selectRecord(recipe: JSONObject?) {
        draftJson = recipe?.toString()
        section = 0
        actionsOpen = false
        if (recipe == null) refresh++
        vm.clearReceipt()
        dirty(false)
    }

    fun save() {
        val original = draftJson ?: return
        vm.action("草稿已保存", onSuccess = { dirty(false); refresh++ }) {
            val body = recipeSaveBody(original)
            val recordId = body.optLong("id").takeIf { it > 0 }
            val result = if (recordId == null) LocalApi.objectRequest("POST", "/recipes", body)
                else LocalApi.objectRequest("PUT", "/recipes/$recordId", body.put("expectedVersion", body.getLong("version")))
            draftJson = result.toString()
        }
    }

    LaunchedEffect(modified, onManage == null) { if (onManage == null) reportDirty(modified) }
    val latestSave by rememberUpdatedState { save() }
    DisposableEffect(registerSave, editable) {
        if (editable) registerSave { latestSave() }
        onDispose { if (editable) registerSave(null) }
    }
    LaunchedEffect(scope, refresh) {
        loading = true
        catalogError = null
        try {
            recipes = LocalApi.arrayRequest(scope.catalogPath).objects()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            catalogError = readableError(e)
        } finally {
            loading = false
        }
    }
    LaunchedEffect(refresh, onManage == null) {
        if (onManage != null) return@LaunchedEffect
        ingredientError = null
        try {
            ingredients = loadPublishedFoodCatalog().filter { it.str("type") == "INGREDIENT" && it.optLong("ingredientId") > 0 }
                .map { item -> JSONObject(item.toString()).put("id", item.getLong("ingredientId")) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ingredientError = readableError(e)
        }
    }
    LaunchedEffect(section, record != null) { if (record != null) editorScroll.scrollTo(0) }

    if (record == null) {
        val managing = onManage == null
        val visible = remember(recipes, search, managing) {
            val query = search.trim()
            recipes.filter { recipe ->
                (managing || recipe.str("status") == "USABLE") &&
                    listOf(recipe.str("name"), recipe.str("cuisine")).any { it.contains(query, ignoreCase = true) }
            }
        }
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Segments(RecipeScope.entries.map { it.label }, scope.ordinal, { index ->
                    val choice = RecipeScope.entries[index]
                    if (choice != scope) {
                        scopeName = choice.name
                        listScroll.requestScrollToItem(0)
                    }
                })
                CatalogSearchField("搜索菜名", search, { value ->
                    search = value
                    listScroll.requestScrollToItem(0)
                })
            }
            BoxWithConstraints(Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth()) {
                val columns = if (LocalDensity.current.fontScale > 1.7f && maxWidth < 392.dp) 1 else 2
                val rows = remember(visible, columns) { visible.chunked(columns) }
                LazyColumn(Modifier.fillMaxSize().testTag("recipe-library-list"), state = listScroll,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    catalogError?.let { message -> item { Notice(message) { refresh++ } } }
                    if (loading) item { BusyState() }
                    if (!loading && catalogError == null && visible.isEmpty()) item { Text("当前范围没有匹配菜谱", color = FarmColors.Quiet) }
                    items(rows, key = { row -> row.first().getLong("id") }) { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { recipe ->
                                val recipeId = recipe.getLong("id")
                                key(recipeId) {
                                    RecipeGridCard(recipe, managing, loading, Modifier.weight(1f).testTag("recipe-card-$recipeId")) {
                                        if (managing) {
                                            selectRecord(recipe)
                                        } else {
                                            detailCanAdd = true
                                            detailId = recipeId
                                        }
                                    }
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            HorizontalDivider(color = FarmColors.Border)
            Box(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                if (onManage == null) FarmButton("新建菜谱草稿", { selectRecord(newRecipe()) }, icon = Glyph.Plus)
                else FarmButton("管理菜谱", onManage, primary = false, icon = Glyph.Book)
            }
        }
    } else {
        FarmPage(
            state = editorScroll,
            footer = if (editable) {
                {
                    when {
                        section < recipeSections.lastIndex -> FarmButton(
                            "下一步 · ${recipeSections[section + 1]}", { section++ }, enabled = !vm.state.submitting,
                        )
                        modified || id == null -> FarmButton("保存菜谱草稿", ::save, busy = vm.state.submitting)
                        else -> FarmButton("发布已保存的菜谱", {
                            vm.action("菜谱已发布", onSuccess = { dirty(false); refresh++ }) {
                                draftJson = LocalApi.objectRequest("POST", "/recipes/$id/publish").toString()
                            }
                        }, busy = vm.state.submitting)
                    }
                }
            } else if (record.str("status") == "USABLE") ({ FarmButton("加入本餐", { addRecipeId = id }, icon = Glyph.Plus) }) else null,
        ) {
            FarmRow("返回菜谱列表", Glyph.Back, { if (modified) discard = true else if (!vm.state.submitting) selectRecord(null) })
            Text(record.str("name").ifBlank { "新建菜谱" }, style = MaterialTheme.typography.headlineMedium)
            id?.let { Text(recipeStatus(record), color = FarmColors.Quiet) }
            vm.state.error?.let { Notice(it) }
            if (editable) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    recipeSections.forEachIndexed { index, label ->
                        FarmChoice(label, section == index, { section = index }, Modifier.weight(1f))
                    }
                }
                when (section) {
                    0 -> RecipeBasics(record, !vm.state.submitting) { key, value -> edit { it.put(key, value) } }
                    1 -> {
                        ingredientError?.let { Notice(it) { refresh++ } }
                        RecipeIngredientsEditor(record, ingredients, ::edit)
                    }
                    2 -> RecipeStepsEditor(record, ::edit)
                    3 -> RecipeReview(record, modified || id == null) { section = it }
                }
            } else {
                RecipeDetailsContent(record, ingredients.associate { it.getLong("id") to it.str("category") })
            }
            if (id != null) FarmExpandable("菜谱管理", Glyph.Book, actionsOpen, { actionsOpen = !actionsOpen }) {
                FarmRow("查看修改记录", Glyph.Clock, { history = true })
                if (!editable) FarmRow("复制为草稿", Glyph.Plus, {
                    vm.action("菜谱草稿已创建", onSuccess = { section = 0; actionsOpen = false; refresh++ }) {
                        draftJson = LocalApi.objectRequest("POST", "/recipes/$id/versions").toString()
                    }
                }, "从这份菜谱开始编辑")
                if (editable && modified && section != recipeSections.lastIndex) FarmRow("保存菜谱草稿", Glyph.Check, ::save)
                if (record.str("status") != "ARCHIVED") FarmRow("归档菜谱", Glyph.Box, { archive = true })
            }
        }
    }

    detailId?.let { selected -> RecipeReadDialog(selected,
        footer = if (detailCanAdd) ({ FarmButton("加入本餐", { addRecipeId = selected }, icon = Glyph.Plus) }) else null,
    ) { detailId = null } }
    addRecipeId?.let { selected -> RecipeMealPicker(selected, vm,
        onClose = { addRecipeId = null },
        onNavigateMeal = { mealId -> addRecipeId = null; detailId = null; onNavigateMeal(mealId) },
        onCreateMeal = { addRecipeId = null; detailId = null; onCreateMeal() }) }
    if (history && id != null) RecipeHistoryPanel(id, { history = false }) { selected ->
        history = false
        detailCanAdd = false
        detailId = selected
    }
    if (discard) ConfirmDialog("返回菜谱列表？", "未保存的编辑将丢弃，已保存的草稿会保留", "返回列表",
        onDismiss = { discard = false }, onConfirm = { discard = false; selectRecord(null) })
    if (archive && id != null) ConfirmDialog(
        "归档这份菜谱？",
        if (modified) "归档后不能加入新菜单，未保存的编辑将丢弃。旧聚餐仍可查看这份菜谱" else "归档后不能加入新菜单。旧聚餐仍可查看这份菜谱",
        "归档菜谱", vm.state.submitting, { archive = false }, {
            vm.action("菜谱已归档", onSuccess = { archive = false; selectRecord(null) }) {
                LocalApi.objectRequest("DELETE", "/recipes/$id")
            }
        }, error = vm.state.error,
    )
}

@Composable
private fun RecipeGridCard(
    recipe: JSONObject,
    managing: Boolean,
    loading: Boolean,
    modifier: Modifier,
    onOpen: () -> Unit,
) {
    val name = recipe.str("name").ifBlank { "未命名菜谱" }
    val subtitle = if (managing) recipeStatus(recipe) else recipe.str("category")
    FarmPanel(modifier.clickable(enabled = !loading, role = Role.Button, onClick = onOpen), padding = 6.dp) {
        RecipeCover(name, recipe.str("assetKey"), Modifier.fillMaxWidth().height(112.dp), decorative = true)
        Text(
            name, Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
            minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Text(
            subtitle, Modifier.fillMaxWidth().padding(bottom = 3.dp),
            style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet, textAlign = TextAlign.Center,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RecipeBasics(recipe: JSONObject, enabled: Boolean, onChange: (String, String) -> Unit) {
    var more by rememberSaveable(recipe.optLong("id")) { mutableStateOf(false) }
    RecipeCover(recipe.str("name"), recipe.str("assetKey"), Modifier.fillMaxWidth().height(150.dp))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf("name" to "菜名", "category" to "分类").forEach { (key, label) ->
            InputField(label, recipe.str(key), { onChange(key, it) }, enabled = enabled)
        }
        InputField("基准份量（份）", recipe.str("servings"), { onChange("servings", it) }, numeric = true, enabled = enabled)
        FarmExpandable("菜系、口味与来源", Glyph.List, more, { more = !more }) {
            listOf("cuisine" to "菜系", "difficulty" to "难度").forEach { (key, label) -> InputField(label, recipe.str(key), { onChange(key, it) }, enabled = enabled) }
            val tags = if (recipe.opt("flavorTags") is JSONArray) recipe.textList("flavorTags").joinToString("、") else recipe.str("flavorTags")
            InputField("口味标签（逗号或顿号分隔）", tags, { onChange("flavorTags", it) }, enabled = enabled)
            InputField("来源说明", recipe.str("sourceNote"), { onChange("sourceNote", it) }, multiline = true, enabled = enabled)
        }
    }
}

@Composable
internal fun RecipeIngredientsEditor(recipe: JSONObject, ingredients: List<JSONObject>, edit: ((JSONObject) -> Unit) -> Unit) {
    val rows = recipe.list("ingredients")
    var open by rememberSaveable(recipe.optLong("id")) { mutableIntStateOf(-1) }
    var picker by rememberSaveable { mutableIntStateOf(-1) }
    Text("菜谱用量", style = MaterialTheme.typography.titleLarge)
    Text("按 ${recipe.str("servings")} 份填写实际用量和单位", color = FarmColors.Quiet)
    rows.forEachIndexed { index, row ->
        val name = row.str("displayName").ifBlank { "食材 ${index + 1}" }
        fun set(field: String, value: Any) = edit { it.getJSONArray("ingredients").getJSONObject(index).put(field, value) }
        FarmExpandable(name, Glyph.Basket, open == index, { open = if (open == index) -1 else index },
            listOf(row.str("quantity"), row.str("unit")).joinToString(" ").trim().ifBlank { null },
        ) {
            val art = ingredients.firstOrNull { it.optLong("id") == row.optLong("ingredientId") }?.str("assetKey")
            FarmIngredientArt(art, name, Modifier.fillMaxWidth().height(104.dp))
            FarmRow("选择标准食材", Glyph.Search, { picker = index },
                ingredients.firstOrNull { it.getLong("id") == row.optLong("ingredientId") }?.str("name"))
            val standard = ingredients.firstOrNull { it.optLong("id") == row.optLong("ingredientId") }
            if (standard == null) Notice("此食材尚未关联标准食材，请在审核发布后重新选择")
            else if (row.str("displayName") != standard.str("name") && row.str("displayName") !in standard.textList("aliases"))
                Notice("原有名称与标准食材不一致，请重新选择后再发布")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) { InputField("数量", row.str("quantity"), { set("quantity", it) }, numeric = true) }
                Column(Modifier.weight(1f)) { InputField("单位", row.str("unit"), { set("unit", it) }) }
            }
            InputField("规格或处理状态", row.str("specification"), { set("specification", it) })
            CheckRow("可选食材", row.optBoolean("optionalItem"), { checked ->
                edit { item -> item.getJSONArray("ingredients").getJSONObject(index).apply {
                    put("optionalItem", checked)
                    if (!checked) put("usedInRecipe", true)
                } }
            })
            if (row.optBoolean("optionalItem")) {
                CheckRow("用于这道菜", row.optBoolean("usedInRecipe", true), { set("usedInRecipe", it) })
                Text("保存后，不使用的食材不会计入核对和采购", color = FarmColors.Quiet)
            }
            TextButton(onClick = {
                edit { it.put("ingredients", JSONArray(rows.filterIndexed { i, _ -> i != index })) }
                open = -1
            }) { Text("删除食材行") }
        }
    }
    FarmButton("添加食材", {
        edit { it.getJSONArray("ingredients").put(JSONObject().put("quantity", "1")) }
        open = rows.size
        if (ingredients.isNotEmpty()) picker = rows.size
    }, primary = false, icon = Glyph.Plus)
    if (picker in rows.indices) IngredientSearchPanel(ingredients, { picker = -1 }, onPending = { name ->
        edit {
            it.getJSONArray("ingredients").getJSONObject(picker).put("ingredientId", JSONObject.NULL).put("displayName", name)
        }
        picker = -1
    }) { ingredient ->
        edit {
            val selected = it.getJSONArray("ingredients").getJSONObject(picker)
            selected.put("ingredientId", ingredient.getLong("id"))
                .put("displayName", ingredient.str("name")).put("unit", ingredient.str("baseUnit"))
        }
        picker = -1
    }
}

@Composable
private fun RecipeStepsEditor(recipe: JSONObject, edit: ((JSONObject) -> Unit) -> Unit) {
    val steps = recipe.list("steps")
    var open by rememberSaveable(recipe.optLong("id")) { mutableIntStateOf(0) }
    var advanced by rememberSaveable(open) { mutableStateOf(false) }
    Text("烹饪步骤", style = MaterialTheme.typography.titleLarge)
    steps.forEachIndexed { index, row ->
        fun set(field: String, value: Any) = edit { it.getJSONArray("steps").getJSONObject(index).put(field, value) }
        val title = row.str("shortTitle").ifBlank { row.str("instructionText").lineSequence().first().take(24) }
        FarmExpandable("${index + 1}. ${title.ifBlank { "新步骤" }}", Glyph.Chef, open == index, { open = if (open == index) -1 else index },
            listOfNotNull(row.str("durationSeconds").takeIf(String::isNotBlank)?.let { "$it 秒" }, row.str("equipmentType").ifBlank { null }).joinToString(" · "),
        ) {
            RecipeStepArtwork(row, Modifier.size(112.dp).align(Alignment.CenterHorizontally))
            InputField("步骤短标题", row.str("shortTitle"), { set("shortTitle", it) })
            InputField("操作说明", row.str("instructionText"), { set("instructionText", it) }, multiline = true)
            InputField("完成判断", row.str("completionCriteria"), { set("completionCriteria", it) }, multiline = true)
            InputField("预计时长（秒）", row.str("durationSeconds"), { set("durationSeconds", it) }, numeric = true)
            InputField("火候", row.str("heatLevel"), { set("heatLevel", it) })
            ChoiceField("占用厨具", row.str("equipmentType"), stepEquipment) { set("equipmentType", it) }
            CheckRow("持续占用做饭者", row.optBoolean("activeCook", true), { set("activeCook", it) })
            FarmExpandable("依赖、技巧与安全", Glyph.Info, advanced, { advanced = !advanced }) {
                val selected = stepDependencies(row)
                steps.take(index).forEachIndexed { previous, step ->
                    val order = step.optInt("stepOrder", previous + 1)
                    val label = step.str("shortTitle").ifBlank { "步骤 $order" }
                    CheckRow("先完成 $label", order in selected, { checked ->
                        set("dependsOnOrders", JSONArray(if (checked) selected + order else selected - order))
                    })
                }
                listOf("technique" to "关键技巧", "troubleshooting" to "常见错误与补救",
                    "safetyNote" to "安全检查", "continuousGroup" to "连续操作组", "reminderNote" to "提醒或检查点",
                ).forEach { (key, label) -> InputField(label, row.str(key), { set(key, it) }, multiline = key != "continuousGroup") }
                InputField("最短时长（秒，可留空）", row.str("minDurationSeconds"), { set("minDurationSeconds", it) }, numeric = true)
                InputField("最长时长（秒，可留空）", row.str("maxDurationSeconds"), { set("maxDurationSeconds", it) }, numeric = true)
            }
            TextButton(onClick = {
                edit { it.put("steps", stepsWithout(steps, index)) }
                open = -1
            }) { Text("删除步骤") }
        }
    }
    FarmButton("添加步骤", {
        edit {
            it.getJSONArray("steps").put(JSONObject().put("stepOrder", steps.size + 1)
                .put("durationSeconds", "60").put("activeCook", true).put("dependsOnOrders", JSONArray()))
        }
        open = steps.size
    }, primary = false, icon = Glyph.Plus)
}

@Composable
private fun RecipeReview(recipe: JSONObject, needsSave: Boolean, onSection: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RecipePhoto(recipe.str("name"), Modifier.weight(1f).height(160.dp), recipe.str("assetKey"), trimTransparent = true)
        Text("${recipe.str("name")} · ${recipe.str("servings")} 份", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
    }
    FarmPanel(Modifier.fillMaxWidth()) {
        FarmRow("基本信息", Glyph.Book, { onSection(0) }, listOf(recipe.str("category"), recipe.str("cuisine"), "${recipe.str("servings")} 份").joinToString(" · "))
        FarmRow("食材清单", Glyph.Basket, { onSection(1) }, "${recipe.list("ingredients").size} 项食材")
        FarmRow("烹饪步骤", Glyph.Chef, { onSection(2) }, "${recipe.list("steps").size} 个步骤")
    }
    Text(if (needsSave) "核对食材用量、步骤时长和依赖关系，再保存草稿"
    else "发布后可复制成草稿再修改，已安排的菜单保留原菜谱", color = FarmColors.Quiet)
}

@Composable
private fun RecipeHistoryPanel(id: Long, onClose: () -> Unit, onRead: (Long) -> Unit) {
    var rows by remember(id) { mutableStateOf<List<JSONObject>?>(null) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var attempt by remember(id) { mutableIntStateOf(0) }
    LaunchedEffect(id, attempt) {
        error = null
        try {
            rows = LocalApi.arrayRequest("/recipes/$id/versions").objects()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = readableError(e)
        }
    }
    PersonPanel("菜谱修改记录", onClose) {
        FarmPage {
            error?.let { Notice(it) { attempt++ } }
            if (rows == null && error == null) BusyState()
            rows.orEmpty().forEachIndexed { index, revision ->
                val revisionId = revision.getLong("id")
                val note = when {
                    revisionId == id -> "正在查看"
                    index == 0 -> "最近创建"
                    else -> null
                }
                FarmRow(revision.str("name"), Glyph.Book, { onRead(revisionId) },
                    listOfNotNull(recipeStatus(revision), note).joinToString(" · "))
            }
        }
    }
}

@Composable
internal fun IngredientSearchPanel(ingredients: List<JSONObject>, onClose: () -> Unit, onPending: (String) -> Unit,
    requestMissing: suspend (String) -> Unit = { name -> LocalApi.objectRequest("POST", "/food-catalog/requests", JSONObject().put("name", name).put("note", "菜谱食材待补充")); Unit },
    onSelect: (JSONObject) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    PersonPanel("选择标准食材", onClose) {
        FarmPage {
            InputField("搜索名称或别名", query, { query = it })
            val visible = ingredients.filter { ingredientMatches(it, query) }
            if (visible.isEmpty()) {
                Text("暂无匹配食材", color = FarmColors.Quiet)
                if (query.isNotBlank()) FarmButton("申请补充并保留待核对", { confirm = true }, primary = false, busy = busy)
            }
            error?.let { Notice(it) }
            visible.forEach { ingredient ->
                FarmIngredientLine(ingredient.str("name"), ingredient.str("assetKey"), ingredient.str("baseUnit"),
                    ingredient.str("category"), Modifier.clickable(role = Role.Button) { onSelect(ingredient) })
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { if (!busy) confirm = false }, title = { Text("保留为待核对食材？") },
        text = { Text("会提交补充申请，并将本行改为待核对；审核后需要重新选择标准食材才能发布菜谱") },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            val name = query.trim()
            if (name.isEmpty() || name.length > 120 || '|' in name) { error = "食材名称不正确，请修改后重试"; confirm = false }
            else scope.launch {
                busy = true; error = null
                try {
                    requestMissing(name)
                    confirm = false; onPending(name)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = readableError(e); confirm = false }
                finally { busy = false }
            }
        }) { Text("确认申请") } }, dismissButton = { TextButton(enabled = !busy, onClick = { confirm = false }) { Text("返回") } }, containerColor = FarmColors.Surface)
}

internal fun ingredientMatches(item: JSONObject, query: String): Boolean =
    (listOf(item.str("name")) + item.textList("aliases")).any { it.contains(query.trim(), ignoreCase = true) }

private fun recipeStatus(recipe: JSONObject) = when (recipe.str("status")) {
    "DRAFT" -> "草稿"
    "USABLE" -> "已发布"
    "ARCHIVED" -> "已归档"
    else -> ""
}

private fun newRecipe() = JSONObject().put("name", "").put("category", "热菜").put("cuisine", "家常菜")
    .put("difficulty", "初级").put("servings", "1").put("status", "DRAFT").put("ingredients", JSONArray()).put("steps", JSONArray())

private fun stepDependencies(row: JSONObject): List<Int> {
    val values = row.optJSONArray("dependsOnOrders") ?: return emptyList()
    return (0 until values.length()).map(values::getInt)
}

private fun stepsWithout(steps: List<JSONObject>, removed: Int): JSONArray {
    val removedOrder = steps[removed].optInt("stepOrder", removed + 1)
    val retained = steps.filterIndexed { i, _ -> i != removed }
    val newOrder = retained.mapIndexed { i, item -> item.optInt("stepOrder", i + 1) to i + 1 }.toMap()
    return JSONArray(retained.mapIndexed { i, item ->
        JSONObject(item.toString()).put("stepOrder", i + 1).put("dependsOnOrders", JSONArray(
            stepDependencies(item).filter { it != removedOrder }.mapNotNull(newOrder::get),
        ))
    })
}

private fun recipeSaveBody(serialized: String): JSONObject {
    val body = JSONObject(serialized)
    require(body.str("name").isNotBlank()) { "请填写菜名" }
    body.put("servings", positiveNumber(body.str("servings"), "基准份量"))
    if (body.opt("flavorTags") !is JSONArray) body.put("flavorTags", JSONArray(
        body.str("flavorTags").split(',', '，', '、').map(String::trim).filter(String::isNotBlank),
    ))
    body.list("ingredients").forEach { ingredient ->
        require(ingredient.str("displayName").isNotBlank() && ingredient.str("unit").isNotBlank()) { "请填写食材名称和单位" }
        ingredient.put("quantity", positiveNumber(ingredient.str("quantity"), "食材数量"))
    }
    body.list("steps").forEachIndexed { index, step ->
        require(step.str("instructionText").isNotBlank()) { "请填写第 ${index + 1} 步的操作说明" }
        fun duration(key: String): Int = step.str(key).toIntOrNull()?.takeIf { it > 0 }
            ?: throw IllegalArgumentException("第 ${index + 1} 步的时长须为正整数")
        step.put("durationSeconds", duration("durationSeconds"))
        listOf("minDurationSeconds", "maxDurationSeconds").forEach { key ->
            step.put(key, if (step.str(key).isBlank()) JSONObject.NULL else duration(key))
        }
        listOf("equipmentType", "continuousGroup", "reminderNote").forEach { key ->
            if (step.str(key).isBlank()) step.put(key, JSONObject.NULL)
        }
    }
    return body
}
