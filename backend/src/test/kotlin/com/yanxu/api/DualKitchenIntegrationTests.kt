package com.yanxu.api

import com.yanxu.api.phasethree.*
import com.yanxu.api.phasetwo.*
import com.yanxu.api.phasefive.FeedbackService
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.net.URI
import java.net.Socket
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** These tests write uniquely named meals only to the dedicated dual-kitchen test schema. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DualKitchenIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate, private val meals: MealService, private val kitchens: DualKitchenService, private val feedback: FeedbackService,
) {
    @LocalServerPort private var port: Int = 0
    private fun key() = UUID.randomUUID().toString()
    private fun secret() = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "")
    private data class Fixture(val mealId: Long, val hostSecret: String, val guestSecret: String, val host: Long, val guest: Long, val room: KitchenView, val ingredient: Long, val inviteCode: String)

    private fun fixture(joinGuest: Boolean = true): Fixture {
        val token = key()
        jdbc.update("INSERT INTO ingredients(name,category,base_unit) VALUES(?,'蔬果','克')", "双人专项食材 $token")
        val ingredient = jdbc.queryForObject("SELECT id FROM ingredients WHERE name=?", Long::class.java, "双人专项食材 $token")!!
        val recipes = (0..1).map { dish ->
            val name = "双人专项菜 $dish $token"
            jdbc.update("INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,status,catalog_origin) VALUES(?,'热菜','家常','','初级',1,'USABLE','TEST_FIXTURE')", name)
            val id = jdbc.queryForObject("SELECT id FROM recipes WHERE name=?", Long::class.java, name)!!
            jdbc.update("INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit,optional_item) VALUES(?,?,?,1,'克',FALSE)", id, ingredient, "双人专项食材 $token")
            val count = if (dish == 0) 2 else 1
            (1..count).forEach { step -> jdbc.update("""INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook,depends_on_orders,short_title)
                VALUES(?,?,?,120,TRUE,?,?)""", id, step, "专项步骤 $step", if (step == 1) "" else "1", "步骤 $step") }
            id
        }
        meals.adjustInventory(InventoryAdjustInput(ingredient, BigDecimal(2), key(), "双人专项库存"))
        val meal = meals.createMeal(MealInput("双人厨房·自动测试 $token", "家庭聚餐", restrictionsConfirmed = true))
        meals.saveMenu(meal.id, MenuInput(meal.version, recipes.map { MenuItemInput(it, BigDecimal.ONE) }))
        meals.confirmMenu(meal.id)
        val hostSecret = secret(); val guestSecret = secret()
        val host = KitchenIdentityInput("小王", "avatar.adult.masculine", hostSecret)
        val created = kitchens.create(meal.id, CreateKitchenInput(meals.getMeal(meal.id).version, host))
        val guest = KitchenIdentityInput("小李", "avatar.adult.feminine", guestSecret)
        val joined = if (joinGuest) kitchens.join(JoinKitchenInput(created.inviteCode, guest)) else created.kitchen
        if (joinGuest) assertEquals(joined.myMemberId, kitchens.join(JoinKitchenInput(created.inviteCode, guest)).myMemberId)
        return Fixture(meal.id, hostSecret, guestSecret, created.kitchen.myMemberId, if(joinGuest) joined.myMemberId else -1, joined, ingredient, created.inviteCode)
    }

    @Test fun concurrentJoinClaimsOnlyOneGuestSeat() {
        val f = fixture(joinGuest = false)
        val candidates = listOf(KitchenIdentityInput("小李", "avatar.adult.feminine", secret()), KitchenIdentityInput("小周", "avatar.adult.neutral", secret()))
        val pool = Executors.newFixedThreadPool(2); val gate = CountDownLatch(1)
        try {
            val futures = candidates.map { identity -> pool.submit(Callable {
                gate.await(); try { kitchens.join(JoinKitchenInput(f.inviteCode, identity)); true } catch (_: Conflict) { false }
            }) }
            gate.countDown()
            assertEquals(1, futures.count { it.get(30, TimeUnit.SECONDS) })
        } finally { pool.shutdownNow() }
        assertEquals(2, kitchens.current(f.mealId, f.hostSecret).members.size)
    }

    @Test fun concurrentRetriesFromSameDeviceRecoverTheSameMember() {
        val f = fixture(joinGuest = false)
        val identity = KitchenIdentityInput("小李", "avatar.adult.feminine", secret())
        val pool = Executors.newFixedThreadPool(2); val gate = CountDownLatch(1)
        try {
            val futures = (1..2).map { pool.submit(Callable { gate.await(); kitchens.join(JoinKitchenInput(f.inviteCode, identity)) }) }
            gate.countDown()
            val joined = futures.map { it.get(30, TimeUnit.SECONDS) }
            assertEquals(joined[0].myMemberId, joined[1].myMemberId)
            assertTrue(joined.all { it.members.size == 2 })
        } finally { pool.shutdownNow() }
    }

    private fun prepare(f: Fixture): KitchenView {
        val first = kitchens.propose(f.mealId, f.hostSecret, KitchenProposalInput(key(), f.room.structureRevision))
        val tasks = first.schedule!!.tasks
        val owners = tasks.associate { task -> task.id to if (task.dishName.contains("菜 0") && task.stepOrder == 1) f.host else f.guest }
        val revised = kitchens.propose(f.mealId, f.hostSecret, KitchenProposalInput(key(), first.structureRevision, assignments = owners))
        kitchens.confirm(f.mealId, f.hostSecret, KitchenRevisionInput(key(), revised.structureRevision))
        kitchens.confirm(f.mealId, f.guestSecret, KitchenRevisionInput(key(), revised.structureRevision))
        val adopted = kitchens.adopt(f.mealId, f.hostSecret, KitchenRevisionInput(key(), revised.structureRevision))
        val start = KitchenStartInput(key(), adopted.structureRevision)
        val started = kitchens.start(f.mealId, f.hostSecret, start)
        assertEquals("COOKING", started.state)
        assertEquals(0, started.schedule!!.tasks.count { it.state == "RUNNING" })
        assertEquals("COOKING", kitchens.start(f.mealId, f.hostSecret, start).state)
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM inventory_allocations WHERE meal_id=?", Int::class.java, f.mealId))
        return started
    }

    @Test fun taskProjectionKeepsSameNamedMenuItemsDistinct() {
        val f = fixture()
        val proposed = kitchens.propose(f.mealId, f.hostSecret, KitchenProposalInput(key(), f.room.structureRevision))
        jdbc.update("UPDATE cooking_tasks SET dish_name=? WHERE meal_id=?", "同名菜", f.mealId)
        val tasks = kitchens.current(f.mealId, f.hostSecret).schedule!!.tasks
        assertTrue(tasks.all { it.dishName == "同名菜" && it.menuItemId != null })
        assertEquals(listOf(1, 2), tasks.groupBy { it.menuItemId }.values.map { it.size }.sorted())
        tasks.forEach { task -> assertEquals(jdbc.queryForObject("SELECT menu_item_id FROM cooking_tasks WHERE id=?", Long::class.java, task.id), task.menuItemId) }
        assertEquals(proposed.proposedPlanId, kitchens.current(f.mealId, f.hostSecret).proposedPlanId)
    }

    @Test fun equipmentReservationsIdentifyTheActualSameNamedMenuItem() {
        val f = fixture(); val started = prepare(f)
        val hostTask = started.schedule!!.tasks.single { it.dishName.contains("菜 0") && it.stepOrder == 1 }
        val otherTask = started.schedule!!.tasks.single { it.dishName.contains("菜 1") }
        jdbc.update("UPDATE cooking_tasks SET dish_name=? WHERE meal_id=?", "同名菜", f.mealId)
        jdbc.update("UPDATE cooking_tasks SET equipment_type=? WHERE id=?", "电饭煲", hostTask.id)
        val running = kitchens.taskAction(f.mealId, hostTask.id, f.hostSecret, KitchenTaskInput(key(), started.structureRevision, hostTask.version), false)
        val cooker = running.equipment.single { it.resource == "RICE_COOKER" }
        assertEquals(1, cooker.inUse)
        assertEquals(listOf("同名菜"), cooker.holders)
        assertEquals(listOf(hostTask.menuItemId), cooker.holderMenuItemIds)
        assertNotEquals(hostTask.menuItemId, otherTask.menuItemId)
    }

    @Test fun bothMembersWorkInParallelAndDependencyHandoffIsDurableAndIdempotent() {
        val f = fixture(); val started = prepare(f)
        val tasks = started.schedule!!.tasks
        val hostTask = tasks.single { it.dishName.contains("菜 0") && it.stepOrder == 1 }
        val nextTask = tasks.single { it.dishName.contains("菜 0") && it.stepOrder == 2 }
        val guestTask = tasks.single { it.dishName.contains("菜 1") }
        val pool = Executors.newFixedThreadPool(2); val gate = CountDownLatch(1)
        try {
            val futures = listOf(f.hostSecret to hostTask, f.guestSecret to guestTask).map { (identity, task) -> pool.submit(Callable {
                gate.await(); kitchens.taskAction(f.mealId, task.id, identity, KitchenTaskInput(key(), started.structureRevision, task.version), false)
            }) }
            gate.countDown(); futures.forEach { it.get(30, TimeUnit.SECONDS) }
        } finally { pool.shutdownNow() }
        val concurrent = kitchens.current(f.mealId, f.hostSecret)
        assertEquals(2, concurrent.schedule!!.tasks.count { it.state == "RUNNING" && it.activeCook })
        assertThrows(IllegalArgumentException::class.java) { kitchens.taskAction(f.mealId, nextTask.id, f.hostSecret, KitchenTaskInput(key(), concurrent.structureRevision, nextTask.version), false) }
        val runningHost = concurrent.schedule!!.tasks.single { it.id == hostTask.id }
        val completed = kitchens.taskAction(f.mealId, hostTask.id, f.hostSecret, KitchenTaskInput(key(), concurrent.structureRevision, runningHost.version), true)
        val handoff = completed.handoffs.single { it.taskId == nextTask.id && it.state == "PENDING" }
        val accept = KitchenHandoffResolveInput(key(), completed.structureRevision, handoff.version, nextTask.version, true)
        val accepted = kitchens.resolveHandoff(f.mealId, handoff.id, f.guestSecret, accept, "ACCEPT")
        assertEquals("ACCEPTED", accepted.handoffs.single { it.id == handoff.id }.state)
        assertEquals("NOT_STARTED", accepted.schedule!!.tasks.single { it.id == nextTask.id }.state)
        assertEquals("ACCEPTED", kitchens.resolveHandoff(f.mealId, handoff.id, f.guestSecret, accept, "ACCEPT").handoffs.single { it.id == handoff.id }.state)
        val guestRunning = accepted.schedule!!.tasks.single { it.id == guestTask.id }
        val guestDone = kitchens.taskAction(f.mealId, guestTask.id, f.guestSecret, KitchenTaskInput(key(), accepted.structureRevision, guestRunning.version), true)
        val follow = guestDone.schedule!!.tasks.single { it.id == nextTask.id }
        val running = kitchens.taskAction(f.mealId, follow.id, f.guestSecret, KitchenTaskInput(key(), guestDone.structureRevision, follow.version), false)
        val finalTask = running.schedule!!.tasks.single { it.id == follow.id }
        val finished = kitchens.taskAction(f.mealId, follow.id, f.guestSecret, KitchenTaskInput(key(), running.structureRevision, finalTask.version), true)
        assertEquals("COMPLETED", finished.state)
        assertEquals(3, finished.schedule!!.completedTaskCount)
        val summary = requireNotNull(feedback.detail(f.mealId).collaboration)
        assertEquals(1, summary.members.single { it.memberId == f.host }.completedSteps)
        assertEquals(2, summary.members.single { it.memberId == f.guest }.completedSteps)
        assertEquals(1, summary.acceptedHandoffs)
        assertEquals(0, jdbc.queryForObject("SELECT quantity FROM inventory_balances WHERE ingredient_id=?", BigDecimal::class.java, f.ingredient)!!.compareTo(BigDecimal.ZERO))
    }

    @Test fun explicitTakeoverPreservesPreviousStartFactAndFormerHostCanRejoin() {
        val f = fixture(); val started = prepare(f)
        val task = started.schedule!!.tasks.single { it.dishName.contains("菜 0") && it.stepOrder == 1 }
        val running = kitchens.taskAction(f.mealId, task.id, f.hostSecret, KitchenTaskInput(key(), started.structureRevision, task.version), false)
        val leave = kitchens.leave(f.mealId, f.hostSecret, KitchenStartInput(key(), running.structureRevision))
        assertEquals("PAUSED", leave.state)
        val resumed = kitchens.takeover(f.mealId, f.guestSecret, KitchenTakeoverInput(key(), leave.structureRevision, mapOf(task.id to "RESET")))
        assertEquals("COOKING", resumed.state)
        assertTrue(resumed.assignments.all { it.memberId == f.guest })
        assertEquals("NOT_STARTED", resumed.schedule!!.tasks.single { it.id == task.id }.state)
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM kitchen_audit WHERE session_id=? AND task_id=? AND event_type='TAKEOVER_RECONCILE'", Int::class.java, resumed.sessionId, task.id))
        val rejoined = kitchens.rejoin(f.mealId, f.hostSecret, KitchenStartInput(key(), resumed.structureRevision))
        assertEquals(2, rejoined.members.count { it.state == "ACTIVE" })
        assertEquals("GUEST", rejoined.members.single { it.id == f.host }.role)
        assertEquals("HOST", rejoined.members.single { it.id == f.guest }.role)
    }

    @Test fun differentMembersCanCompleteDifferentTasksFromTheSameRevisionConcurrently() {
        val f = fixture(); val started = prepare(f)
        val hostTask = started.schedule!!.tasks.single { it.dishName.contains("菜 0") && it.stepOrder == 1 }
        val guestTask = started.schedule!!.tasks.single { it.dishName.contains("菜 1") }
        val a = kitchens.taskAction(f.mealId, hostTask.id, f.hostSecret, KitchenTaskInput(key(), started.structureRevision, hostTask.version), false)
        val b = kitchens.taskAction(f.mealId, guestTask.id, f.guestSecret, KitchenTaskInput(key(), a.structureRevision, guestTask.version), false)
        val hostRunning = b.schedule!!.tasks.single { it.id == hostTask.id }
        val guestRunning = b.schedule!!.tasks.single { it.id == guestTask.id }
        val pool = Executors.newFixedThreadPool(2); val gate = CountDownLatch(1)
        try {
            val futures = listOf(f.hostSecret to hostRunning, f.guestSecret to guestRunning).map { (identity, task) -> pool.submit(Callable {
                gate.await(); kitchens.taskAction(f.mealId, task.id, identity, KitchenTaskInput(key(), b.structureRevision, task.version), true)
            }) }
            gate.countDown(); futures.forEach { it.get(30, TimeUnit.SECONDS) }
        } finally { pool.shutdownNow() }
        assertEquals(2, kitchens.current(f.mealId, f.hostSecret).schedule!!.completedTaskCount)
    }

    @Test fun manualHandoffCanBeRejectedThenAcceptedAndReplansWithoutRewritingFacts() {
        val f = fixture(); val started = prepare(f)
        val task = started.schedule!!.tasks.single { it.dishName.contains("菜 0") && it.stepOrder == 1 }
        val requested = kitchens.requestHandoff(f.mealId, f.hostSecret, KitchenHandoffCreateInput(key(), started.structureRevision, task.id, f.guest))
        val first = requested.handoffs.single { it.taskId == task.id && it.state == "PENDING" }
        val rejected = kitchens.resolveHandoff(f.mealId, first.id, f.guestSecret, KitchenHandoffResolveInput(key(), requested.structureRevision, first.version), "REJECT")
        assertEquals(f.host, rejected.assignments.single { it.taskId == task.id }.memberId)
        val requestedAgain = kitchens.requestHandoff(f.mealId, f.hostSecret, KitchenHandoffCreateInput(key(), rejected.structureRevision, task.id, f.guest))
        val second = requestedAgain.handoffs.single { it.taskId == task.id && it.state == "PENDING" }
        val accept = KitchenHandoffResolveInput(key(), requestedAgain.structureRevision, second.version, task.version, false)
        val accepted = kitchens.resolveHandoff(f.mealId, second.id, f.guestSecret, accept, "ACCEPT")
        assertEquals(f.guest, accepted.assignments.single { it.taskId == task.id }.memberId)
        assertTrue(accepted.structureRevision > requestedAgain.structureRevision)
        assertEquals("ACCEPTED", kitchens.resolveHandoff(f.mealId, second.id, f.guestSecret, accept, "ACCEPT").handoffs.single { it.id == second.id }.state)
        assertEquals("NOT_STARTED", accepted.schedule!!.tasks.single { it.id == task.id }.state)
    }

    @Test fun dualMealRejectsAnonymousReadAndLegacyMutationWhileMemberCanRead() {
        val f = fixture()
        val http = HttpClient.newHttpClient()
        fun request(path: String, secret: String? = null, post: Boolean = false, kitchenSecret: String? = null): Int {
            val builder = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/v1/meals/${f.mealId}/$path"))
            if (secret != null) builder.header("Authorization", "Bearer $secret")
            if (kitchenSecret != null) builder.header("X-Yanxu-Kitchen-Secret", kitchenSecret)
            if (post) builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{}")) else builder.GET()
            return http.send(builder.build(), HttpResponse.BodyHandlers.discarding()).statusCode()
        }
        assertEquals(401, request("kitchen"))
        assertEquals(401, request("kitchen", secret()))
        assertEquals(200, request("kitchen", kitchenSecret = f.hostSecret))
        assertEquals(401, request("schedule"))
        assertEquals(409, request("cooking/start", post = true, kitchenSecret = f.hostSecret))
        assertEquals(409, request("start", post = true, kitchenSecret = f.hostSecret))
        fun websocket(secret: String?, kitchenSecret: String? = null): String = Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5000
            val auth = if (secret == null) "" else "Authorization: Bearer $secret\r\n"
            val kitchen = if (kitchenSecret == null) "" else "X-Yanxu-Kitchen-Secret: $kitchenSecret\r\n"
            val header = "GET /ws/meals/${f.mealId} HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n${auth}${kitchen}\r\n"
            socket.getOutputStream().write(header.toByteArray(Charsets.US_ASCII)); socket.getOutputStream().flush()
            socket.getInputStream().bufferedReader(Charsets.US_ASCII).readLine()
        }
        assertTrue(websocket(null).contains("401"))
        assertTrue(websocket(secret()).contains("401"))
        assertTrue(websocket(null, f.guestSecret).contains("101"))
    }
}
