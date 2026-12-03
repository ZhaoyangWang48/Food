package com.yanxu.android.ui.main

import android.app.Application
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.acceptanceEvidence
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.theme.useWarmSystemBars
import com.yanxu.android.ui.records.PhotoScreen
import com.yanxu.android.ui.components.FarmHeader
import com.yanxu.android.ui.components.farmScreenInsets
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.*

class ResumePhotoUiTest{
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private val store=ViewModelStore()
    @After fun close() {
        ui.runOnUiThread { store.clear() }
        if (ApiEndpoint.restBaseUrl == "http://127.0.0.1:8089/api/v1") {
            LocalApi.setAccountSession(null)
            ApiEndpoint.setAccountScope(null)
        }
    }

    private fun preparePhotoPage(app: Application) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        if (Build.VERSION.SDK_INT >= 37) {
            automation.executeShellCommand("pm grant ${app.packageName} android.permission.ACCESS_LOCAL_NETWORK").close()
        }
        ui.runOnUiThread { ui.activity.useWarmSystemBars() }
        if (ApiEndpoint.restBaseUrl == "http://127.0.0.1:8089/api/v1") {
            runBlocking {
                AccountSessionStore(app).load()?.let { token ->
                    val session = AccountApi().restore(token)
                    ApiEndpoint.setAccountScope(session.account.id)
                    LocalApi.setAccountSession(token)
                }
            }
        }
    }

    @Test fun systemAlbumOpensPreviewBeforeUploading() {
        Assume.assumeTrue(isIsolatedPhotoService() && Build.VERSION.SDK_INT >= 33)
        val app = ui.activity.application as Application
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        preparePhotoPage(app)
        val resolver = app.contentResolver
        val fileName = "yanxu-acceptance-${java.util.UUID.randomUUID()}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val media = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        val vm = FoodViewModel(app).also { store.put("gallery", it) }
        val meal = runBlocking {
            LocalApi.objectRequest("POST", "/meals", JSONObject().put("title", "相册导入验收")
                .put("occasion", "家常便饭").put("guests", JSONArray().put(JSONObject().put("displayName", "家人").put("ageGroup", "成人"))))
                .getLong("id")
        }
        try {
            resolver.openOutputStream(media)!!.use { output ->
                app.assets.open("recipe_photos/tomato_egg.jpg").use { it.copyTo(output) }
            }
            resolver.update(media, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            ui.runOnUiThread { vm.select(meal) }
            ui.waitUntil(20000) { vm.state.meal?.id == meal && !vm.state.loading }
            ui.setContent { photoPage(vm) }
            ui.waitUntil(20000) { ui.onAllNodesWithText("还没有照片，拍一道菜或从相册选择即可").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("从相册选择").performClick()

            val deadline = android.os.SystemClock.elapsedRealtime() + 10000
            var selected = false
            while (!selected && android.os.SystemClock.elapsedRealtime() < deadline) {
                val root = automation.rootInActiveWindow
                if (root != null && root.packageName?.toString() != app.packageName) {
                    val tile = descendants(root).firstOrNull {
                        it.text?.toString() == fileName ||
                            it.contentDescription?.toString()?.startsWith(fileName) == true
                    }
                    if (tile != null) {
                        val target = generateSequence(tile) { it.parent }.firstOrNull { it.isClickable }
                        selected = target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                        if (!selected) {
                            val bounds = android.graphics.Rect()
                            tile.getBoundsInScreen(bounds)
                            if (!bounds.isEmpty) {
                                automation.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}").close()
                                selected = true
                            }
                        }
                    }
                }
                if (!selected) android.os.SystemClock.sleep(200)
            }
            Assert.assertTrue("The system picker should offer the image created by this test", selected)
            ui.waitUntil(15000) { automation.rootInActiveWindow?.packageName?.toString() == app.packageName }
            ui.waitUntil(20000) { ui.onAllNodesWithContentDescription("待上传的照片").fetchSemanticsNodes().isNotEmpty() }
            Assert.assertEquals(0, runBlocking { LocalApi.arrayRequest("/meals/$meal/photos").length() })
            acceptanceEvidence("03-gallery-preview")
            ui.onNodeWithText("确认上传").performClick()
            ui.waitUntil(20000) { ui.onAllNodesWithText("照片 1").fetchSemanticsNodes().isNotEmpty() }
            Assert.assertEquals(1, runBlocking { LocalApi.arrayRequest("/meals/$meal/photos").length() })
        } finally {
            resolver.delete(media, null, null)
            runBlocking { LocalApi.arrayRequest("/meals/$meal/photos").objects().forEach {
                LocalApi.objectRequest("DELETE", "/meals/$meal/photos/${it.getLong("id")}")
            } }
        }
    }

    private fun descendants(root: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        yield(root)
        for (index in 0 until root.childCount) root.getChild(index)?.let { yieldAll(descendants(it)) }
    }

    @Composable private fun photoPage(vm: FoodViewModel) = FarmhouseTheme {
        Column(Modifier.fillMaxSize().background(FarmColors.Paper).farmScreenInsets()) {
            FarmHeader("照片与营养", {})
            PhotoScreen(vm)
        }
    }
    @Test fun privatePhotoGalleryShowsThumbnailsSelectionAndDeletion(){
        Assume.assumeTrue("Isolated photos service only", isIsolatedPhotoService())
        val app=ui.activity.application as Application
        preparePhotoPage(app)
        val vm=FoodViewModel(app).also{store.put("photos",it)}
        val ids=mutableListOf<Long>()
        val partialName = "香葱番茄炒蛋"
        val presetAnalysis = InstrumentationRegistry.getArguments().getString("presetPhotoAnalysis") == "true" &&
            ApiEndpoint.restBaseUrl == "http://127.0.0.1:8089/api/v1"
        val riceName = "香油拌饭"
        val (meal, tomatoRecipe, riceRecipe) = runBlocking {
            val occasion = if (presetAnalysis) "vision-release-fixture" else "家常便饭"
            val created = LocalApi.objectRequest("POST", "/meals", JSONObject().put("title", "周末家常饭")
                .put("occasion", occasion).put("guests", JSONArray().put(JSONObject().put("displayName", "家人").put("ageGroup", "成人"))))
            val catalog = LocalApi.arrayRequest("/recipes").objects().filter { it.str("status") == "USABLE" }
            val rice = catalog.first { it.str("name") == "白米饭" }
            val tomatoIngredients = catalog.first { it.str("name") == "番茄炒蛋" }.list("ingredients")
            val ingredients = tomatoIngredients.map { ingredient ->
                if (ingredient.str("displayName") == "食盐") ingredient.put("quantity", 1).put("unit", "撮") else ingredient
            }
            val step = JSONObject().put("stepOrder", 1).put("instructionText", "炒熟番茄和鸡蛋，加入少许食盐")
                .put("durationSeconds", 30).put("activeCook", true)
            val custom = LocalApi.objectRequest("POST", "/recipes", JSONObject().put("name", partialName)
                .put("ingredients", JSONArray(ingredients))
                .put("steps", JSONArray().put(step))).getLong("id")
            LocalApi.objectRequest("POST", "/recipes/$custom/publish")
            val oil = LocalApi.arrayRequest("/ingredients").objects().single { it.str("name") == "香油" }
            val riceLines = JSONArray(rice.list("ingredients")).put(JSONObject().put("ingredientId", oil.getLong("id"))
                .put("displayName", "香油").put("quantity", 1).put("unit", "少许"))
            val seasonedRice = LocalApi.objectRequest("POST", "/recipes", JSONObject().put("name", riceName)
                .put("ingredients", riceLines).put("steps", JSONArray(rice.list("steps")))).getLong("id")
            LocalApi.objectRequest("POST", "/recipes/$seasonedRice/publish")
            val id = created.getLong("id")
            LocalApi.objectRequest("PUT", "/meals/$id/menu", JSONObject().put("expectedVersion", created.getLong("version"))
                .put("items", JSONArray(listOf(custom, seasonedRice).map {
                    JSONObject().put("recipeId", it).put("servings", 1).put("locked", false)
                })))
            Triple(id, custom, seasonedRice)
        }
        try{
            runBlocking{for(asset in listOf("recipe_photos/tomato_egg.jpg","recipe_photos/white_rice.jpg")){
                val file=java.io.File(app.cacheDir,asset.substringAfterLast('/'))
                app.assets.open(asset).use{input->file.outputStream().use{output->input.copyTo(output)}}
                try{ids+=LocalApi.uploadPhoto(app,meal,Uri.fromFile(file)).getLong("id")}finally{file.delete()}
            }}
            ui.runOnUiThread{vm.select(meal)};ui.waitUntil(20000){vm.state.meal?.id==meal&&!vm.state.loading}
            ui.setContent { photoPage(vm) }
            ui.waitUntil(20000){ui.onAllNodesWithContentDescription("本餐照片缩略图").fetchSemanticsNodes().size==2}
            acceptanceEvidence("04-photo-records")
            ui.onAllNodesWithContentDescription("本餐照片").assertCountEquals(0)
            ui.onNodeWithText("照片 1").performClick()
            if (presetAnalysis) {
                ui.waitUntil(20_000) { ui.onAllNodesWithText("开始识图").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("开始识图").performScrollTo().performClick()
            }
            val expectedAnalysis = if (presetAnalysis) "识别完成" else "尚未识图"
            ui.waitUntil(20_000) { ui.onAllNodesWithText(expectedAnalysis).fetchSemanticsNodes().isNotEmpty() }
            if (presetAnalysis) {
                val result = runBlocking { LocalApi.objectRequest("GET", "/meals/$meal/photos/${ids.first()}/analysis") }
                Assert.assertEquals(tomatoRecipe, result.getLong("candidateRecipeId"))
                ui.waitUntil(20_000) { ui.onAllNodesWithText("可能是 $partialName").fetchSemanticsNodes().isNotEmpty() }
            }
            ui.onAllNodesWithContentDescription("本餐照片").assertCountEquals(0)
            ui.onNodeWithText("查看大图").performScrollTo().performClick()
            ui.waitUntil(20000){ui.onAllNodesWithContentDescription("本餐照片").fetchSemanticsNodes().size==1}
            acceptanceEvidence("05-original")
            ui.onNodeWithText("关闭").performClick()
            ui.onAllNodesWithText("刷新识别结果").assertCountEquals(0)
            ui.onNodeWithText("营养参考").performClick()
            ui.waitUntil(20000) { ui.onAllNodesWithText("暂无食用记录").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("暂无食用记录").assertIsDisplayed()
            ui.onNodeWithText("去记录照片").performClick()

            if (presetAnalysis) {
                ui.onNodeWithText("可能是 $partialName").performScrollTo().assertIsDisplayed()
                ui.onNodeWithText("画面线索").assertDoesNotExist()
                ui.onNodeWithText("识图详情").performScrollTo().performClick()
                ui.onNodeWithText("画面线索").performScrollTo().assertIsDisplayed()
                ui.onNodeWithText("识图详情").performScrollTo().performClick()
                ui.onNodeWithText("画面线索").assertDoesNotExist()
                ui.onNodeWithText("填入").performScrollTo().assertIsDisplayed()
                acceptanceEvidence("18-preset-vision")
                ui.onNodeWithText("填入").performScrollTo().performClick()
            } else {
                ui.onNodeWithText("请选择").performScrollTo().performClick()
                ui.onNodeWithText(partialName).performClick()
            }
            val portion = ui.onNodeWithContentDescription("吃了几份")
            portion.performScrollTo().performTextReplacement("101")
            ui.onNodeWithText("请输入大于 0、最多 100 的份数").assertExists()
            ui.onNodeWithText("保存记录").assertIsNotEnabled()
            ui.onNodeWithText("0.5 份").performScrollTo().performClick()
            ui.onNodeWithText("保存记录").performScrollTo().performClick()
            ui.waitUntil(20000){ui.onAllNodesWithText("查看本餐营养").fetchSemanticsNodes().isNotEmpty()}
            ui.onNodeWithText("查看本餐营养").performScrollTo().performClick()
            ui.waitUntil(20000) { ui.onAllNodesWithText("已记录的摄入热量").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("已记录的摄入热量").performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("已记录 1 / 2 张照片").performScrollTo().assertIsDisplayed()
            ui.onAllNodesWithText("选一张照片，记下实际吃了多少，就能查看这部分摄入").assertCountEquals(0)
            ui.onNodeWithText("暂缺数据：食盐（撮）").assertDoesNotExist()
            acceptanceEvidence("06-salt-nutrition")
            runBlocking {
                val first = LocalApi.objectRequest("GET", "/meals/$meal/nutrition").list("entries").single()
                Assert.assertEquals(tomatoRecipe, first.getLong("recipeId"))
                Assert.assertEquals("ESTIMATED", first.getJSONObject("nutrition").str("status"))
            }
            ui.onNodeWithText("照片记录").performClick()
            ui.onNodeWithText("照片 2").performScrollTo().performClick()
            ui.onNodeWithText("请选择").performScrollTo().performClick()
            ui.onNodeWithText(riceName).performClick()
            portion.performScrollTo().performTextReplacement("1")
            ui.onNodeWithText("保存记录").performScrollTo().performClick()
            ui.waitUntil(20000){ui.onAllNodesWithText("查看本餐营养").fetchSemanticsNodes().isNotEmpty()}
            ui.onNodeWithText("查看本餐营养").performScrollTo().performClick()
            ui.waitUntil(20000) { ui.onAllNodesWithText("可估算部分的热量").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("可估算部分的热量").performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("1 条记录仅包含可估算食材").performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("暂缺数据：香油（少许）").performScrollTo().assertIsDisplayed()
            Assert.assertTrue(ui.onAllNodesWithText("蛋白质", substring = true).fetchSemanticsNodes().isNotEmpty())
            acceptanceEvidence("07-mixed-nutrition")
            ui.onNodeWithText("照片记录").performClick()
            ui.onNodeWithText("移除记录").performScrollTo().performClick()
            ui.onNodeWithText("确认移除").performClick()
            ui.waitUntil(20000) {
                runBlocking {
                    LocalApi.arrayRequest("/meals/$meal/photos").length() == 2 &&
                        LocalApi.objectRequest("GET", "/meals/$meal/nutrition").list("entries").size == 1
                }
            }
            ui.onNodeWithText("删除照片").performScrollTo().performClick()
            ui.onNodeWithText("确认删除").performClick()
            ui.waitUntil(20000){runBlocking{LocalApi.arrayRequest("/meals/$meal/photos").length()==1}}
            ui.waitUntil(20000){ui.onAllNodesWithContentDescription("本餐照片缩略图").fetchSemanticsNodes().size==1}
        } finally {
            runBlocking {
                ids.forEach { id ->
                    try { LocalApi.objectRequest("DELETE", "/meals/$meal/photos/$id") }
                    catch (e: ApiException) { if (e.status != 404) throw e }
                }
                LocalApi.objectRequest("DELETE", "/recipes/$tomatoRecipe")
                LocalApi.objectRequest("DELETE", "/recipes/$riceRecipe")
            }
        }
    }

    private fun isIsolatedPhotoService() = listOf(":8084/", ":8089/").any { ApiEndpoint.restBaseUrl.contains(it) }
}

