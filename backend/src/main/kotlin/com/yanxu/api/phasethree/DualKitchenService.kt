package com.yanxu.api.phasethree

import com.yanxu.api.ops.WorkspaceRequestContext
import com.yanxu.api.phaseone.PersonAppearance
import com.yanxu.api.phasetwo.Conflict
import com.yanxu.api.phasetwo.MealService
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.support.GeneratedKeyHolder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.annotation.Isolation
import org.springframework.web.server.ResponseStatusException
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.Statement
import java.time.Clock

/** Kitchen operators are separate from the meal's dining participants. */
@Service
class DualKitchenService(private val jdbc: JdbcTemplate, private val events: CookingEvents, private val clock: Clock,
                         private val cooking: CookingService, private val json: JsonMapper, private val meals: MealService) {
    private val random = SecureRandom()
    private val secretPattern = Regex("^[0-9a-f]{64}$")
    private val codePattern = Regex("^[0-9]{6}$")
    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    private fun validateIdentity(identity: KitchenIdentityInput) {
        require(identity.displayName.trim().isNotEmpty() && identity.displayName.trim().length <= 80) { "请输入 1–80 字的称呼" }
        require(identity.avatarKey in PersonAppearance.avatarKeys) { "请选择有效头像" }
        require(secretPattern.matches(identity.deviceSecret)) { "设备凭据格式无效" }
    }
    private fun insert(sql: String, vararg values: Any?): Long {
        val keys = GeneratedKeyHolder()
        jdbc.update({ connection -> connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS).apply {
            values.forEachIndexed { index, value -> setObject(index + 1, value) }
        } }, keys)
        return requireNotNull(keys.key).toLong()
    }
    private data class MealLock(val status: String, val version: Long, val mode: String, val workspaceId: Long)
    private fun lockMeal(mealId: Long): MealLock = jdbc.query(
        "SELECT status,version,cooking_mode,workspace_id FROM meals WHERE id=? FOR UPDATE",
        { rs, _ -> MealLock(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getLong(4)) }, mealId,
    ).firstOrNull() ?: throw NoSuchElementException("聚餐不存在")
    private data class Session(val id: Long, val state: String, val revision: Long, val structure: Long, val proposal: Long?)
    private fun session(mealId: Long, lock: Boolean = false, member: Long? = null): Session {
        val filter = if (member == null) "open_meal_id=?" else "meal_id=? AND id=(SELECT session_id FROM kitchen_members WHERE id=?)"
        val args = if (member == null) arrayOf(mealId) else arrayOf(mealId, member)
        return jdbc.query(
            "SELECT id,state,revision,structure_revision,proposed_plan_id FROM kitchen_sessions WHERE $filter${if (lock) " FOR UPDATE" else ""}",
            { rs, _ -> Session(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getLong(4), rs.getLong(5).takeUnless { rs.wasNull() }) }, *args,
        ).firstOrNull() ?: throw NoSuchElementException("双人厨房不存在")
    }
    internal fun memberFor(mealId: Long, secret: String?): Long {
        if (secret == null || !secretPattern.matches(secret)) throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "请先恢复厨房成员身份")
        return jdbc.query("""SELECT m.id FROM kitchen_device_sessions d JOIN kitchen_members m ON m.id=d.member_id
            JOIN kitchen_sessions s ON s.id=d.session_id WHERE s.meal_id=? AND d.secret_hash=? AND d.revoked=FALSE AND m.state='ACTIVE'""",
            { rs, _ -> rs.getLong(1) }, mealId, digest(secret)).firstOrNull()
            ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "厨房成员身份无效或已退出")
    }
    private fun memberIncludingLeft(mealId: Long, secret: String?): Pair<Long, String> {
        if (secret == null || !secretPattern.matches(secret)) throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "请先恢复厨房成员身份")
        return jdbc.query("""SELECT m.id,m.state FROM kitchen_device_sessions d JOIN kitchen_members m ON m.id=d.member_id
            JOIN kitchen_sessions s ON s.id=d.session_id WHERE s.meal_id=? AND d.secret_hash=? AND d.revoked=FALSE""",
            { rs, _ -> rs.getLong(1) to rs.getString(2) }, mealId, digest(secret)).firstOrNull()
            ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "厨房成员身份无效")
    }
    private fun notify(mealId: Long, sessionId: Long) {
        jdbc.update("UPDATE kitchen_sessions SET revision=revision+1 WHERE id=?", sessionId)
        events.publishAfterCommit(mealId, "KITCHEN_CHANGED")
    }
    private fun issueCode(sessionId: Long): Pair<String, Long> {
        repeat(40) {
            val code = "%06d".format(random.nextInt(1_000_000))
            val hash = digest(code)
            if (jdbc.queryForObject("SELECT COUNT(*) FROM kitchen_sessions WHERE invite_hash=?", Int::class.java, hash) == 0) {
                val expiry = clock.instant().toEpochMilli() + 15 * 60 * 1000
                jdbc.update("UPDATE kitchen_sessions SET invite_hash=?,invite_expires_epoch_millis=?,invite_failures=0 WHERE id=?", hash, expiry, sessionId)
                return code to expiry
            }
        }
        throw IllegalStateException("暂时无法生成加入码")
    }
    @Transactional
    fun create(mealId: Long, input: CreateKitchenInput): KitchenCreateResult {
        validateIdentity(input.identity)
        val meal = lockMeal(mealId)
        require(meal.status == "READY") { "请先备齐食材，再开启双人厨房" }
        if (meal.mode == "DUAL") {
            return renewInvite(mealId, input.identity.deviceSecret)
        }
        if (meal.version != input.expectedMealVersion) throw Conflict("聚餐已变化，请刷新后再开启", "MEAL_VERSION_CONFLICT")
        val now = clock.instant().toEpochMilli()
        val s = insert("INSERT INTO kitchen_sessions(meal_id,created_epoch_millis) VALUES(?,?)", mealId, now)
        val member = insert("INSERT INTO kitchen_members(session_id,role,display_name,avatar_key,created_epoch_millis) VALUES(?,?,?,?,?)",
            s, "HOST", input.identity.displayName.trim(), input.identity.avatarKey, now)
        insert("INSERT INTO kitchen_device_sessions(session_id,member_id,secret_hash,created_epoch_millis) VALUES(?,?,?,?)", s, member, digest(input.identity.deviceSecret), now)
        jdbc.update("UPDATE meals SET cooking_mode='DUAL',version=version+1 WHERE id=?", mealId)
        val (code, expires) = issueCode(s)
        events.disconnectAfterCommit(mealId)
        notify(mealId, s)
        return KitchenCreateResult(view(mealId, member), code, expires)
    }
    @Transactional
    fun renewInvite(mealId: Long, secret: String?): KitchenCreateResult {
        lockMeal(mealId)
        val room = session(mealId, true)
        val member = memberFor(mealId, secret)
        requireHost(member)
        require(room.state == "LOBBY" && memberIds(room.id).size == 1) { "只有等待搭档时可以生成邀请码" }
        val (code, expiry) = issueCode(room.id)
        notify(mealId, room.id)
        return KitchenCreateResult(view(mealId, member), code, expiry)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun join(input: JoinKitchenInput): KitchenView {
        validateIdentity(input.identity)
        val normalized = input.code.filterNot(Char::isWhitespace)
        require(codePattern.matches(normalized)) { "请输入六位加入码" }
        val secretHash = digest(input.identity.deviceSecret)
        val recovered = jdbc.query("""SELECT s.meal_id,m.id FROM kitchen_device_sessions d JOIN kitchen_members m ON m.id=d.member_id
            JOIN kitchen_sessions s ON s.id=d.session_id WHERE d.secret_hash=? AND d.revoked=FALSE AND m.state='ACTIVE'""",
            { rs, _ -> rs.getLong(1) to rs.getLong(2) }, secretHash).firstOrNull()
        if (recovered != null) return view(recovered.first, recovered.second)
        val mealId = jdbc.query("SELECT meal_id FROM kitchen_sessions WHERE invite_hash=?", { rs, _ -> rs.getLong(1) }, digest(normalized)).firstOrNull()
            ?: throw NoSuchElementException("加入码无效或已过期")
        lockMeal(mealId)
        val s = session(mealId, true)
        // Re-read the device, invite and seat under locks so a concurrent successful join is visible.
        val joined = jdbc.query("""SELECT m.id FROM kitchen_device_sessions d JOIN kitchen_members m ON m.id=d.member_id
            WHERE d.session_id=? AND d.secret_hash=? AND d.revoked=FALSE AND m.state='ACTIVE' FOR UPDATE""",
            { rs, _ -> rs.getLong(1) }, s.id, secretHash).firstOrNull()
        if (joined != null) return view(mealId, joined)
        val valid = jdbc.queryForObject("SELECT COUNT(*) FROM kitchen_sessions WHERE id=? AND invite_hash=? AND invite_expires_epoch_millis>? FOR UPDATE", Int::class.java,
            s.id, digest(normalized), clock.instant().toEpochMilli()) == 1
        require(valid && s.state == "LOBBY") { "加入码无效或已过期" }
        val guest = jdbc.query("SELECT id FROM kitchen_members WHERE session_id=? AND role='GUEST' FOR UPDATE", { rs, _ -> rs.getLong(1) }, s.id).firstOrNull()
        if (guest != null) throw Conflict("厨房已满员", "KITCHEN_FULL")
        val now = clock.instant().toEpochMilli()
        val member = insert("INSERT INTO kitchen_members(session_id,role,display_name,avatar_key,created_epoch_millis) VALUES(?,?,?,?,?)",
            s.id, "GUEST", input.identity.displayName.trim(), input.identity.avatarKey, now)
        insert("INSERT INTO kitchen_device_sessions(session_id,member_id,secret_hash,created_epoch_millis) VALUES(?,?,?,?)", s.id, member, secretHash, now)
        notify(mealId, s.id)
        return view(mealId, member)
    }
    @Transactional(readOnly = true)
    fun current(mealId: Long, secret: String?): KitchenView = view(mealId, memberFor(mealId, secret))

    @Transactional(readOnly = true)
    fun recovery(mealId: Long, secret: String?): KitchenView = view(mealId, memberIncludingLeft(mealId, secret).first)

    @Transactional(readOnly = true)
    fun operation(mealId: Long, secret: String?, key: String): KitchenView {
        validateOperationKey(key)
        val member = memberIncludingLeft(mealId, secret).first
        val s = session(mealId, member = member)
        val count = jdbc.queryForObject("SELECT COUNT(*) FROM kitchen_operations WHERE session_id=? AND member_id=? AND operation_key=?", Int::class.java, s.id, member, key) ?: 0
        if (count == 0) throw NoSuchElementException("操作尚未记录，请重试原请求")
        return view(mealId, member)
    }

    private fun requireHost(memberId: Long) {
        if (jdbc.queryForObject("SELECT role FROM kitchen_members WHERE id=?", String::class.java, memberId) != "HOST")
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "只有发起人可以执行此操作")
    }
    private fun checkStructure(s: Session, expected: Long) {
        if (s.structure != expected) throw Conflict("分工或计划已变化，请刷新", "KITCHEN_STRUCTURE_CONFLICT")
    }
    private fun memberIds(sessionId: Long) = jdbc.query("SELECT id FROM kitchen_members WHERE session_id=? AND state='ACTIVE' ORDER BY id",
        { rs, _ -> rs.getLong(1) }, sessionId)
    private fun assignments(planId: Long): Map<Long, Long> = jdbc.query("SELECT task_id,member_id FROM kitchen_assignments WHERE plan_id=?",
        { rs, _ -> rs.getLong(1) to rs.getLong(2) }, planId).toMap()
    private fun validateOperationKey(key: String) { require(key.isNotBlank() && key.length <= 80) { "操作标识不能为空且不得超过 80 字符" } }
    private fun alreadyDone(sessionId: Long, member: Long, key: String, hash: String): Boolean {
        validateOperationKey(key)
        val stored = jdbc.query("SELECT request_hash FROM kitchen_operations WHERE session_id=? AND member_id=? AND operation_key=?",
            { rs, _ -> rs.getString(1) }, sessionId, member, key).firstOrNull() ?: return false
        if (stored != hash) throw Conflict("操作标识已用于其他请求", "OPERATION_KEY_REUSED")
        return true
    }
    private fun record(sessionId: Long, member: Long, key: String, hash: String, event: String, taskId: Long? = null) {
        val now = clock.instant().toEpochMilli()
        jdbc.update("INSERT INTO kitchen_operations(session_id,member_id,operation_key,request_hash,receipt_json,created_epoch_millis) VALUES(?,?,?,?,?,?)",
            sessionId, member, key, hash, json.writeValueAsString(mapOf("event" to event, "taskId" to taskId)), now)
        jdbc.update("INSERT INTO kitchen_audit(session_id,member_id,task_id,event_type,created_epoch_millis) VALUES(?,?,?,?,?)", sessionId, member, taskId, event, now)
    }

    @Transactional
    fun propose(mealId: Long, secret: String?, input: KitchenProposalInput): KitchenView {
        lockMeal(mealId)
        val member = memberFor(mealId, secret)
        val s = session(mealId, true)
        val assignmentKey = input.assignments?.toSortedMap()?.entries?.joinToString("|") { "${it.key}:${it.value}" }.orEmpty()
        val hash = digest("PROPOSE|${input.expectedStructureRevision}|${input.mode}|$assignmentKey")
        if (alreadyDone(s.id, member, input.operationKey, hash)) return view(mealId, member)
        checkStructure(s, input.expectedStructureRevision)
        require(s.state in setOf("LOBBY", "PROPOSED")) { "本餐已经开始或已采用计划" }
        val members = memberIds(s.id)
        require(members.size == 2) { "请等待搭档加入" }
        val proposed = cooking.proposeDual(mealId, input.mode, members, input.assignments)
        val planId = requireNotNull(proposed.schedule.planId)
        val earlierSuggestions = s.proposal?.let { plan -> jdbc.query("SELECT task_id,suggested_member_id FROM kitchen_assignments WHERE plan_id=?", { rs, _ -> rs.getLong(1) to rs.getLong(2) }, plan).toMap() }.orEmpty()
        proposed.owners.forEach { (taskId, owner) ->
            jdbc.update("INSERT INTO kitchen_assignments(session_id,plan_id,task_id,suggested_member_id,member_id) VALUES(?,?,?,?,?)", s.id, planId, taskId, earlierSuggestions[taskId] ?: owner, owner)
        }
        jdbc.update("DELETE FROM kitchen_confirmations WHERE session_id=?", s.id)
        jdbc.update("UPDATE kitchen_sessions SET state='PROPOSED',proposed_plan_id=?,structure_revision=structure_revision+1 WHERE id=?", planId, s.id)
        record(s.id, member, input.operationKey, hash, "PLAN_PROPOSED")
        notify(mealId, s.id)
        return view(mealId, member)
    }

    /** Refresh timings with the same owners. A pre-start two-person plan needs fresh confirmations. */
    @Transactional
    fun refreshEquipmentPlan(mealId: Long, secret: String?, input: KitchenRevisionInput): KitchenView {
        val meal = lockMeal(mealId)
        val member = memberFor(mealId, secret)
        requireHost(member)
        val room = session(mealId, true)
        val hash = digest("REFRESH_EQUIPMENT|${input.expectedStructureRevision}")
        if (alreadyDone(room.id, member, input.operationKey, hash)) return view(mealId, member)
        checkStructure(room, input.expectedStructureRevision)
        require(room.state in setOf("PROPOSED", "CONFIRMED", "COOKING")) { "当前没有可重排的双人计划" }
        val previous = requireNotNull(room.proposal) { "请先生成分工计划" }
        val members = memberIds(room.id)
        val owners = assignments(previous)
        val prior = cooking.dualProjection(mealId, previous, owners, member)
        require(prior.kitchenChanged) { "厨具未发生变化，请刷新当前计划" }
        val next = cooking.proposeDual(mealId, requireNotNull(prior.mode), members, owners).schedule
        require(next.solverStatus in setOf("OPTIMAL", "FEASIBLE")) {
            next.blockedReason ?: "当前厨具无法完成这份菜单，请检查厨房配置。"
        }
        val plan = requireNotNull(next.planId)
        jdbc.update("""INSERT INTO kitchen_assignments(session_id,plan_id,task_id,suggested_member_id,member_id,actual_member_id)
            SELECT session_id,?,task_id,suggested_member_id,member_id,actual_member_id FROM kitchen_assignments
            WHERE session_id=? AND plan_id=?""", plan, room.id, previous)
        val nextState = when {
            meal.status == "COOKING" -> "COOKING"
            members.size == 1 -> "CONFIRMED"
            else -> "PROPOSED"
        }
        if (nextState != "PROPOSED") cooking.adopt(mealId, plan, AdoptScheduleInput(meal.version))
        jdbc.update("DELETE FROM kitchen_confirmations WHERE session_id=?", room.id)
        // Owners and task IDs are unchanged, so outstanding handoffs follow the refreshed plan.
        jdbc.update("""UPDATE kitchen_handoffs SET plan_id=?,structure_revision=?,version=version+1
            WHERE session_id=? AND plan_id=? AND state='PENDING'""", plan, room.structure + 1, room.id, previous)
        jdbc.update("UPDATE kitchen_sessions SET state=?,proposed_plan_id=?,structure_revision=structure_revision+1 WHERE id=?",
            nextState, plan, room.id)
        record(room.id, member, input.operationKey, hash, "EQUIPMENT_REPLANNED")
        notify(mealId, room.id)
        return view(mealId, member)
    }

    @Transactional
    fun confirm(mealId: Long, secret: String?, input: KitchenRevisionInput): KitchenView {
        lockMeal(mealId); val member = memberFor(mealId, secret); val s = session(mealId, true)
        val hash = digest("CONFIRM|${input.expectedStructureRevision}")
        if (alreadyDone(s.id, member, input.operationKey, hash)) return view(mealId, member)
        checkStructure(s, input.expectedStructureRevision)
        require(s.state == "PROPOSED" && s.proposal != null) { "请先生成分工计划" }
        val solver = jdbc.queryForObject("SELECT solver_status FROM schedule_plans WHERE id=?", String::class.java, s.proposal)
        require(solver in setOf("FEASIBLE", "OPTIMAL")) { "计划不可行，不能确认" }
        jdbc.update("INSERT INTO kitchen_confirmations(session_id,member_id,structure_revision) VALUES(?,?,?) ON DUPLICATE KEY UPDATE structure_revision=VALUES(structure_revision)", s.id, member, s.structure)
        record(s.id, member, input.operationKey, hash, "PLAN_CONFIRMED")
        notify(mealId, s.id)
        return view(mealId, member)
    }

    @Transactional
    fun adopt(mealId: Long, secret: String?, input: KitchenRevisionInput): KitchenView {
        val meal = lockMeal(mealId); val member = memberFor(mealId, secret); requireHost(member); val s = session(mealId, true)
        val hash = digest("ADOPT|${input.expectedStructureRevision}")
        if (alreadyDone(s.id, member, input.operationKey, hash)) return view(mealId, member)
        checkStructure(s, input.expectedStructureRevision)
        val plan = s.proposal ?: throw IllegalArgumentException("请先生成分工计划")
        require(s.state == "PROPOSED") { "当前状态不能采用计划" }
        val confirmed = jdbc.queryForObject("SELECT COUNT(*) FROM kitchen_confirmations WHERE session_id=? AND structure_revision=?", Int::class.java, s.id, s.structure) ?: 0
        require(confirmed == 2 && memberIds(s.id).size == 2) { "请等待两位成员确认" }
        cooking.adopt(mealId, plan, AdoptScheduleInput(meal.version))
        jdbc.update("UPDATE kitchen_sessions SET state='CONFIRMED' WHERE id=?", s.id)
        record(s.id, member, input.operationKey, hash, "PLAN_ADOPTED")
        notify(mealId, s.id)
        return view(mealId, member)
    }

    @Transactional
    fun start(mealId: Long, secret: String?, input: KitchenStartInput): KitchenView {
        // Stock reconciliation and both cooking modes acquire the catalog lock before a meal row.
        meals.lockFoodCatalog()
        lockMeal(mealId); val member = memberFor(mealId, secret); requireHost(member); val s = session(mealId, true)
        val hash = digest("START|${input.expectedStructureRevision}")
        if (alreadyDone(s.id, member, input.operationKey, hash)) return view(mealId, member)
        checkStructure(s, input.expectedStructureRevision)
        require(s.state == "CONFIRMED") { "请先确认并采用双人计划" }
        cooking.dualStartMeal(mealId, input.operationKey)
        jdbc.update("UPDATE kitchen_sessions SET state='COOKING' WHERE id=?", s.id)
        record(s.id, member, input.operationKey, hash, "START_MEAL")
        notify(mealId, s.id)
        return view(mealId, member)
    }

    @Transactional
    fun taskAction(mealId: Long, taskId: Long, secret: String?, input: KitchenTaskInput, complete: Boolean): KitchenView {
        lockMeal(mealId); val member = memberFor(mealId, secret); val s = session(mealId, true)
        val action = if (complete) "COMPLETE" else "START"
        val hash = digest("$action|$taskId|${input.expectedStructureRevision}|${input.expectedTaskVersion}")
        if (alreadyDone(s.id, member, input.operationKey, hash)) return view(mealId, member)
        checkStructure(s, input.expectedStructureRevision)
        require(s.state == "COOKING" || (complete && s.state == "PAUSED")) { "本餐尚未开始、已暂停或已完成" }
        val planId = jdbc.queryForObject("SELECT active_plan_id FROM meals WHERE id=?", Long::class.java, mealId) ?: throw IllegalArgumentException("本餐没有已采用计划")
        val owners = assignments(planId)
        if (complete) cooking.dualCompleteTask(mealId, taskId, input.expectedTaskVersion, owners, member)
        else {
            val pending = jdbc.queryForObject("SELECT COUNT(*) FROM kitchen_handoffs WHERE plan_id=? AND task_id=? AND to_member_id=? AND state='PENDING'", Int::class.java, planId, taskId, member) ?: 0
            require(pending == 0) { "请先接收待处理交接" }
            cooking.dualStartTask(mealId, taskId, input.expectedTaskVersion, owners, member)
            jdbc.update("UPDATE kitchen_assignments SET actual_member_id=? WHERE plan_id=? AND task_id=?", member, planId, taskId)
        }
        record(s.id, member, input.operationKey, hash, if (complete) "TASK_COMPLETED" else "TASK_STARTED", taskId)
        if (complete) createAutomaticHandoffs(s, planId, taskId, member)
        if (jdbc.queryForObject("SELECT status FROM meals WHERE id=?", String::class.java, mealId) == "COMPLETED") jdbc.update("UPDATE kitchen_sessions SET state='COMPLETED' WHERE id=?", s.id)
        notify(mealId, s.id)
        return view(mealId, member)
    }

    private fun createAutomaticHandoffs(s: Session, planId: Long, completedTask: Long, member: Long) {
        val rows = jdbc.query("SELECT id,menu_item_id,step_order,depends_on_orders,state FROM cooking_tasks WHERE meal_id=(SELECT meal_id FROM kitchen_sessions WHERE id=?)",
            { rs, _ -> arrayOf(rs.getLong(1), rs.getLong(2), rs.getInt(3), rs.getString(4).orEmpty(), rs.getString(5)) }, s.id)
        val completed = rows.first { it[0] == completedTask }
        val owners = assignments(planId)
        rows.filter { it[1] == completed[1] && it[4] == "NOT_STARTED" }.forEach { target ->
            val dependencies = (target[3] as String).split(',').mapNotNull(String::toIntOrNull)
            val targetId = target[0] as Long
            val owner = owners[targetId]
            if ((completed[2] as Int) in dependencies && owner != null && owner != member && dependencies.all { dependency -> rows.any { it[1] == target[1] && it[2] == dependency && it[4] == "COMPLETED" } }) {
                val existing = jdbc.queryForObject("SELECT COUNT(*) FROM kitchen_handoffs WHERE plan_id=? AND task_id=? AND state IN ('PENDING','ACCEPTED')", Int::class.java, planId, targetId) ?: 0
                if (existing == 0) jdbc.update("INSERT INTO kitchen_handoffs(session_id,plan_id,task_id,from_member_id,to_member_id,kind,structure_revision,created_epoch_millis) VALUES(?,?,?,?,?,?,?,?)",
                    s.id, planId, targetId, member, owner, "DEPENDENCY", s.structure, clock.instant().toEpochMilli())
            }
        }
    }

    private data class Handoff(val id: Long, val planId: Long, val taskId: Long, val from: Long, val to: Long, val kind: String, val state: String, val structure: Long, val version: Long)
    private fun handoff(sessionId: Long, id: Long): Handoff = jdbc.query(
        "SELECT id,plan_id,task_id,from_member_id,to_member_id,kind,state,structure_revision,version FROM kitchen_handoffs WHERE session_id=? AND id=? FOR UPDATE",
        { rs, _ -> Handoff(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getString(6), rs.getString(7), rs.getLong(8), rs.getLong(9)) }, sessionId, id,
    ).firstOrNull() ?: throw NoSuchElementException("交接请求不存在")

    @Transactional
    fun requestHandoff(mealId: Long, secret: String?, input: KitchenHandoffCreateInput): KitchenView {
        lockMeal(mealId); val member = memberFor(mealId, secret); val s = session(mealId, true)
        val hash = digest("HANDOFF_REQUEST|${input.expectedStructureRevision}|${input.taskId}|${input.toMemberId}")
        if (alreadyDone(s.id, member, input.operationKey, hash)) return view(mealId, member)
        checkStructure(s, input.expectedStructureRevision)
        require(s.state == "COOKING" && input.toMemberId != member && input.toMemberId in memberIds(s.id)) { "请指定正在厨房中的搭档" }
        val planId = jdbc.queryForObject("SELECT active_plan_id FROM meals WHERE id=?", Long::class.java, mealId) ?: throw IllegalArgumentException("本餐没有已采用计划")
        require(assignments(planId)[input.taskId] == member) { "只能交接本人负责的步骤" }
        val target = jdbc.query("SELECT menu_item_id,continuous_group,state FROM cooking_tasks WHERE id=? AND meal_id=?", { rs, _ -> Triple(rs.getLong(1), rs.getString(2), rs.getString(3)) }, input.taskId, mealId).firstOrNull()
            ?: throw NoSuchElementException("步骤不存在")
        require(target.third == "NOT_STARTED") { "已开始的步骤不能直接交接" }
        if (!target.second.isNullOrBlank()) {
            val started = jdbc.queryForObject("SELECT COUNT(*) FROM cooking_tasks WHERE meal_id=? AND menu_item_id=? AND continuous_group=? AND state<>'NOT_STARTED'", Int::class.java, mealId, target.first, target.second) ?: 0
            require(started == 0) { "连续操作已开始，请在整组完成后交接" }
        }
        val pending = jdbc.queryForObject("SELECT COUNT(*) FROM kitchen_handoffs WHERE plan_id=? AND task_id=? AND state='PENDING'", Int::class.java, planId, input.taskId) ?: 0
        require(pending == 0) { "此步骤已有待处理交接" }
        jdbc.update("INSERT INTO kitchen_handoffs(session_id,plan_id,task_id,from_member_id,to_member_id,kind,structure_revision,created_epoch_millis) VALUES(?,?,?,?,?,?,?,?)",
            s.id, planId, input.taskId, member, input.toMemberId, "REQUEST", s.structure, clock.instant().toEpochMilli())
        record(s.id, member, input.operationKey, hash, "HANDOFF_REQUESTED", input.taskId)
        notify(mealId, s.id)
        return view(mealId, member)
    }

    @Transactional
    fun resolveHandoff(mealId: Long, handoffId: Long, secret: String?, input: KitchenHandoffResolveInput, decision: String): KitchenView {
        val meal = lockMeal(mealId); val member = memberFor(mealId, secret); val s = session(mealId, true)
        require(decision in setOf("ACCEPT", "REJECT", "CANCEL"))
        val hash = digest("HANDOFF_$decision|$handoffId|${input.expectedStructureRevision}|${input.expectedHandoffVersion}|${input.expectedTaskVersion}|${input.startNow}")
        if (alreadyDone(s.id, member, input.operationKey, hash)) return view(mealId, member)
        checkStructure(s, input.expectedStructureRevision)
        val h = handoff(s.id, handoffId)
        if (h.version != input.expectedHandoffVersion || h.structure != s.structure || h.state != "PENDING") throw Conflict("交接状态已变化，请刷新", "HANDOFF_VERSION_CONFLICT")
        require(s.state == "COOKING") { "本餐当前不能处理交接" }
        if (decision == "CANCEL") require(h.from == member && h.kind == "REQUEST") { "只有发起人可撤回主动交接" }
        else require(h.to == member) { "只有指定搭档可以处理交接" }
        if (decision == "REJECT") require(h.kind == "REQUEST") { "前置交接请接收后按实际情况处理" }
        if (decision != "ACCEPT") {
            jdbc.update("UPDATE kitchen_handoffs SET state=?,version=version+1,resolved_epoch_millis=? WHERE id=?", if (decision == "REJECT") "REJECTED" else "CANCELLED", clock.instant().toEpochMilli(), h.id)
            record(s.id, member, input.operationKey, hash, "HANDOFF_$decision", h.taskId)
            notify(mealId, s.id)
            return view(mealId, member)
        }
        val activePlan = jdbc.queryForObject("SELECT active_plan_id FROM meals WHERE id=?", Long::class.java, mealId) ?: throw Conflict("当前计划已变化")
        if (activePlan != h.planId) throw Conflict("当前计划已变化", "KITCHEN_STRUCTURE_CONFLICT")
        val target = jdbc.query("SELECT menu_item_id,continuous_group,state,version FROM cooking_tasks WHERE id=? AND meal_id=?",
            { rs, _ -> arrayOf(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4)) }, h.taskId, mealId).firstOrNull() ?: throw NoSuchElementException("步骤不存在")
        require(target[2] == "NOT_STARTED") { "步骤已开始或已完成，不能接手" }
        var effectivePlan = activePlan
        var owners = assignments(activePlan)
        if (h.kind == "REQUEST") {
            require(owners[h.taskId] == h.from) { "原负责人已变化" }
            val group = target[1] as String?
            val groupIds = if (group.isNullOrBlank()) listOf(h.taskId) else {
                val rows = jdbc.query("SELECT id,state FROM cooking_tasks WHERE meal_id=? AND menu_item_id=? AND continuous_group=?", { rs, _ -> rs.getLong(1) to rs.getString(2) }, mealId, target[0], group)
                require(rows.all { it.second == "NOT_STARTED" }) { "连续操作已开始，不能中途换手" }
                rows.map { it.first }
            }
            require(groupIds.all { owners[it] == h.from }) { "连续步骤组的负责人已变化" }
            owners = owners.toMutableMap().apply { groupIds.forEach { this[it] = member } }
            val newPlan = cooking.proposeDual(mealId, "SPEED", memberIds(s.id), owners)
            require(newPlan.schedule.solverStatus in setOf("FEASIBLE", "OPTIMAL")) { "交接后没有可行安排，请保留原分工" }
            effectivePlan = requireNotNull(newPlan.schedule.planId)
            val previous = jdbc.query("SELECT task_id,suggested_member_id,actual_member_id FROM kitchen_assignments WHERE plan_id=?", { rs, _ -> Triple(rs.getLong(1), rs.getLong(2), rs.getLong(3).takeUnless { rs.wasNull() }) }, activePlan).associateBy { it.first }
            owners.forEach { (taskId, owner) -> jdbc.update("INSERT INTO kitchen_assignments(session_id,plan_id,task_id,suggested_member_id,member_id,actual_member_id) VALUES(?,?,?,?,?,?)", s.id, effectivePlan, taskId, previous[taskId]?.second ?: owner, owner, previous[taskId]?.third) }
            cooking.adopt(mealId, effectivePlan, AdoptScheduleInput(meal.version))
            val otherPending = jdbc.query("SELECT task_id,from_member_id,to_member_id,kind FROM kitchen_handoffs WHERE session_id=? AND state='PENDING' AND id<>?",
                { rs, _ -> listOf(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getString(4)) }, s.id, h.id)
            jdbc.update("UPDATE kitchen_handoffs SET state='EXPIRED',version=version+1,resolved_epoch_millis=? WHERE session_id=? AND state='PENDING' AND id<>?", clock.instant().toEpochMilli(), s.id, h.id)
            jdbc.update("UPDATE kitchen_sessions SET proposed_plan_id=?,structure_revision=structure_revision+1 WHERE id=?", effectivePlan, s.id)
            otherPending.forEach { old ->
                val taskId = old[0] as Long; val from = old[1] as Long; val to = old[2] as Long; val kind = old[3] as String
                val stillPending = jdbc.queryForObject("SELECT COUNT(*) FROM cooking_tasks WHERE id=? AND state='NOT_STARTED'", Int::class.java, taskId) == 1
                if (stillPending && ((kind == "REQUEST" && owners[taskId] == from) || (kind == "DEPENDENCY" && owners[taskId] == to)))
                    jdbc.update("INSERT INTO kitchen_handoffs(session_id,plan_id,task_id,from_member_id,to_member_id,kind,structure_revision,created_epoch_millis) VALUES(?,?,?,?,?,?,?,?)",
                        s.id, effectivePlan, taskId, from, to, kind, s.structure + 1, clock.instant().toEpochMilli())
            }
        } else require(owners[h.taskId] == member) { "步骤负责人已变化" }
        jdbc.update("UPDATE kitchen_handoffs SET state='ACCEPTED',version=version+1,resolved_epoch_millis=? WHERE id=?", clock.instant().toEpochMilli(), h.id)
        if (input.startNow) {
            val expectedVersion = input.expectedTaskVersion ?: throw IllegalArgumentException("接下并开始需要步骤版本")
            if (cooking.dualStartBlockedReason(mealId, h.taskId, expectedVersion, owners, member) == null) {
                cooking.dualStartTask(mealId, h.taskId, expectedVersion, owners, member)
                jdbc.update("UPDATE kitchen_assignments SET actual_member_id=? WHERE plan_id=? AND task_id=?", member, effectivePlan, h.taskId)
            }
        }
        record(s.id, member, input.operationKey, hash, "HANDOFF_ACCEPT", h.taskId)
        notify(mealId, s.id)
        return view(mealId, member)
    }

    @Transactional
    fun leave(mealId: Long, secret: String?, input: KitchenStartInput): KitchenView {
        lockMeal(mealId); val (member, state) = memberIncludingLeft(mealId, secret); val s = session(mealId, true, member)
        val hash = digest("LEAVE|${input.expectedStructureRevision}")
        if (alreadyDone(s.id, member, input.operationKey, hash)) return view(mealId, member)
        require(state == "ACTIVE") { "成员已经离开" }
        checkStructure(s, input.expectedStructureRevision)
        require(memberIds(s.id).size == 2 && s.state != "COMPLETED") { "没有搭档可以接管本餐" }
        jdbc.update("UPDATE kitchen_members SET state='LEFT' WHERE id=?", member)
        jdbc.update("UPDATE kitchen_handoffs SET state='EXPIRED',version=version+1,resolved_epoch_millis=? WHERE session_id=? AND state='PENDING'", clock.instant().toEpochMilli(), s.id)
        jdbc.update("UPDATE kitchen_sessions SET state='PAUSED',structure_revision=structure_revision+1 WHERE id=?", s.id)
        record(s.id, member, input.operationKey, hash, "MEMBER_LEFT")
        events.disconnectAfterCommit(mealId)
        notify(mealId, s.id)
        return view(mealId, member)
    }

    @Transactional
    fun rejoin(mealId: Long, secret: String?, input: KitchenStartInput): KitchenView {
        val meal = lockMeal(mealId); val (member, state) = memberIncludingLeft(mealId, secret); val s = session(mealId, true, member)
        val hash = digest("REJOIN|${input.expectedStructureRevision}")
        if (alreadyDone(s.id, member, input.operationKey, hash)) return view(mealId, member)
        checkStructure(s, input.expectedStructureRevision)
        require(state == "LEFT" && s.state !in setOf("SOLO", "COMPLETED") && memberIds(s.id).size == 1) { "当前席位不能重新加入" }
        val role = jdbc.queryForObject("SELECT role FROM kitchen_members WHERE id=?", String::class.java, member)
        if (role == "FORMER_HOST") jdbc.update("UPDATE kitchen_members SET role='GUEST' WHERE id=?", member)
        jdbc.update("UPDATE kitchen_members SET state='ACTIVE' WHERE id=?", member)
        jdbc.update("DELETE FROM kitchen_confirmations WHERE session_id=?", s.id)
        jdbc.update("UPDATE kitchen_sessions SET state=?,proposed_plan_id=CASE WHEN ?='READY' THEN NULL ELSE proposed_plan_id END,structure_revision=structure_revision+1 WHERE id=?",
            if (meal.status == "COOKING") "COOKING" else "LOBBY", meal.status, s.id)
        record(s.id, member, input.operationKey, hash, "MEMBER_REJOINED")
        notify(mealId, s.id)
        return view(mealId, member)
    }

    @Transactional
    fun takeover(mealId: Long, secret: String?, input: KitchenTakeoverInput): KitchenView {
        val meal = lockMeal(mealId); val member = memberFor(mealId, secret); val s = session(mealId, true)
        val decisions = input.runningDecisions.toSortedMap().entries.joinToString("|") { "${it.key}:${it.value}" }
        val hash = digest("TAKEOVER|${input.expectedStructureRevision}|$decisions")
        if (alreadyDone(s.id, member, input.operationKey, hash)) return view(mealId, member)
        checkStructure(s, input.expectedStructureRevision)
        require(s.state == "PAUSED" && memberIds(s.id) == listOf(member)) { "当前没有可接管的搭档任务" }
        val departed = jdbc.query("SELECT id,role FROM kitchen_members WHERE session_id=? AND state='LEFT'", { rs, _ -> rs.getLong(1) to rs.getString(2) }, s.id).singleOrNull()
            ?: throw IllegalArgumentException("未找到离开的搭档")
        val oldPlan = jdbc.queryForObject("SELECT active_plan_id FROM meals WHERE id=?", Long::class.java, mealId)
        val oldOwners = oldPlan?.let(::assignments).orEmpty()
        val running = jdbc.query("SELECT id,actual_started_epoch_millis FROM cooking_tasks WHERE meal_id=? AND state='RUNNING'", { rs, _ -> rs.getLong(1) to rs.getLong(2).takeUnless { rs.wasNull() } }, mealId)
            .filter { oldOwners[it.first] == departed.first }
        require(input.runningDecisions.keys == running.map { it.first }.toSet()) { "请逐项核对搭档正在执行的步骤" }
        running.forEach { (taskId, started) ->
            val decision = input.runningDecisions.getValue(taskId).uppercase()
            require(decision in setOf("COMPLETE", "RESET")) { "请为每项正在执行任务选择完成或停止后重做" }
            jdbc.update("INSERT INTO kitchen_audit(session_id,member_id,task_id,event_type,detail_json,created_epoch_millis) VALUES(?,?,?,?,?,?)",
                s.id, member, taskId, "TAKEOVER_RECONCILE", json.writeValueAsString(mapOf("previousMemberId" to departed.first, "startedAtEpochMillis" to started, "decision" to decision)), clock.instant().toEpochMilli())
            cooking.dualReconcileTask(mealId, taskId, decision)
        }
        if (departed.second == "HOST") {
            jdbc.update("UPDATE kitchen_members SET role='FORMER_HOST' WHERE id=?", departed.first)
            jdbc.update("UPDATE kitchen_members SET role='HOST' WHERE id=?", member)
        }
        val status = jdbc.queryForObject("SELECT status FROM meals WHERE id=?", String::class.java, mealId)
        if (status == "COMPLETED") {
            jdbc.update("UPDATE kitchen_sessions SET state='COMPLETED',structure_revision=structure_revision+1 WHERE id=?", s.id)
        } else {
            val taskIds = jdbc.query("SELECT id FROM cooking_tasks WHERE meal_id=?", { rs, _ -> rs.getLong(1) }, mealId)
            val ownerMap = taskIds.associateWith { member }
            val proposed = cooking.proposeDual(mealId, "SPEED", listOf(member), if (taskIds.isEmpty()) null else ownerMap)
            require(proposed.schedule.solverStatus in setOf("FEASIBLE", "OPTIMAL")) { "暂时无法安排剩余步骤，请先核对厨具与正在执行的任务" }
            val plan = requireNotNull(proposed.schedule.planId)
            val previous = oldPlan?.let { p -> jdbc.query("SELECT task_id,suggested_member_id,actual_member_id FROM kitchen_assignments WHERE plan_id=?", { rs, _ -> Triple(rs.getLong(1), rs.getLong(2), rs.getLong(3).takeUnless { rs.wasNull() }) }, p).associateBy { it.first } }.orEmpty()
            proposed.owners.forEach { (taskId, owner) -> jdbc.update("INSERT INTO kitchen_assignments(session_id,plan_id,task_id,suggested_member_id,member_id,actual_member_id) VALUES(?,?,?,?,?,?)", s.id, plan, taskId, previous[taskId]?.second ?: owner, owner, previous[taskId]?.third) }
            val currentVersion = jdbc.queryForObject("SELECT version FROM meals WHERE id=?", Long::class.java, mealId)!!
            cooking.adopt(mealId, plan, AdoptScheduleInput(currentVersion))
            jdbc.update("UPDATE kitchen_sessions SET state=?,proposed_plan_id=?,structure_revision=structure_revision+1 WHERE id=?", if (status == "COOKING") "COOKING" else "CONFIRMED", plan, s.id)
        }
        record(s.id, member, input.operationKey, hash, "TAKEOVER")
        notify(mealId, s.id)
        return view(mealId, member)
    }

    @Transactional
    fun returnToSolo(mealId: Long, secret: String?, input: KitchenSoloInput): KitchenView {
        val meal = lockMeal(mealId)
        if (meal.workspaceId != WorkspaceRequestContext.workspaceId()) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "只有本餐所属账号可以改为单人做饭")
        }
        val member = memberIncludingLeft(mealId, secret).first
        val room = session(mealId, lock = true, member = member)
        val decisions = input.runningDecisions.toSortedMap()
        val hash = digest("SOLO|${input.expectedStructureRevision}|$decisions")
        if (alreadyDone(room.id, member, input.operationKey, hash)) return view(mealId, member)
        checkStructure(room, input.expectedStructureRevision)
        require(room.state != "SOLO" && meal.mode == "DUAL" && meal.status in setOf("READY", "COOKING")) {
            "当前餐次无法改为单人做饭"
        }
        val running = jdbc.query("""SELECT id,actual_started_epoch_millis FROM cooking_tasks
            WHERE meal_id=? AND state='RUNNING' ORDER BY id""",
            { rs, _ -> rs.getLong(1) to rs.getLong(2).takeUnless { rs.wasNull() } }, mealId)
        require(decisions.keys == running.map { it.first }.toSet() && decisions.values.all { it in setOf("CONTINUE", "COMPLETE", "RESET") }) {
            "请逐项核对正在进行的步骤，再改为单人做饭"
        }
        val now = clock.instant().toEpochMilli()
        running.forEach { (task, started) ->
            val decision = decisions.getValue(task)
            jdbc.update("INSERT INTO kitchen_audit(session_id,member_id,task_id,event_type,detail_json,created_epoch_millis) VALUES(?,?,?,?,?,?)",
                room.id, member, task, "SOLO_RECONCILE", json.writeValueAsString(mapOf("startedAtEpochMillis" to started, "decision" to decision)), now)
            if (decision != "CONTINUE") cooking.dualReconcileTask(mealId, task, decision)
        }

        jdbc.update("UPDATE schedule_plans SET plan_state='SUPERSEDED' WHERE meal_id=? AND plan_state IN ('ACTIVE','PROPOSED')", mealId)
        jdbc.update("UPDATE meals SET cooking_mode='SOLO',active_plan_id=NULL,schedule_anchor_at=NULL,version=version+1 WHERE id=?", mealId)
        jdbc.update("UPDATE kitchen_members SET state='LEFT' WHERE session_id=?", room.id)
        jdbc.update("UPDATE kitchen_handoffs SET state='EXPIRED',version=version+1,resolved_epoch_millis=? WHERE session_id=? AND state='PENDING'", now, room.id)
        jdbc.update("""UPDATE kitchen_sessions SET state='SOLO',proposed_plan_id=NULL,invite_hash=NULL,
            invite_expires_epoch_millis=NULL,structure_revision=structure_revision+1 WHERE id=?""", room.id)
        val current = lockMeal(mealId)
        if (current.status == "COOKING") {
            val proposal = cooking.propose(mealId, ProposeScheduleInput(current.version, "SPEED"))
            if (proposal.solverStatus in setOf("FEASIBLE", "OPTIMAL")) {
                cooking.adopt(mealId, requireNotNull(proposal.planId), AdoptScheduleInput(current.version))
            }
        }
        record(room.id, member, input.operationKey, hash, "RETURNED_TO_SOLO")
        events.disconnectAfterCommit(mealId)
        notify(mealId, room.id)
        return view(mealId, member)
    }

    private fun view(mealId: Long, memberId: Long): KitchenView {
        val s = session(mealId, member = memberId)
        val ownsMeal = jdbc.queryForObject("SELECT workspace_id FROM meals WHERE id=?", Long::class.java, mealId) == WorkspaceRequestContext.workspaceId()
        val now = clock.instant().toEpochMilli()
        val members = jdbc.query("SELECT id,role,display_name,avatar_key,state FROM kitchen_members WHERE session_id=? ORDER BY id",
            { rs, _ -> KitchenMemberView(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), events.memberConnected(mealId, rs.getLong(1))) }, s.id)
        if (s.state == "SOLO") return KitchenView(mealId, s.id, s.state, s.revision, s.structure, memberId, members,
            null, null, now, mealOwner = ownsMeal)
        val (activePlan, mealStatus) = jdbc.query("SELECT active_plan_id,status FROM meals WHERE id=?", { rs, _ ->
            rs.getLong(1).takeUnless { rs.wasNull() } to rs.getString(2)
        }, mealId).single()
        val selectedPlan = when (s.state) {
            "LOBBY" -> null
            "PROPOSED" -> s.proposal
            else -> activePlan
        }
        val assignmentViews = selectedPlan?.let { plan -> jdbc.query("SELECT task_id,suggested_member_id,member_id,actual_member_id FROM kitchen_assignments WHERE plan_id=? ORDER BY task_id",
            { rs, _ -> KitchenAssignmentView(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4).takeUnless { rs.wasNull() }) }, plan) }.orEmpty()
        val owners = assignmentViews.associate { it.taskId to it.memberId }
        val schedule = selectedPlan?.let { cooking.dualProjection(mealId, it, owners, memberId) }
        val confirmed = jdbc.query("SELECT member_id FROM kitchen_confirmations WHERE session_id=? AND structure_revision=?", { rs, _ -> rs.getLong(1) }, s.id, s.structure)
        val handoffs = jdbc.query("SELECT id,task_id,from_member_id,to_member_id,kind,state,version FROM kitchen_handoffs WHERE session_id=? ORDER BY id",
            { rs, _ -> KitchenHandoffView(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getString(5), rs.getString(6), rs.getLong(7)) }, s.id)
        return KitchenView(mealId, s.id, s.state, s.revision, s.structure, memberId, members,
            s.proposal, activePlan, now, schedule, assignmentViews, confirmed, handoffs,
            if (selectedPlan != null) cooking.dualEquipment(mealId) else emptyList(), mealOwner = ownsMeal, mealStatus = mealStatus)
    }
}
