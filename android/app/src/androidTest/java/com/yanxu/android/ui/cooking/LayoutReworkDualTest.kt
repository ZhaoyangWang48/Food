package com.yanxu.android.ui.cooking

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.BuildConfig
import com.yanxu.android.MainActivity
import com.yanxu.android.data.*
import com.yanxu.android.ui.main.FoodViewModel
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** One explicitly selected UI stage per device; the host orchestrator supplies the real meal and device lifecycle. */
@RunWith(AndroidJUnit4::class)
class LayoutReworkDualTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val args get() = InstrumentationRegistry.getArguments()
    private val evidence get() = File(instrumentation.targetContext.getExternalFilesDir(null), "layout-rework-stage3-dual").apply { mkdirs() }
    private var mealId = 0L
    private var stage = ""

    private fun api(path: String, secret: String? = null) = runBlocking { LocalApi.objectRequest("GET", path, secret = secret) }
    private fun room(): JSONObject {
        val secret = checkNotNull(KitchenSecrets.secretFor(mealId)) { "This device has not joined meal $mealId" }
        return api("/meals/$mealId/kitchen/recovery", secret)
    }
    private fun available(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        try { ui.waitUntil(30_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() } }
        catch (failure: Throwable) {
            runCatching { File(evidence, "$stage-failure.txt").writeText("$matcher\n" + ui.onRoot().printToString()) }
            runCatching { screenshot("$stage-failure") }
            throw failure
        }
        return ui.onAllNodes(matcher).onLast()
    }
    private fun exists(matcher: SemanticsMatcher) = ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    private fun click(matcher: SemanticsMatcher) {
        val node = available(matcher and hasClickAction() and isEnabled())
        if (!node.isDisplayed()) node.performScrollTo()
        node.performClick()
    }
    private fun click(text: String) = click(hasText(text))
    private fun tag(value: String) = click(hasTestTag(value))
    private fun fill(label: String, value: String) {
        val node = available(hasContentDescription(label) and hasSetTextAction())
        if (!node.isDisplayed()) node.performScrollTo()
        node.performTextReplacement(value)
        Espresso.closeSoftKeyboard()
    }
    private fun screenshot(name: String) {
        ui.waitForIdle()
        instrumentation.waitForIdleSync()
        Thread.sleep(250)
        val frame = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try { File(evidence, "$name.png").outputStream().use { assertTrue(frame.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
        finally { frame.recycle() }
    }
    private fun awaitRoom(timeout: Long = 35_000, condition: (JSONObject) -> Boolean): JSONObject {
        var last: JSONObject? = null
        ui.waitUntil(timeout) {
            last = room()
            condition(checkNotNull(last))
        }
        return checkNotNull(last)
    }
    private fun stable(snapshot: JSONObject) {
        assertEquals("Stable snapshot must belong to this meal", mealId, snapshot.getLong("mealId"))
        val expectedRevision = snapshot.getLong("revision")
        var lastRendered = ""
        var selectedMealId: Long? = null
        try {
            ui.waitUntil(30_000) {
                lastRendered = ui.onAllNodes(hasTestTag("dual-room")).fetchSemanticsNodes().lastOrNull()
                    ?.config?.getOrNull(SemanticsProperties.StateDescription).orEmpty()
                val rendered = lastRendered.split('|')
                val renderedRevision = rendered.getOrNull(1)?.toLongOrNull() ?: -1
                selectedMealId = ui.runOnIdle {
                    ViewModelProvider(ui.activity)[FoodViewModel::class.java].state.meal?.id
                }
                // Opening a lobby can legitimately generate a proposal before this wait observes it.
                // Equal revisions must agree on state; newer authoritative UI revisions may advance it.
                val caughtUp = renderedRevision > expectedRevision ||
                    (renderedRevision == expectedRevision && rendered.getOrNull(0) == snapshot.str("state"))
                selectedMealId == mealId && KitchenSecrets.lastMeal() == mealId && caughtUp &&
                    KitchenSecrets.load("pending:$mealId") == null && rendered.lastOrNull() == "idle"
            }
            ui.waitForIdle()
        } catch (failure: Throwable) {
            // Capture before the Compose rule tears down the activity, rather than recording the launcher afterward.
            runCatching { File(evidence, "$stage-stable-failure.txt").writeText(
                "mealId=$mealId selectedMealId=$selectedMealId expected=${snapshot.str("state")}|$expectedRevision rendered=$lastRendered\n" +
                    "pendingOperation=${KitchenSecrets.load("pending:$mealId") != null}\n" + ui.onRoot().printToString()) }
            runCatching { File(evidence, "$stage-stable-expected-room.json").writeText(snapshot.toString(2)) }
            runCatching { File(evidence, "$stage-stable-latest-room.json").writeText(room().toString(2)) }
            runCatching { screenshot("$stage-stable-failure") }
            throw failure
        }
    }
    private fun openJoinEntry() {
        val join = hasText("加入双人厨房") and hasClickAction()
        if (!exists(join)) click("更多本餐操作")
        click(join)
    }
    private fun openExisting() {
        assertEquals("Recovery must use this device's saved identity", mealId, KitchenSecrets.lastMeal())
        val memberBefore = room().optLong("myMemberId")
        openJoinEntry()
        val recovered = room()
        stable(recovered)
        assertEquals("Recovery must preserve the member identity", memberBefore, recovered.optLong("myMemberId"))
    }
    private fun showShared(name: String) {
        tag("dual-shared-kitchen")
        available(hasTestTag("dual-kitchen-board")).assertExists()
        screenshot(name)
        tag("dual-return-tasks")
    }
    private fun checkpoint(snapshot: JSONObject, extra: JSONObject = JSONObject()) {
        // A kitchen recovery view contains member state, never the device secret. Do not export KitchenSecrets.
        File(evidence, "$stage-room.json").writeText(snapshot.toString(2))
        File(evidence, "$stage-receipt.json").writeText(extra.put("mealId", mealId)
            .put("stage", stage).put("state", snapshot.str("state")).put("revision", snapshot.optLong("revision"))
            .put("myMemberId", snapshot.optLong("myMemberId")).put("pendingOperation", KitchenSecrets.load("pending:$mealId") != null)
            .toString(2))
    }

    @Test fun runStage() {
        assumeTrue(args.getString("layoutReworkStage3") == "true")
        assertEquals("http://127.0.0.1:8089/api/v1", BuildConfig.API_BASE_URL)
        assertEquals(BuildConfig.API_BASE_URL, ApiEndpoint.restBaseUrl)
        assertEquals(1f, ui.activity.resources.configuration.fontScale, .001f)
        checkNotNull(instrumentation.uiAutomation.takeScreenshot()).let { frame ->
            try { assertEquals(1080, frame.width); assertEquals(2400, frame.height) } finally { frame.recycle() }
        }
        KitchenSecrets.configure(instrumentation.targetContext)
        stage = requireNotNull(args.getString("dualStage")) { "Specify dualStage; no implicit workflow is run" }
        mealId = args.getString("dualMealId")?.toLongOrNull() ?: 0
        if (stage != "partnerJoin") require(mealId > 0) { "dualMealId is required" }
        val bodyStartedAt = System.currentTimeMillis()
        var bodyReturned = false
        var bodyFailure: String? = null
        try {
        when (stage) {
            "hostCreate" -> {
                val meal = api("/meals/$mealId")
                assertEquals("READY", meal.str("status"))
                ui.activityRule.scenario.recreate()
                click("全部聚餐")
                tag("meal-card-$mealId")
                available(hasText(meal.str("title"))).assertExists()
                click("安排做饭")
                if (exists(hasText("取消") and hasClickAction())) click("取消")
                click("开启双人厨房")
                fill("我的称呼", args.getString("dualName") ?: "阿禾")
                screenshot("host-create-form")
                tag("dual-create")
                val codeNode = available(hasTestTag("dual-invite-code"))
                val label = codeNode.fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
                val code = checkNotNull(Regex("\\d{6}").find(label)?.value) { "Invite code is not visible" }
                val snapshot = awaitRoom { it.str("state") == "LOBBY" }
                stable(snapshot)
                screenshot("host-invite")
                checkpoint(snapshot, JSONObject().put("inviteCode", code))
            }
            "partnerJoin" -> {
                val code = requireNotNull(args.getString("dualCode")) { "dualCode is required" }
                openJoinEntry()
                ui.waitUntil(30_000) { exists(hasTestTag("dual-join")) || exists(hasText("加入其他厨房") and hasClickAction()) }
                if (!exists(hasTestTag("dual-join"))) click("加入其他厨房")
                fill("我的称呼", args.getString("dualName") ?: "小满")
                fill("六位加入码", code)
                screenshot("partner-join-form")
                tag("dual-join")
                ui.waitUntil(30_000) {
                    val joined = KitchenSecrets.lastMeal()
                    joined != null && KitchenSecrets.load("pending-join") == null && exists(hasTestTag("dual-room"))
                }
                val joined = checkNotNull(KitchenSecrets.lastMeal())
                if (mealId > 0) assertEquals(mealId, joined) else mealId = joined
                val snapshot = room()
                stable(snapshot)
                screenshot("partner-joined")
                checkpoint(snapshot)
            }
            "partnerConfirm", "confirm", "hostStart", "start" -> {
                openExisting()
                val before = awaitRoom { it.str("state") in setOf("PROPOSED", "CONFIRMED", "COOKING") }
                if (before.str("state") != "COOKING") {
                    stable(before)
                    screenshot("$stage-assignment")
                    val confirms = before.optJSONArray("confirmations")
                    val alreadyConfirmed = confirms != null && (0 until confirms.length()).any { confirms.optLong(it) == before.optLong("myMemberId") }
                    if (exists(hasTestTag("dual-confirm"))) tag("dual-confirm")
                    else if (stage !in setOf("partnerConfirm", "confirm") || !alreadyConfirmed) {
                        val ready = awaitRoom { it.str("state") == "CONFIRMED" || it.optJSONArray("confirmations")?.length() == 2 }
                        stable(ready)
                        tag("dual-start")
                    }
                }
                val snapshot = if (stage == "partnerConfirm" || stage == "confirm") awaitRoom {
                    it.optJSONArray("confirmations")?.let { list -> (0 until list.length()).any { i -> list.optLong(i) == it.optLong("myMemberId") } } == true || it.str("state") == "COOKING"
                } else awaitRoom { it.str("state") == "COOKING" }
                stable(snapshot)
                screenshot("$stage-stable")
                checkpoint(snapshot)
            }
            "hostHandoff", "handoff" -> {
                openExisting()
                val before = room()
                assertEquals("COOKING", before.str("state"))
                val tasks = before.getJSONObject("schedule").list("tasks")
                val assignments = before.list("assignments").associate { it.optLong("taskId") to it.optLong("memberId") }
                val me = before.optLong("myMemberId")
                val requested = args.getString("dualTaskId")?.toLongOrNull()
                val task = tasks.first { row ->
                    (requested == null || requested == row.optLong("id")) && assignments[row.optLong("id")] == me && row.str("state") == "NOT_STARTED" &&
                        before.list("handoffs").none { it.str("state") == "PENDING" && it.optLong("taskId") == row.optLong("id") } &&
                        (row.str("continuousGroup").isBlank() || tasks.none { sameKitchenStepGroup(row, it) && it.str("state") != "NOT_STARTED" })
                }
                click("更多厨房操作")
                click("查看所有步骤")
                tag("dual-handoff-${task.optLong("id")}")
                val snapshot = awaitRoom { it.list("handoffs").any { h -> h.str("state") == "PENDING" && h.optLong("taskId") == task.optLong("id") } }
                stable(snapshot)
                val handoff = snapshot.list("handoffs").last { it.str("state") == "PENDING" && it.optLong("taskId") == task.optLong("id") }
                val receipt = available(hasText("等待接收", substring = true))
                if (!receipt.isDisplayed()) receipt.performScrollTo()
                screenshot("handoff-pending")
                checkpoint(snapshot, JSONObject().put("handoffId", handoff.optLong("id")).put("taskId", task.optLong("id")))
            }
            "partnerAccept", "accept" -> {
                openExisting()
                val before = awaitRoom { it.list("handoffs").any { h -> h.str("state") == "PENDING" && h.optLong("toMemberId") == it.optLong("myMemberId") } }
                val handoff = before.list("handoffs").first { it.str("state") == "PENDING" && it.optLong("toMemberId") == before.optLong("myMemberId") }
                stable(before)
                screenshot("handoff-received")
                tag("dual-accept-${handoff.optLong("id")}")
                val snapshot = awaitRoom { it.list("handoffs").any { h -> h.optLong("id") == handoff.optLong("id") && h.str("state") == "ACCEPTED" } }
                stable(snapshot)
                assertEquals(snapshot.optLong("myMemberId"), snapshot.list("assignments").first { it.optLong("taskId") == handoff.optLong("taskId") }.optLong("memberId"))
                ui.onAllNodes(hasTestTag("dual-accept-${handoff.optLong("id")}")).assertCountEquals(0)
                screenshot("handoff-accepted-stable")
                checkpoint(snapshot, JSONObject().put("handoffId", handoff.optLong("id")).put("taskId", handoff.optLong("taskId")))
            }
            "task" -> {
                openExisting()
                val deadline = SystemClock.elapsedRealtime() + (args.getString("dualRunSeconds")?.toLongOrNull() ?: 30).coerceIn(1, 40) * 1000
                var operations = 0
                var automaticHandoffs = 0
                var occupiedKitchenCaptured = false
                val acceptedHandoffs = JSONArray()
                fun incoming(view: JSONObject) = view.list("handoffs").firstOrNull {
                    it.str("state") == "PENDING" && it.optLong("toMemberId") == view.optLong("myMemberId")
                }
                fun progress() = JSONObject().put("operations", operations).put("taskOperations", operations)
                    .put("handoffsAccepted", acceptedHandoffs.length()).put("automaticHandoffsAccepted", automaticHandoffs)
                    .put("occupiedKitchenCaptured", occupiedKitchenCaptured)
                    .put("acceptedHandoffs", acceptedHandoffs)
                fun captureOccupiedKitchen(view: JSONObject) {
                    if (occupiedKitchenCaptured || view.str("state") != "COOKING" ||
                        view.list("equipment").none { it.optInt("inUse") > 0 }) return
                    stable(view)
                    tag("dual-shared-kitchen")
                    val occupiedEquipment = SemanticsMatcher("Kitchen equipment with nonzero actual occupancy") { node ->
                        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                            .any { Regex("占用 [1-9][0-9]*/[0-9]+").containsMatchIn(it) }
                    }
                    available(occupiedEquipment).assertExists()
                    screenshot("task-live-occupied-kitchen")
                    File(evidence, "task-live-occupied-room.json").writeText(view.toString(2))
                    occupiedKitchenCaptured = true
                    tag("dual-return-tasks")
                }
                while (SystemClock.elapsedRealtime() < deadline) {
                    val snapshot = room()
                    if (snapshot.str("state") == "COMPLETED") break
                    assertEquals("COOKING", snapshot.str("state"))
                    val handoff = incoming(snapshot)
                    if (handoff != null) {
                        val handoffId = handoff.getLong("id")
                        val taskId = handoff.getLong("taskId")
                        val memberId = snapshot.getLong("myMemberId")
                        assertTrue("Incoming handoff must refer to a real scheduled task",
                            snapshot.getJSONObject("schedule").list("tasks").any { it.optLong("id") == taskId })
                        stable(snapshot)
                        val accept = available(hasTestTag("dual-accept-$handoffId") and hasClickAction() and isEnabled())
                        if (!accept.isDisplayed()) accept.performScrollTo()
                        screenshot("task-handoff-$handoffId-received")
                        // This is the same explicit user action as the standalone accept stage, never an API bypass.
                        accept.performClick()
                        val accepted = awaitRoom { view -> view.list("handoffs").any {
                            it.optLong("id") == handoffId && it.str("state") == "ACCEPTED"
                        } }
                        stable(accepted)
                        assertEquals(memberId, accepted.getLong("myMemberId"))
                        assertEquals("Accepted task must belong to the receiver", memberId,
                            accepted.list("assignments").first { it.optLong("taskId") == taskId }.getLong("memberId"))
                        assertNull("Acceptance must clear the original pending operation", KitchenSecrets.load("pending:$mealId"))
                        ui.onAllNodes(hasTestTag("dual-accept-$handoffId")).assertCountEquals(0)
                        // The real server names automatically generated predecessor handoffs DEPENDENCY.
                        if (handoff.str("kind") in setOf("DEPENDENCY", "AUTO")) automaticHandoffs++
                        acceptedHandoffs.put(JSONObject().put("handoffId", handoffId).put("taskId", taskId)
                            .put("kind", handoff.str("kind")).put("receiverMemberId", memberId).put("state", "ACCEPTED"))
                        screenshot("task-handoff-$handoffId-accepted-stable")
                        captureOccupiedKitchen(accepted)
                        File(evidence, "task-loop-progress.json").writeText(progress().put("mealId", mealId).toString(2))
                        continue
                    }
                    captureOccupiedKitchen(snapshot)
                    val plan = snapshot.getJSONObject("schedule")
                    val current = plan.optJSONObject("currentAction")?.takeIf { it.optBoolean("canExecute") }
                    val wait = plan.list("parallelWaiting").firstOrNull { it.optBoolean("canExecute") }
                    val action = current ?: wait
                    if (action == null) { Thread.sleep(600); continue }
                    val task = action.getJSONObject("task")
                    stable(snapshot)
                    // A parallel step on the other device can create an AUTO handoff while our UI catches up.
                    if (incoming(room()) != null) continue
                    tag(if (current != null) "dual-task-${task.optLong("id")}" else "dual-wait-${task.optLong("id")}")
                    val changed = awaitRoom { it.str("state") == "COMPLETED" || it.getJSONObject("schedule").list("tasks").any { row -> row.optLong("id") == task.optLong("id") && row.optLong("version") > task.optLong("version") } }
                    operations++
                    captureOccupiedKitchen(changed)
                    File(evidence, "task-loop-progress.json").writeText(progress().put("mealId", mealId).toString(2))
                }
                val snapshot = room()
                stable(snapshot)
                screenshot("task-stable")
                checkpoint(snapshot, progress())
            }
            "snapshot", "recover", "completed" -> {
                openExisting()
                if (args.getString("expectedPartnerOnline") == "true") awaitRoom { view ->
                    view.list("members").any { it.optLong("id") != view.optLong("myMemberId") && it.optBoolean("connected") }
                }
                if (args.getString("expectedPartnerOffline") == "true") awaitRoom(timeout = 45_000) { view ->
                    view.list("members").any { it.optLong("id") != view.optLong("myMemberId") && !it.optBoolean("connected") }
                }
                if (stage == "completed") awaitRoom { it.str("state") == "COMPLETED" }
                val snapshot = room()
                stable(snapshot)
                if (args.getString("expectedPartnerOffline") == "true") available(hasTestTag("dual-partner-offline")).assertExists()
                if (stage == "completed") {
                    assertTrue(snapshot.getJSONObject("schedule").list("tasks").all { it.str("state") == "COMPLETED" })
                    available(hasTestTag("dual-history")).assertIsDisplayed()
                    available(hasText("上菜啦", substring = true)).assertExists()
                }
                screenshot("$stage-stable")
                if (snapshot.str("state") == "COOKING") showShared("$stage-shared-kitchen")
                if (stage == "completed") {
                    tag("dual-history")
                    available(hasTestTag("history-meal-$mealId")).assertIsDisplayed()
                    screenshot("completed-current-meal-history")
                }
                checkpoint(snapshot)
            }
            else -> error("Unknown dualStage: $stage")
        }
        bodyReturned = true
        } catch (failure: Throwable) {
            bodyFailure = failure.javaClass.name
            // Persist the original body error before ActivityScenario teardown can report a second error.
            runCatching { File(evidence, "$stage-body-failure.txt").writeText(failure.stackTraceToString()) }
            runCatching {
                if (mealId > 0 && KitchenSecrets.secretFor(mealId) != null)
                    File(evidence, "$stage-body-failure-room.json").writeText(room().toString(2))
            }
            runCatching {
                val roots = ui.onAllNodes(isRoot())
                val tree = roots.fetchSemanticsNodes().indices.joinToString("\n\n") { index ->
                    "Root $index\n" + roots[index].printToString()
                }
                File(evidence, "$stage-body-failure-semantics.txt").writeText(tree)
            }
            runCatching { screenshot("$stage-body-failure") }
            throw failure
        } finally {
            // Diagnostic writes must never replace the original test error or suppress normal rule cleanup.
            runCatching { File(evidence, "$stage-body-exit.json").writeText(JSONObject()
                .put("mealId", mealId).put("stage", stage).put("startedAtEpochMillis", bodyStartedAt)
                .put("exitedAtEpochMillis", System.currentTimeMillis())
                .put("status", if (bodyReturned) "RETURNED" else "THREW")
                .put("exceptionClass", bodyFailure ?: JSONObject.NULL).toString(2)) }
        }
    }
}
