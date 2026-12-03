package com.yanxu.api.phasefive

import com.yanxu.api.ops.WorkspaceRequestContext
import com.yanxu.api.phasetwo.Conflict
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.security.MessageDigest
import java.util.UUID

data class TicketPerson(val id: Long, val key: String, val name: String, val assetKey: String)
data class TicketDish(val id: Long, val recipeId: Long, val recipeVersion: Int, val name: String, val assetKey: String)
data class TicketSource(val mealId: Long, val title: String, val occasion: String, val serveDate: String?,
    val people: List<TicketPerson>, val dishes: List<TicketDish>, val assetVersion: String = "ticket_v1")
data class TicketOptions(val people: List<String>, val namedPeople: List<String>, val dishes: List<Long>,
    val date: String, val message: String = "", val nextDish: String = "", val stamp: String)
data class TicketDocument(val source: TicketSource, val options: TicketOptions, val templateVersion: Int = 1)
data class TicketView(val revision: Long, val document: TicketDocument)
data class TicketInput(val expectedRevision: Long, val requestId: String, val options: TicketOptions)

@RestController
@RequestMapping("/api/v1/meals/{mealId}/ticket")
class MealTicketController(private val service: MealTicketService) {
    @GetMapping fun get(@PathVariable mealId: Long) = service.get(mealId) ?: throw NoSuchElementException("本餐尚未制作饭票")
    @GetMapping("/source") fun source(@PathVariable mealId: Long) = service.source(mealId)
    @PutMapping fun save(@PathVariable mealId: Long, @RequestBody input: TicketInput) = service.save(mealId, input)
}

@Service
class MealTicketService(private val jdbc: JdbcTemplate, private val history: FeedbackService, private val json: JsonMapper) {
    private val dishKey = Regex("dish\\.[a-z0-9_]{1,70}")
    private val avatarKeys = listOf("adult","child","elder").flatMap { age -> listOf("neutral","masculine","feminine").map { "avatar.$age.$it" } }.toSet() + "avatar.unknown.neutral"
    fun get(mealId: Long): TicketView? = jdbc.query(
        """SELECT t.revision,t.snapshot_json FROM meal_tickets t
            JOIN meals m ON m.id=t.meal_id WHERE t.meal_id=? AND m.workspace_id=?""",
        { r, _ -> TicketView(r.getLong(1), json.readValue(r.getString(2), TicketDocument::class.java)) },
        mealId, WorkspaceRequestContext.workspaceId(),
    ).firstOrNull()

    @Transactional(readOnly=true)
    fun source(mealId: Long): TicketSource = get(mealId)?.document?.source ?: freshSource(mealId)

    private fun freshSource(mealId: Long): TicketSource {
        val h=history.detail(mealId)
        val keys = jdbc.query(
            """SELECT mi.id,r.asset_key FROM menu_items mi JOIN recipes r ON r.id=mi.recipe_id
                WHERE mi.meal_id=? AND r.catalog_origin='BUILTIN'""",
            { r, _ -> r.getLong(1) to r.getString(2) }, mealId,
        ).toMap()
        return TicketSource(mealId,h.meal.title,h.meal.occasion,h.meal.serveAt?.toLocalDate()?.toString(),
            h.participants.filter{it.active}.map { TicketPerson(it.id,it.participantKey ?: "participant:${it.id}",it.displayName,it.avatarKey.takeIf{key->key in avatarKeys} ?: "avatar.unknown.neutral") },
            h.menu.map { TicketDish(it.id,it.recipeId,it.recipeVersion,it.recipeName,keys[it.id]?.takeIf(dishKey::matches) ?: "dish.plate") })
    }

    @Transactional
    fun save(mealId: Long,input: TicketInput): TicketView {
        require(input.expectedRevision>=0) { "编辑版本不正确" }
        require(runCatching { UUID.fromString(input.requestId).toString()==input.requestId }.getOrDefault(false)) { "请求标识不正确" }
        val state = jdbc.query("SELECT status FROM meals WHERE id=? AND workspace_id=? FOR UPDATE",
            { r, _ -> r.getString(1) }, mealId, WorkspaceRequestContext.workspaceId())
            .firstOrNull() ?: throw NoSuchElementException("聚餐不存在")
        require(state=="COMPLETED") { "只有已完成餐次可以制作饭票" }
        val hash=MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(input)).joinToString(""){"%02x".format(it)}
        val prior=jdbc.query("SELECT request_hash,response_json FROM meal_ticket_requests WHERE meal_id=? AND request_id=?",{r,_->r.getString(1) to r.getString(2)},mealId,input.requestId).firstOrNull()
        if(prior!=null) {
            if(prior.first!=hash)throw Conflict("重复请求的内容发生变化，请重新保存")
            return json.readValue(prior.second,TicketView::class.java)
        }
        val current=get(mealId)
        if((current?.revision ?: 0)!=input.expectedRevision)throw Conflict("饭票已在其他页面更新，请重新打开后编辑")
        val source=current?.document?.source ?: freshSource(mealId)
        validate(source,input.options)
        val result=TicketView(input.expectedRevision+1,TicketDocument(source,input.options))
        if(current==null)jdbc.update("INSERT INTO meal_tickets(meal_id,revision,snapshot_json) VALUES(?,?,?)",mealId,result.revision,json.writeValueAsString(result.document))
        else jdbc.update("UPDATE meal_tickets SET revision=?,snapshot_json=? WHERE meal_id=?",result.revision,json.writeValueAsString(result.document),mealId)
        jdbc.update("INSERT INTO meal_ticket_requests(meal_id,request_id,request_hash,response_json) VALUES(?,?,?,?)",mealId,input.requestId,hash,json.writeValueAsString(result))
        return result
    }

    companion object {
        fun validate(source:TicketSource,o:TicketOptions) {
            require(o.people.isNotEmpty() || o.dishes.isNotEmpty()) { "至少留下一位人物或一道菜" }
            require(o.people.size==o.people.toSet().size && o.dishes.size==o.dishes.toSet().size && o.namedPeople.size==o.namedPeople.toSet().size) { "选择项不能重复" }
            require(o.people.all { k->source.people.any{it.key==k} } && o.dishes.all { id->source.dishes.any{it.id==id} } && o.namedPeople.all{it in o.people}) { "所选内容不属于这张饭票" }
            require(o.people.size<=100 && o.dishes.size<=100) { "单票最多展示100位人物和100道菜" }
            require(o.date.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) && runCatching{LocalDate.parse(o.date)}.isSuccess) { "请填写有效用餐日期 YYYY-MM-DD" }
            require(o.message.codePointCount(0,o.message.length)<=100 && o.nextDish.codePointCount(0,o.nextDish.length)<=30) { "留言最多100字，下次想吃最多30字" }
            require(o.stamp in setOf("一起吃饭","家常好味","下次再聚")) { "请选择一个印章" }
        }
    }
}
