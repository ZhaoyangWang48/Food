package com.yanxu.api.catalogenhancement

import com.yanxu.api.market.sha256
import com.yanxu.api.phaseone.*
import com.yanxu.api.phasetwo.Conflict
import com.yanxu.api.foodcatalog.FoodCatalogService
import com.yanxu.api.foodcatalog.FoodRequirementStorage
import com.yanxu.api.foodcatalog.FoodRequirementOwner
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import java.math.BigDecimal
import com.yanxu.api.ops.WorkspaceRequestContext

data class PersonTemplate(val id: String, val title: String, val description: String, val profile: ProfileRequest)
data class OccasionTemplate(val id: String, val title: String, val description: String, val occasion: String, val budgetPerPerson: BigDecimal?, val suggestedRoles: List<String>, val notes: String)
data class CatalogTemplates(val profiles: List<PersonTemplate>, val occasions: List<OccasionTemplate>)
data class CopyProfileTemplateRequest(val displayName: String? = null, val operationKey: String)

object RepresentativeTemplates {
    private fun profile(id:String,title:String,description:String,age:String="成人",flavors:List<String> = emptyList(),allergies:List<String> = emptyList(),restrictions:List<String> = emptyList(),notes:String="") = PersonTemplate(id,title,description,ProfileRequest("示例·$title",age,flavorPreferences=flavors,allergies=allergies,dietaryRestrictions=restrictions,notes="虚构示例档案，复制后请逐项确认；年龄不自动推断禁忌。$notes"))
    val profiles = listOf(
        profile("everyday","家常口味","适合测试基础菜单，没有预设饮食限制",flavors=listOf("咸鲜","适中")),
        profile("mild","清淡偏好","减少重口味的排序偏好，不代表医疗处方",flavors=listOf("清淡","不辣")),
        profile("spicy","喜欢微辣","偏好有层次的辣味，仍可接受清淡配菜",flavors=listOf("微辣","鲜香")),
        profile("child-texture","儿童软口感","需使用者确认食量、切块大小和饮食限制",age="儿童",flavors=listOf("不辣","软嫩"),notes="软口感只是显式偏好；食用鱼类时需要照护者检查鱼刺。"),
        profile("older-texture","长者软口感","软烂偏好与普通饮食，不自动生成健康禁忌",age="长者",flavors=listOf("软烂","清淡")),
        profile("vegan","全素来宾","明确排除动物性食材，包括蛋奶及动物来源调味品",restrictions=listOf("全素")),
        profile("ovo-lacto","蛋奶素来宾","允许蛋奶，排除肉禽、水产及其调味品",restrictions=listOf("蛋奶素")),
        profile("shellfish","甲壳类过敏","验证虾蟹及相关配料的硬排除",allergies=listOf("甲壳类"),notes="示例不能替代本人告知；复制后补充交叉接触要求。"),
        profile("peanut","花生过敏","验证花生及明确花生成分的硬排除",allergies=listOf("花生")),
        profile("milk","牛奶过敏","验证乳及乳制品成分，不把它等同于乳糖不耐",allergies=listOf("牛奶")),
        profile("no-pork","不吃猪肉","明确禁食，不推断宗教或其他禁忌",restrictions=listOf("猪肉")),
        profile("no-coriander","不喜欢香菜","显式个人口味偏好，仍可手动选择",flavors=listOf("不喜欢香菜","清爽"))
    )
    val occasions = listOf(
        OccasionTemplate("quick-weekday","工作日快手餐","优先短主动操作时间和少设备冲突","家常便饭",null,listOf("主菜","蔬菜","主食"),"先询问可用时间；金额由用户设置，不预设市场价格。"),
        OccasionTemplate("weekend-family","周末家宴","荤素、汤和主食搭配，支持多位家人","周末家宴",null,listOf("主菜","配菜","汤","主食"),"先确认人数与口味；利用炖煮等待安排切配。"),
        OccasionTemplate("friends","朋友聚餐","一道主角菜搭配便于分享的菜品","朋友聚餐",null,listOf("主角菜","配菜","凉菜","主食"),"先核对每位来宾的限制；可锁定已经商量好的菜。"),
        OccasionTemplate("festival","节日团圆","允许选择节日或填写自定义节日","节日团圆",null,listOf("主角菜","蔬菜","汤","主食"),"节日名称是场景输入，不自动假设人数或传统食材。"),
        OccasionTemplate("birthday","生日餐","先选寿星喜欢的主菜，再平衡整餐","生日聚餐",null,listOf("主角菜","配菜","主食"),"甜点不在当前菜谱库时明确提示，不虚构菜谱。"),
        OccasionTemplate("hosting","来客招待","兼顾摆盘、份量和同一时间上桌","来客招待",null,listOf("主菜","配菜","凉菜","汤"),"先确定开饭时间，回顾时检查设备与主动操作负担。"),
        OccasionTemplate("vegetarian","素食分享","在本人确认全素或蛋奶素后筛选菜谱","素食聚餐",null,listOf("豆制品","蔬菜","主食","汤"),"场景本身不替代人员限制；先确认素食范围。"),
        OccasionTemplate("small-kitchen","少设备一餐","根据实际厨房筛选并减少同时占用","小厨房家常餐",null,listOf("主菜","蔬菜","主食"),"使用厨房设置中的真实灶台和厨具数量。")
    )
}

