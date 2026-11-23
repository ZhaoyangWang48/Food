package com.yanxu.api.phasethree

import com.yanxu.api.ops.WorkspaceRequestContext

import com.yanxu.api.phasetwo.Conflict
import com.yanxu.api.phasetwo.MealService
import com.yanxu.api.phasetwo.StartCookingInput
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.support.GeneratedKeyHolder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest
import java.sql.ResultSet
import java.sql.Statement
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime

@Configuration
class CookingClockConfiguration { @Bean fun cookingClock(): Clock = Clock.systemUTC() }

@Service
class CookingService(
    private val jdbc: JdbcTemplate, private val scheduler: CpSatScheduler, private val events: CookingEvents,
    private val meals: MealService, private val json: JsonMapper, private val clock: Clock,
) {
    internal data class DualProposal(val schedule: ScheduleView, val owners: Map<Long, Long>)

    /** Fixed member assignments are part of the proposed plan, not a doubled global cook capacity. */
    @Transactional
    internal fun proposeDual(mealId: Long, mode: String, members: List<Long>, requested: Map<Long, Long>?): DualProposal {
        val meal = lockMeal(mealId)
        require(meal.status in setOf("READY", "COOKING")) { "当前餐次不可生成分工计划" }
        require(members.size in 1..2 && members.distinct().size == members.size) { "厨房成员不可用" }
        if (meal.status == "READY") snapshotTasks(mealId)
        val rows = loadTasks(mealId)
        require(rows.isNotEmpty()) { "菜单中没有可排程步骤" }
        val owners = if (requested == null) {
            val work = members.associateWith { 0L }.toMutableMap()
            val suggestion = mutableMapOf<Long, Long>()
            rows.groupBy { it.menuItemId }.values.sortedByDescending { dish -> dish.sumOf { if (it.activeCook) it.durationSeconds.toLong() else 0L } }.forEach { dish ->
                val member = members.minWith(compareBy<Long> { work.getValue(it) }.thenBy { it })
                dish.forEach { suggestion[it.id] = member }
                work[member] = work.getValue(member) + dish.sumOf { if (it.activeCook) it.durationSeconds.toLong() else 0L }
            }
            suggestion
        } else {
            require(requested.keys == rows.map { it.id }.toSet() && requested.values.all { it in members }) { "分工必须覆盖所有步骤并属于厨房成员" }
            requested
        }
        val now = clock.instant()
        if (rows.any { it.state == "RUNNING" && it.remaining(now) == 0 }) throw Conflict("有进行中的步骤已到检查时间，请先确认后再调整计划")
        val kitchen = loadKitchen(mealId)
        val result = scheduler.solve(rows.map { it.toScheduleTask(now) }, kitchen, mode.uppercase(), owners)
        val nextVersion = jdbc.queryForObject("SELECT COALESCE(MAX(plan_version),0)+1 FROM schedule_plans WHERE meal_id=?", Int::class.java, mealId)!!
        val planId = insert("INSERT INTO schedule_plans(meal_id,plan_version,based_on_meal_version,mode,solver_status,plan_state,estimated_finish_seconds,kitchen_snapshot,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
            mealId, nextVersion, meal.version, mode.uppercase(), result.status, "PROPOSED", result.finishSeconds, kitchen.snapshot(), wall(now))
        result.tasks.forEach { jdbc.update("INSERT INTO schedule_plan_tasks(plan_id,cooking_task_id,start_offset_seconds,end_offset_seconds) VALUES(?,?,?,?)", planId, it.taskId, it.startSeconds, it.endSeconds) }
        events.publishAfterCommit(mealId, "PLAN_PROPOSED")
        return DualProposal(view(mealId, planId), owners)
    }

    @Transactional(readOnly = true)
    internal fun dualProjection(mealId: Long, planId: Long?, owners: Map<Long, Long>, memberId: Long): ScheduleView = view(mealId, planId, owners, memberId)

    internal fun dualEquipment(mealId: Long): List<KitchenEquipmentView> {
        val kitchen = loadKitchen(mealId)
        val limits = linkedMapOf("BURNER" to kitchen.burners, "WOK" to kitchen.woks, "STEAMER" to kitchen.steamers, "RICE_COOKER" to kitchen.riceCookers, "OVEN" to kitchen.ovens)
        val tasks = loadTasks(mealId)
        val groups = tasks.filter { it.groupKey != null }.groupBy { it.groupKey!! }
        val heldGroups = groups.values.filter { group -> group.any { it.state != "NOT_STARTED" } && group.any { it.state != "COMPLETED" } }
        val heldSingles = tasks.filter { it.groupKey == null && it.state == "RUNNING" }
        return limits.map { (resource, capacity) ->
            val holders = heldGroups.filter { group -> group.any { resource in equipmentDemand(it.equipmentType) } }.map { it.first() } +
                heldSingles.filter { resource in equipmentDemand(it.equipmentType) }
            KitchenEquipmentView(resource, resourceLabel(resource), capacity, holders.size, holders.map { it.dishName }, holders.map { it.menuItemId })
        }
    }

    @Transactional
    internal fun dualStartMeal(mealId: Long, operationKey: String) {
        val meal = lockMeal(mealId)
        require(meal.status == "READY" && meal.activePlanId != null) { "请先采用双人计划" }
        val plan = loadPlan(mealId, meal.activePlanId)
        require(plan?.state == "ACTIVE" && plan.kitchenSnapshot == loadKitchen(mealId).snapshot()) { "厨房或计划已变化，请重新确认" }
        // A partner may have taken over as host. The meal still consumes its original household stock.
        WorkspaceRequestContext.withMealInventory(meal.workspaceId) {
            meals.startCooking(mealId, StartCookingInput(operationKey))
        }
        jdbc.update("UPDATE meals SET schedule_anchor_at=? WHERE id=?", wall(clock.instant()), mealId)
    }

    @Transactional
    internal fun dualStartTask(mealId: Long, taskId: Long, expectedVersion: Long, owners: Map<Long, Long>, memberId: Long) {
        val meal = lockMeal(mealId)
        val rows = loadTasks(mealId)
        val task = task(rows, taskId, expectedVersion)
        val runtime = CookingRuntimeRules(rows, loadKitchen(mealId), meal.status, loadPlan(mealId, meal.activePlanId)?.state,
            loadPlan(mealId, meal.activePlanId)?.kitchenSnapshot, loadOffsets(meal.activePlanId), owners, memberId)
        val blocked = runtime.startBlockedReason(task)
        require(blocked == null) { blocked!! }
        markStarted(task.id, clock.instant())
        jdbc.update("UPDATE meals SET version=version+1 WHERE id=?", mealId)
    }

    internal fun dualStartBlockedReason(mealId: Long, taskId: Long, expectedVersion: Long, owners: Map<Long, Long>, memberId: Long): String? {
        val meal = getMeal(mealId)
        val rows = loadTasks(mealId)
        val selected = task(rows, taskId, expectedVersion)
        val plan = loadPlan(mealId, meal.activePlanId)
        return CookingRuntimeRules(rows, loadKitchen(mealId), meal.status, plan?.state, plan?.kitchenSnapshot,
            loadOffsets(meal.activePlanId), owners, memberId).startBlockedReason(selected)
    }

    @Transactional
    internal fun dualCompleteTask(mealId: Long, taskId: Long, expectedVersion: Long, owners: Map<Long, Long>, memberId: Long) {
        val meal = lockMeal(mealId)
        require(meal.status == "COOKING") { "本餐尚未开始制作" }
        val task = task(loadTasks(mealId), taskId, expectedVersion)
        require(owners[taskId] == memberId && task.state == "RUNNING") { "只能完成本人正在执行的步骤" }
        markCompleted(task.id, clock.instant())
        updateMealAfterCompletion(mealId)
    }

    /** A takeover reconciles physical state explicitly; the caller records the previous execution fact. */
    @Transactional
    internal fun dualReconcileTask(mealId: Long, taskId: Long, decision: String) {
        val meal = lockMeal(mealId)
        require(meal.status == "COOKING") { "本餐尚未开始制作" }
        val selected = loadTasks(mealId).firstOrNull { it.id == taskId } ?: throw NoSuchElementException("步骤不存在")
        require(selected.state == "RUNNING") { "步骤状态已变化，请重新核对" }
        when (decision) {
            "COMPLETE" -> { markCompleted(taskId, clock.instant()); updateMealAfterCompletion(mealId) }
            "RESET" -> {
                jdbc.update("UPDATE cooking_tasks SET state='NOT_STARTED',actual_started_at=NULL,actual_started_epoch_millis=NULL,version=version+1 WHERE id=?", taskId)
                jdbc.update("UPDATE meals SET version=version+1 WHERE id=?", mealId)
            }
            else -> throw IllegalArgumentException("进行中的任务须明确选择完成或停止后重做")
        }
    }
    @Transactional
    fun propose(mealId: Long, input: ProposeScheduleInput): ScheduleView {
        val meal = lockMeal(mealId)
        require(meal.status == "READY" || meal.status == "COOKING") { "只有备妥或正在制作的聚餐可排程" }
        checkMealVersion(meal, input.expectedMealVersion)
        if (meal.status == "READY") snapshotTasks(mealId)
        val kitchen = loadKitchen(mealId)
        val rows = loadTasks(mealId)
        require(rows.isNotEmpty()) { "菜单中没有可排程步骤" }
        val now = clock.instant()
        val inputTasks = rows.map { it.toScheduleTask(now) }
        if (inputTasks.any { it.state == "RUNNING" && it.remainingSeconds == 0 }) throw Conflict("有正在执行的步骤已到检查时间，请先检查并确认完成，再重排剩余任务")
        val result = scheduler.solve(inputTasks, kitchen, input.mode.uppercase())
        val nextVersion = jdbc.queryForObject("SELECT COALESCE(MAX(plan_version),0)+1 FROM schedule_plans WHERE meal_id=?", Int::class.java, mealId)!!
        val planId = insert("INSERT INTO schedule_plans(meal_id,plan_version,based_on_meal_version,mode,solver_status,plan_state,estimated_finish_seconds,kitchen_snapshot,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
            mealId, nextVersion, meal.version, input.mode.uppercase(), result.status, "PROPOSED", result.finishSeconds, kitchen.snapshot(), wall(now))
        result.tasks.forEach { jdbc.update("INSERT INTO schedule_plan_tasks(plan_id,cooking_task_id,start_offset_seconds,end_offset_seconds) VALUES(?,?,?,?)", planId, it.taskId, it.startSeconds, it.endSeconds) }
        events.publishAfterCommit(mealId, "PLAN_PROPOSED")
        return view(mealId, planId)
    }

    @Transactional
    fun adopt(mealId: Long, planId: Long, input: AdoptScheduleInput): ScheduleView {
        val meal = lockMeal(mealId)
        checkMealVersion(meal, input.expectedMealVersion)
        require(meal.status == "READY" || meal.status == "COOKING") { "当前聚餐不可采用排程" }
        val plan = jdbc.query("SELECT based_on_meal_version,solver_status,plan_state,kitchen_snapshot FROM schedule_plans WHERE id=? AND meal_id=? FOR UPDATE", { rs, _ -> PlanCheck(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)) }, planId, mealId).firstOrNull() ?: throw NoSuchElementException("排程方案不存在")
        if (plan.mealVersion != meal.version) throw Conflict("该方案基于旧版聚餐，请重新排程")
        require(plan.solverStatus in setOf("OPTIMAL", "FEASIBLE")) { "无可行排程，不能采用" }
        require(plan.state == "PROPOSED") { "该排程方案不能重复采用" }
        if (plan.kitchenSnapshot != loadKitchen(mealId).snapshot()) throw Conflict("厨房设备已变化，请重新排程")
        val now = wall(clock.instant())
        jdbc.update("UPDATE schedule_plans SET plan_state='SUPERSEDED' WHERE meal_id=? AND plan_state='ACTIVE'", mealId)
        jdbc.update("UPDATE schedule_plans SET plan_state='ACTIVE',adopted_at=? WHERE id=?", now, planId)
        jdbc.update("UPDATE meals SET active_plan_id=?,schedule_anchor_at=?,version=version+1 WHERE id=?", planId, if (meal.status == "COOKING") now else null, mealId)
        events.publishAfterCommit(mealId, "PLAN_ADOPTED")
        return view(mealId, planId)
    }

    @Transactional(readOnly = true)
    fun active(mealId: Long): ScheduleView = view(mealId, getMeal(mealId).activePlanId)

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    fun proposal(mealId: Long, planId: Long): ScheduleView {
        val baseVersion = jdbc.query(
            "SELECT based_on_meal_version FROM schedule_plans WHERE id=? AND meal_id=? AND plan_state='PROPOSED'",
            { rs, _ -> rs.getLong(1) }, planId, mealId,
        ).singleOrNull() ?: throw NoSuchElementException("该排程提案已不可用，请重新生成。")
        return view(mealId, planId).copy(mealVersion = baseVersion)
    }

    /** This outer transaction includes the existing FIFO inventory transaction and the first actual task. */
    @Transactional
    fun startCooking(mealId: Long, input: CookingStartInput): CookingOperationReceipt {
        meals.lockFoodCatalog()
        val meal = lockMeal(mealId)
        val hash = requestHash("START_MEAL", null, input)
        replay(mealId, input.operationKey, hash)?.let { return it }
        checkMealVersion(meal, input.expectedMealVersion)
        require(meal.status == "READY" && meal.activePlanId != null) { "请先备妥本餐并采用排程" }
        val plan = loadPlan(mealId, meal.activePlanId)
        val tasks = loadTasks(mealId)
        val rules = rules(mealId, meal.copy(status = "COOKING"), plan, tasks, loadOffsets(meal.activePlanId))
        val first = rules.candidate() ?: throw Conflict(rules.blockedSummary() ?: "当前没有可以开始的步骤，请重新排程")
        meals.startCooking(mealId, StartCookingInput(input.operationKey))
        val now = clock.instant()
        markStarted(first.id, now)
        // MealService already increments the meal version for this same atomic operation.
        jdbc.update("UPDATE meals SET schedule_anchor_at=? WHERE id=?", wall(now), mealId)
        return record(mealId, input.operationKey, hash, "START_MEAL", null, first.id, "已经开始本餐：${first.dishName} · ${first.shortTitle ?: "步骤 ${first.stepOrder}"}", "TASK_STARTED")
    }

    @Transactional
    fun startTask(mealId: Long, taskId: Long, input: TaskActionInput): ScheduleView {
        val meal = lockMeal(mealId)
        val hash = requestHash("START", taskId, input)
        input.operationKey?.let { replay(mealId, it, hash)?.let { receipt -> return receipt.schedule } }
        input.expectedMealVersion?.let { checkMealVersion(meal, it) }
        val tasks = loadTasks(mealId)
        val task = task(tasks, taskId, input.expectedVersion)
        val blocked = rules(mealId, meal, loadPlan(mealId, meal.activePlanId), tasks, loadOffsets(meal.activePlanId)).startBlockedReason(task)
        require(blocked == null) { blocked!! }
        markStarted(task.id, clock.instant())
        jdbc.update("UPDATE meals SET version=version+1 WHERE id=?", mealId)
        if (input.operationKey != null) return record(mealId, input.operationKey, hash, "START", null, task.id, "已开始${task.dishName}的当前步骤", "TASK_STARTED").schedule
        events.publishAfterCommit(mealId, "TASK_STARTED")
        return view(mealId, meal.activePlanId)
    }

    @Transactional
    fun completeTask(mealId: Long, taskId: Long, input: TaskActionInput): ScheduleView {
        val meal = lockMeal(mealId)
        val hash = requestHash("COMPLETE", taskId, input)
        input.operationKey?.let { replay(mealId, it, hash)?.let { receipt -> return receipt.schedule } }
        input.expectedMealVersion?.let { checkMealVersion(meal, it) }
        require(meal.status == "COOKING") { "本餐尚未开始制作" }
        val task = task(loadTasks(mealId), taskId, input.expectedVersion)
        require(task.state == "RUNNING") { "只能完成正在执行的步骤" }
        markCompleted(task.id, clock.instant())
        updateMealAfterCompletion(mealId)
        if (input.operationKey != null) return record(mealId, input.operationKey, hash, "COMPLETE", task.id, null, "当前步骤已完成", "TASK_COMPLETED").schedule
        events.publishAfterCommit(mealId, "TASK_COMPLETED")
        return view(mealId, meal.activePlanId)
    }

    @Transactional
    fun advance(mealId: Long, input: CookingAdvanceInput): CookingOperationReceipt {
        val meal = lockMeal(mealId)
        val hash = requestHash("ADVANCE", input.taskId, input)
        replay(mealId, input.operationKey, hash)?.let { return it }
        checkMealVersion(meal, input.expectedMealVersion)
        require(meal.status == "COOKING") { "本餐尚未开始制作或已经完成" }
        val task = task(loadTasks(mealId), input.taskId, input.expectedTaskVersion)
        require(task.state == "RUNNING") { "只能完成正在执行的步骤" }
        val now = clock.instant()
        markCompleted(task.id, now)
        val updatedTasks = loadTasks(mealId)
        val runtime = rules(mealId, meal, loadPlan(mealId, meal.activePlanId), updatedTasks, loadOffsets(meal.activePlanId))
        val next = if (input.startNext) runtime.candidate() else null
        next?.let { markStarted(it.id, now) }
        updateMealAfterCompletion(mealId)
        val message = when {
            updatedTasks.all { it.state == "COMPLETED" } -> "本餐所有步骤已完成"
            next != null -> "已完成当前步骤，继续${next.dishName}：${next.shortTitle ?: "步骤 ${next.stepOrder}"}"
            !input.startNext -> "当前步骤已完成"
            else -> "当前步骤已完成。${runtime.blockedSummary() ?: "暂时没有可开始的步骤"}"
        }
        return record(mealId, input.operationKey, hash, "ADVANCE", task.id, next?.id, message, "TASK_ADVANCED")
    }

    @Transactional(readOnly = true)
    fun operation(mealId: Long, operationKey: String): CookingOperationReceipt {
        validateKey(operationKey)
        getMeal(mealId)
        return jdbc.query("SELECT receipt_json FROM cooking_operations WHERE meal_id=? AND operation_key=?", { rs, _ -> readReceipt(rs.getString(1)) }, mealId, operationKey).firstOrNull() ?: throw NoSuchElementException("此做饭操作尚未完成，请重试原操作")
    }

    private fun replay(mealId: Long, operationKey: String, hash: String): CookingOperationReceipt? {
        validateKey(operationKey)
        val stored = jdbc.query("SELECT request_hash,receipt_json FROM cooking_operations WHERE meal_id=? AND operation_key=?", { rs, _ -> rs.getString(1) to rs.getString(2) }, mealId, operationKey).firstOrNull() ?: return null
        if (stored.first != hash) throw Conflict("操作标识已用于其他做饭请求，请刷新后重试", "OPERATION_KEY_REUSED")
        return readReceipt(stored.second)
    }
    private fun readReceipt(serialized: String): CookingOperationReceipt {
        val receipt = json.readValue(serialized, CookingOperationReceipt::class.java)
        // Jackson may normalize OffsetDateTime to its context timezone. Preserve the API's explicit
        // Shanghai representation and the original instant/nanoseconds on both replay entry points.
        val snapshot = receipt.schedule
        return receipt.copy(schedule = snapshot.copy(serverNow = snapshot.serverNow?.atZoneSameInstant(COOKING_ZONE)?.toOffsetDateTime()))
    }
    private fun record(mealId: Long, key: String, hash: String, action: String, completed: Long?, started: Long?, message: String, event: String): CookingOperationReceipt {
        val result = CookingOperationReceipt(key, action, completed, started, message, view(mealId, getMeal(mealId).activePlanId))
        jdbc.update("INSERT INTO cooking_operations(meal_id,operation_key,request_hash,action,receipt_json,created_epoch_millis) VALUES(?,?,?,?,?,?)", mealId, key, hash, action, json.writeValueAsString(result), clock.instant().toEpochMilli())
        events.publishAfterCommit(mealId, event)
        return result
    }
    private fun validateKey(key: String) { require(key.isNotBlank() && key.length <= 80) { "操作标识不能为空且不得超过 80 字符" } }
    private fun requestHash(action: String, taskId: Long?, input: Any): String = MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(listOf(action, taskId, input))).joinToString("") { "%02x".format(it) }
    private fun checkMealVersion(meal: MealRow, expected: Long) { if (meal.version != expected) throw Conflict("聚餐状态已变化，请刷新后重试", "MEAL_VERSION_CONFLICT") }
    private fun task(tasks: List<CookingTaskSnapshot>, id: Long, expected: Long): CookingTaskSnapshot {
        val found = tasks.firstOrNull { it.id == id } ?: throw NoSuchElementException("步骤不存在")
        if (found.version != expected) throw Conflict("步骤状态已变化，请刷新后重试", "TASK_VERSION_CONFLICT")
        return found
    }
    private fun markStarted(taskId: Long, now: Instant) { jdbc.update("UPDATE cooking_tasks SET state='RUNNING',actual_started_at=?,actual_started_epoch_millis=?,version=version+1 WHERE id=?", wall(now), now.toEpochMilli(), taskId) }
    private fun markCompleted(taskId: Long, now: Instant) { jdbc.update("UPDATE cooking_tasks SET state='COMPLETED',actual_completed_at=?,actual_completed_epoch_millis=?,version=version+1 WHERE id=?", wall(now), now.toEpochMilli(), taskId) }
    private fun updateMealAfterCompletion(mealId: Long) {
        val left = jdbc.queryForObject("SELECT COUNT(*) FROM cooking_tasks WHERE meal_id=? AND state<>'COMPLETED'", Int::class.java, mealId)!!
        jdbc.update("UPDATE meals SET status=?,version=version+1 WHERE id=?", if (left == 0) "COMPLETED" else "COOKING", mealId)
    }

    private fun snapshotTasks(mealId: Long) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM cooking_tasks WHERE meal_id=?", Int::class.java, mealId)!! > 0) return
        val inserted = jdbc.update("""INSERT INTO cooking_tasks(meal_id,menu_item_id,recipe_id,recipe_step_id,step_order,dish_name,instruction_text,duration_seconds,active_cook,equipment_type,continuous_group,depends_on_orders,reminder_note,short_title,heat_level,technique,completion_criteria,troubleshooting,safety_note,min_duration_seconds,max_duration_seconds)
            SELECT mi.meal_id,mi.id,r.id,rs.id,rs.step_order,r.name,rs.instruction_text,rs.duration_seconds,rs.active_cook,rs.equipment_type,rs.continuous_group,rs.depends_on_orders,rs.reminder_note,rs.short_title,rs.heat_level,rs.technique,rs.completion_criteria,rs.troubleshooting,rs.safety_note,rs.min_duration_seconds,rs.max_duration_seconds
            FROM menu_items mi JOIN recipes r ON r.id=mi.recipe_id JOIN recipe_steps rs ON rs.recipe_id=r.id WHERE mi.meal_id=?""", mealId)
        require(inserted > 0) { "菜谱缺少结构化步骤，不能排程" }
    }

    private fun view(mealId: Long, planId: Long?, owners: Map<Long, Long>? = null, memberId: Long? = null): ScheduleView {
        val meal = getMeal(mealId)
        val plan = loadPlan(mealId, planId)
        val offsets = loadOffsets(planId)
        val now = clock.instant()
        val rows = loadTasks(mealId)
        val kitchen = if (plan == null && rows.isEmpty()) KitchenCapacity(0, 0, 0, 0, 0) else loadKitchen(mealId)
        val runtime = CookingRuntimeRules(rows, kitchen, meal.status, plan?.state, plan?.kitchenSnapshot, offsets, owners, memberId)
        val tasks = rows.map { task ->
            val offset = offsets[task.id]
            val blocked = runtime.startBlockedReason(task)
            CookingTaskView(task.id, task.dishName, task.stepOrder, task.instruction, task.durationSeconds,
                task.remaining(now), task.activeCook, task.equipmentType, task.reminderNote, task.state, task.version,
                task.actualStartedAt, task.actualCompletedAt, offset?.first, offset?.second, blocked == null, blocked, task.dependsOnOrders,
                task.shortTitle, task.heatLevel, task.technique, task.completionCriteria, task.troubleshooting, task.safetyNote,
                task.minDurationSeconds, task.maxDurationSeconds, task.continuousGroup,
                task.startInstant?.toEpochMilli(), task.completeInstant?.toEpochMilli(), task.startInstant?.plusSeconds(task.durationSeconds.toLong())?.toEpochMilli(),
                if (task.startedEpochMillis != null) "EPOCH" else if (task.actualStartedAt != null) "LEGACY_LOCAL" else "NOT_STARTED", task.menuItemId)
        }.sortedWith(compareBy({ it.plannedStartSeconds ?: Int.MAX_VALUE }, { it.dishName }, { it.stepOrder }, { it.id }))
        val byId = tasks.associateBy { it.id }
        fun runningAction(task: CookingTaskView): CookingActionView {
            val legacy = if (task.timerSource == "LEGACY_LOCAL") "历史记录按北京时间估算；请以实际状态为准。" else ""
            return when {
                task.activeCook -> CookingActionView(task, "COMPLETE", "完成并继续", true, legacy.takeIf { it.isNotEmpty() })
                task.remainingSeconds == 0 -> CookingActionView(task, "CHECK", "检查后完成并继续", true, "${legacy}计时已到，请按完成标准检查；时间到不代表食物已经完成")
                else -> CookingActionView(task, "WAIT", "检查完成后继续", true, "${legacy}到时请检查${task.dishName}，也可在实际完成后手动结束此步骤")
            }
        }
        val executableContext = meal.status == "COOKING" && plan?.state == "ACTIVE"
        val running = tasks.filter { it.state == "RUNNING" && (owners == null || owners[it.id] == memberId) }
        val candidate = if (executableContext) runtime.candidate() else null
        val current = if (!executableContext) null else running.firstOrNull { it.activeCook }?.let(::runningAction)
            ?: running.filter { !it.activeCook && it.remainingSeconds == 0 }.minByOrNull { it.dueAtEpochMillis ?: Long.MAX_VALUE }?.let(::runningAction)
            ?: candidate?.let { CookingActionView(byId.getValue(it.id), "START", "开始当前步骤", true) }
            ?: running.filter { !it.activeCook }.minByOrNull { it.dueAtEpochMillis ?: Long.MAX_VALUE }?.let(::runningAction)
        val next = current?.let { action -> runtime.afterCompletion(action.task.id) }?.let {
            CookingActionView(byId.getValue(it.id), "START", "接下来", false, "当前步骤实际完成后，系统会再次检查依赖与厨具占用")
        }
        val waiting = if (executableContext) running.filter { !it.activeCook && it.id != current?.task?.id }.map(::runningAction) else emptyList()
        val blocked = when {
            plan?.solverStatus == "INFEASIBLE" -> runtime.missingEquipmentReason() ?: "当前步骤依赖与厨具无法排出可行的计划。"
            current == null || current.action == "WAIT" -> runtime.blockedSummary()
            else -> null
        }
        val localNow = wall(now)
        val suggestedStart = if (meal.status == "READY" && meal.serveAt != null && plan?.finishSeconds != null) meal.serveAt.minusSeconds(plan.finishSeconds.toLong()) else null
        val estimatedFinish = if (meal.status == "COOKING" && plan?.finishSeconds != null) (if (plan.state == "PROPOSED") localNow else meal.anchorAt)?.plusSeconds(plan.finishSeconds.toLong()) else null
        val lateness = if (estimatedFinish != null && meal.serveAt != null) Duration.between(meal.serveAt, estimatedFinish).seconds.coerceAtLeast(0) else null
        return ScheduleView(mealId, meal.version, planId, plan?.version, plan?.mode, plan?.solverStatus, plan?.state, plan?.finishSeconds,
            meal.anchorAt, meal.serveAt, suggestedStart, estimatedFinish, lateness, plan?.kitchenSnapshot, tasks,
            current, next, waiting, blocked, now.atZone(COOKING_ZONE).toOffsetDateTime(), now.toEpochMilli(), tasks.count { it.state == "COMPLETED" }, tasks.size,
            kitchenChanged = plan != null && plan.kitchenSnapshot != kitchen.snapshot())
    }

    private fun rules(mealId: Long, meal: MealRow, plan: Plan?, tasks: List<CookingTaskSnapshot>, offsets: Map<Long, Pair<Int, Int>>) = CookingRuntimeRules(tasks, loadKitchen(mealId), meal.status, plan?.state, plan?.kitchenSnapshot, offsets)
    private fun loadPlan(mealId: Long, planId: Long?): Plan? = planId?.let { id -> jdbc.query("SELECT plan_version,mode,solver_status,plan_state,estimated_finish_seconds,kitchen_snapshot FROM schedule_plans WHERE id=? AND meal_id=?", { rs, _ -> Plan(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5).takeUnless { rs.wasNull() }, rs.getString(6)) }, id, mealId).firstOrNull() }
    private fun loadOffsets(planId: Long?): Map<Long, Pair<Int, Int>> = planId?.let { id -> jdbc.query("SELECT cooking_task_id,start_offset_seconds,end_offset_seconds FROM schedule_plan_tasks WHERE plan_id=?", { rs, _ -> rs.getLong(1) to (rs.getInt(2) to rs.getInt(3)) }, id).toMap() }.orEmpty()
    private fun loadTasks(mealId: Long): List<CookingTaskSnapshot> = jdbc.query("SELECT * FROM cooking_tasks WHERE meal_id=? ORDER BY menu_item_id,step_order", { rs, _ ->
        CookingTaskSnapshot(rs.getLong("id"), rs.getLong("menu_item_id"), rs.getInt("step_order"), rs.getString("dish_name"), rs.getString("instruction_text"),
            rs.getInt("duration_seconds"), rs.getBoolean("active_cook"), rs.getString("equipment_type"), rs.getString("continuous_group"), rs.getString("depends_on_orders").orEmpty().split(',').mapNotNull(String::toIntOrNull),
            rs.getString("reminder_note"), rs.getString("state"), rs.getObject("actual_started_at", LocalDateTime::class.java), rs.getObject("actual_completed_at", LocalDateTime::class.java), rs.getLong("version"),
            rs.longOrNull("actual_started_epoch_millis"), rs.longOrNull("actual_completed_epoch_millis"), rs.getString("short_title"), rs.getString("heat_level"), rs.getString("technique"),
            rs.getString("completion_criteria"), rs.getString("troubleshooting"), rs.getString("safety_note"), rs.intOrNull("min_duration_seconds"), rs.intOrNull("max_duration_seconds"))
    }, mealId)
    private fun loadKitchen(mealId: Long): KitchenCapacity = jdbc.query("SELECT stove_burners,woks,steamers,rice_cookers,ovens FROM kitchen_configs WHERE workspace_id=(SELECT workspace_id FROM meals WHERE id=?) ORDER BY id LIMIT 1", { rs, _ -> KitchenCapacity(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5)) }, mealId).firstOrNull() ?: throw IllegalArgumentException("请先配置厨房设备")
    private fun lockMeal(id: Long): MealRow = mealRow(id, true)
    private fun getMeal(id: Long): MealRow = mealRow(id, false)
    private fun mealRow(id: Long, lock: Boolean): MealRow = jdbc.query("SELECT status,version,active_plan_id,schedule_anchor_at,serve_at,workspace_id FROM meals WHERE id=?${if (lock) " FOR UPDATE" else ""}", { rs, _ -> MealRow(rs.getString(1), rs.getLong(2), rs.getLong(3).takeUnless { rs.wasNull() }, rs.getObject(4, LocalDateTime::class.java), rs.getObject(5, LocalDateTime::class.java), rs.getLong(6)) }, id).firstOrNull() ?: throw NoSuchElementException("聚餐不存在")
    private fun ResultSet.longOrNull(name: String) = getLong(name).takeUnless { wasNull() }
    private fun ResultSet.intOrNull(name: String) = getInt(name).takeUnless { wasNull() }
    private fun wall(now: Instant): LocalDateTime = LocalDateTime.ofInstant(now, COOKING_ZONE)
    private fun insert(sql: String, vararg values: Any?): Long { val holder = GeneratedKeyHolder(); jdbc.update({ connection -> connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS).apply { values.forEachIndexed { index, value -> setObject(index + 1, value) } } }, holder); return requireNotNull(holder.key).toLong() }
    private data class MealRow(val status: String, val version: Long, val activePlanId: Long?, val anchorAt: LocalDateTime?, val serveAt: LocalDateTime?, val workspaceId: Long)
    private data class Plan(val version: Int, val mode: String, val solverStatus: String, val state: String, val finishSeconds: Int?, val kitchenSnapshot: String)
    private data class PlanCheck(val mealVersion: Long, val solverStatus: String, val state: String, val kitchenSnapshot: String)
}