@Service
class CatalogTemplateService(private val profiles: PersonProfileRepository,private val jdbc:JdbcTemplate,
    private val catalog: FoodCatalogService, private val requirementStorage: FoodRequirementStorage) {
    fun templates()=CatalogTemplates(RepresentativeTemplates.profiles,RepresentativeTemplates.occasions)
    @Transactional
    fun copy(id:String,r:CopyProfileTemplateRequest):ProfileResponse {
        catalog.lockRelease()
        val template=RepresentativeTemplates.profiles.firstOrNull { it.id==id } ?: throw NoSuchElementException("示例档案不存在")
        require(r.operationKey.length in 1..80) { "缺少有效的操作编号" }
        val name=r.displayName?.trim()?.ifBlank { null } ?: template.profile.displayName
        require(name.length<=80) { "姓名过长" }
        val hash=sha256("$id|$name")
        jdbc.queryForObject("SELECT id FROM user_preferences WHERE workspace_id=? FOR UPDATE",Int::class.java,com.yanxu.api.ops.WorkspaceRequestContext.workspaceId())
        val workspaceId=WorkspaceRequestContext.workspaceId()
        val copied=jdbc.queryForList("SELECT request_hash,profile_id FROM profile_template_copies WHERE workspace_id=? AND operation_key=?",workspaceId,r.operationKey).firstOrNull()
        val person=if(copied!=null) {
            if(copied["request_hash"]!=hash) throw Conflict("同一操作编号不能复制不同档案")
            profiles.findByIdAndWorkspaceId((copied["profile_id"] as Number).toLong(),workspaceId) ?: throw NoSuchElementException("已复制档案不存在")
        } else {
            val p=template.profile
            val created=profiles.saveAndFlush(PersonProfile(displayName=name,ageGroup=p.ageGroup,hometown=p.hometown,cuisinePreferences=p.cuisinePreferences.joinToString("|"),flavorPreferences=p.flavorPreferences.joinToString("|"),allergies=p.allergies.joinToString("|"),dietaryRestrictions=p.dietaryRestrictions.joinToString("|"),notes=p.notes,workspaceId=workspaceId))
            val owner=FoodRequirementOwner.Profile(requireNotNull(created.id))
            requirementStorage.replace(owner,"ALLERGY",catalog.prepareLegacy(p.allergies),"PROFILE_SAVE")
            requirementStorage.replace(owner,"DIETARY_RESTRICTION",catalog.prepareLegacy(p.dietaryRestrictions),"PROFILE_SAVE")
            jdbc.update("INSERT INTO profile_template_copies(operation_key,template_id,request_hash,profile_id,workspace_id) VALUES(?,?,?,?,?)",r.operationKey,id,hash,created.id,workspaceId)
            created
        }
        fun split(value:String)=value.split("|").filter { it.isNotBlank() }
        val selections=requirementStorage.readProfiles(listOf(person.id!!))[person.id].orEmpty()
        return ProfileResponse(person.id!!,person.displayName,person.ageGroup,person.hometown,split(person.cuisinePreferences),split(person.flavorPreferences),split(person.allergies),split(person.dietaryRestrictions),person.notes,person.archived,person.version ?: 0,
            allergySelection=selections["ALLERGY"],dietarySelection=selections["DIETARY_RESTRICTION"])
    }
}

@RestController
@RequestMapping("/api/v1/catalog")
class CatalogTemplateController(private val templates:CatalogTemplateService) {
    @GetMapping("/templates") fun templates()=templates.templates()
    @PostMapping("/profile-templates/{id}/copy") @ResponseStatus(HttpStatus.CREATED)
    fun copy(@PathVariable id:String,@RequestBody r:CopyProfileTemplateRequest)=templates.copy(id,r)
}
