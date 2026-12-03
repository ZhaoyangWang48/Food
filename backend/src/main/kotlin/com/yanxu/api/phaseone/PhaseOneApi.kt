package com.yanxu.api.phaseone

import jakarta.validation.Valid
import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import com.yanxu.api.phasetwo.Conflict
import com.yanxu.api.foodcatalog.FoodCatalogService
import com.yanxu.api.foodcatalog.FoodRequirementSelection
import com.yanxu.api.foodcatalog.FoodRequirementOwner
import com.yanxu.api.foodcatalog.FoodRequirementStorage
import com.yanxu.api.ops.WorkspaceRequestContext
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.orm.ObjectOptimisticLockingFailureException
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.bind.annotation.ExceptionHandler
import java.math.BigDecimal

data class ProfileRequest(
    @field:NotBlank val displayName: String,
    @field:NotBlank val ageGroup: String,
    val hometown: String? = null,
    val cuisinePreferences: List<String> = emptyList(),
    val flavorPreferences: List<String> = emptyList(),
    val allergies: List<String> = emptyList(),
    val dietaryRestrictions: List<String> = emptyList(),
    val notes: String? = null,
    val expectedVersion: Long? = null,
    val gender: Gender? = null,
    val avatarMode: AvatarMode? = null,
    val avatarKey: String? = null,
    val dislikedIngredientIds: List<Long>? = null,
    val allergySelection: FoodRequirementSelection? = null,
    val dietarySelection: FoodRequirementSelection? = null,
)
data class ProfileResponse(val id: Long, val displayName: String, val ageGroup: String, val hometown: String?, val cuisinePreferences: List<String>, val flavorPreferences: List<String>, val allergies: List<String>, val dietaryRestrictions: List<String>, val notes: String?, val archived: Boolean, val version: Long, val gender: Gender = Gender.UNSPECIFIED, val avatarMode: AvatarMode = AvatarMode.AUTO, val avatarKey: String = "avatar.unknown.neutral", val dislikedIngredientIds: List<Long> = emptyList(), val dislikedIngredients: List<DislikedIngredientView> = emptyList(), val allergySelection: FoodRequirementSelection? = null, val dietarySelection: FoodRequirementSelection? = null)

data class KitchenRequest(@field:NotBlank val name: String, @field:Min(0) @field:Max(8) val stoveBurners: Int, @field:Min(0) @field:Max(8) val woks: Int, @field:Min(0) @field:Max(8) val steamers: Int, @field:Min(0) @field:Max(8) val riceCookers: Int, @field:Min(0) @field:Max(8) val ovens: Int, val notes: String? = null, val expectedVersion: Long? = null)
data class KitchenResponse(val id: Long, val name: String, val stoveBurners: Int, val woks: Int, val steamers: Int, val riceCookers: Int, val ovens: Int, val notes: String?, val version: Long)

data class IngredientRequest(@field:NotBlank val name: String, val aliases: List<String> = emptyList(), @field:NotBlank val category: String, @field:NotBlank val baseUnit: String)
data class IngredientResponse(val id: Long, val name: String, val aliases: List<String>, val category: String, val baseUnit: String, val assetKey: String? = null)

data class RecipeIngredientRequest(val ingredientId: Long? = null, @field:NotBlank val displayName: String, @field:DecimalMin("0.001") val quantity: BigDecimal, @field:NotBlank val unit: String, val specification: String? = null, val optionalItem: Boolean = false, val assetKey: String? = null, val usedInRecipe: Boolean = true)
data class RecipeStepRequest(@field:Min(1) val stepOrder: Int, @field:NotBlank val instructionText: String, @field:Min(1) val durationSeconds: Int, val activeCook: Boolean, val equipmentType: String? = null, val continuousGroup: String? = null, val dependsOnOrders: List<Int> = emptyList(), val reminderNote: String? = null, val shortTitle: String? = null, val heatLevel: String? = null, val technique: String? = null, val completionCriteria: String? = null, val troubleshooting: String? = null, val minDurationSeconds: Int? = null, val maxDurationSeconds: Int? = null, val safetyNote: String? = null)
data class RecipeRequest(@field:NotBlank val name: String, @field:NotBlank val category: String = "热菜", @field:NotBlank val cuisine: String = "家常菜", val flavorTags: List<String> = emptyList(), @field:NotBlank val difficulty: String = "初级", @field:DecimalMin("0.1") val servings: BigDecimal = BigDecimal.ONE, val sourceNote: String? = null, @field:Valid val ingredients: List<RecipeIngredientRequest> = emptyList(), @field:Valid val steps: List<RecipeStepRequest> = emptyList(), val expectedVersion: Long? = null)
data class RecipeResponse(val id: Long, val name: String, val category: String, val cuisine: String, val flavorTags: List<String>, val difficulty: String, val servings: BigDecimal, val sourceNote: String?, val status: RecipeStatus, val versionNumber: Int, val parentRecipeId: Long?, val version: Long, val ingredients: List<RecipeIngredientRequest>, val steps: List<RecipeStepRequest>, val familyId: Long, val catalogOrigin: String, val catalogKey: String? = null, val assetKey: String? = null)
data class RecipeVersionSummary(val id: Long, val name: String, val versionNumber: Int, val status: RecipeStatus)

@RestController
@RequestMapping("/api/v1")
class PhaseOneController(private val profiles: PersonProfileRepository, private val kitchens: KitchenConfigRepository, private val ingredients: IngredientRepository, private val recipes: RecipeRepository, private val catalog: FoodCatalogService, private val requirementStorage: FoodRequirementStorage) {
    @GetMapping("/profiles") @Transactional(readOnly = true) fun listProfiles(): List<ProfileResponse> {
        val people = profiles.findAllByWorkspaceIdAndArchivedFalseOrderByDisplayNameAsc(WorkspaceRequestContext.workspaceId())
        val requirements = requirementStorage.readProfiles(people.mapNotNull { it.id })
        return people.map { it.toResponse(requirements[it.id].orEmpty()) }
    }
    @PostMapping("/profiles") @ResponseStatus(HttpStatus.CREATED) @Transactional fun createProfile(@Valid @RequestBody request: ProfileRequest): ProfileResponse {
        catalog.lockRelease()
        return profiles.insertPersonalProfile(request, ingredients, catalog, requirementStorage).toResponse(requirementStorage)
    }
    @PutMapping("/profiles/{id}") @Transactional fun updateProfile(@PathVariable id: Long, @Valid @RequestBody request: ProfileRequest): ProfileResponse {
        catalog.lockRelease()
        val person = profiles.findByIdAndWorkspaceId(id, WorkspaceRequestContext.workspaceId()) ?: throw missing("档案", id)
        checkVersion(person.version, request.expectedVersion)
        val oldAllergies = person.allergies; val oldDietary = person.dietaryRestrictions
        val owner = FoodRequirementOwner.Profile(id)
        val allergy = request.allergySelection?.let { catalog.prepareRequirement("ALLERGY", it) }
        val dietary = request.dietarySelection?.let { catalog.prepareRequirement("DIETARY_RESTRICTION", it) }
        person.applyRequest(request, ingredients)
        if (allergy != null) person.allergies = join(allergy.legacyValues)
        if (dietary != null) person.dietaryRestrictions = join(dietary.legacyValues)
        if (allergy != null || dietary != null) person.foodRequirementsRevision += 1
        profiles.saveAndFlush(person)
        if (allergy != null || oldAllergies != person.allergies || requirementStorage.read(owner, "ALLERGY") == null)
            requirementStorage.replace(owner, "ALLERGY", allergy ?: catalog.prepareLegacy(split(person.allergies)), "PROFILE_SAVE")
        if (dietary != null || oldDietary != person.dietaryRestrictions || requirementStorage.read(owner, "DIETARY_RESTRICTION") == null)
            requirementStorage.replace(owner, "DIETARY_RESTRICTION", dietary ?: catalog.prepareLegacy(split(person.dietaryRestrictions)), "PROFILE_SAVE")
        return person.toResponse(requirementStorage.readProfiles(listOf(id))[id].orEmpty())
    }
    @DeleteMapping("/profiles/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) fun archiveProfile(@PathVariable id: Long) { (profiles.findByIdAndWorkspaceId(id, WorkspaceRequestContext.workspaceId()) ?: throw missing("档案", id)).also { it.archived = true }.let(profiles::save) }

    @GetMapping("/kitchens") fun listKitchens(): List<KitchenResponse> = kitchens.findAllByWorkspaceId(WorkspaceRequestContext.workspaceId()).sortedBy { it.id }.map { it.toResponse() }
    @PostMapping("/kitchens") @ResponseStatus(HttpStatus.CREATED) fun createKitchen(@Valid @RequestBody request: KitchenRequest): KitchenResponse { val workspaceId=WorkspaceRequestContext.workspaceId(); if (kitchens.countByWorkspaceId(workspaceId) > 0) throw Conflict("只能保留一套默认厨房，请修改现有配置"); return kitchens.save(KitchenConfig().applyRequest(request).apply { this.workspaceId=workspaceId }).toResponse() }
    @PutMapping("/kitchens/{id}") fun updateKitchen(@PathVariable id: Long, @Valid @RequestBody request: KitchenRequest): KitchenResponse = (kitchens.findByIdAndWorkspaceId(id, WorkspaceRequestContext.workspaceId()) ?: throw missing("厨房配置", id)).also { checkVersion(it.version, request.expectedVersion) }.applyRequest(request).let(kitchens::saveAndFlush).toResponse()

    @GetMapping("/ingredients") fun listIngredients(): List<IngredientResponse> = ingredients.findAllByOrderByNameAsc().map { it.toResponse() }
    @PostMapping("/ingredients") @ResponseStatus(HttpStatus.CREATED) @Transactional fun createIngredient(@Valid @RequestBody request: IngredientRequest): IngredientResponse {
        val ingredient = ingredients.saveAndFlush(Ingredient().applyRequest(request))
        catalog.registerLegacyIngredient(requireNotNull(ingredient.id), ingredient.name)
        return ingredient.toResponse()
    }

    @GetMapping("/recipes") @Transactional(readOnly = true) fun listRecipes(@RequestParam(defaultValue = "ALL") scope: RecipeScope = RecipeScope.ALL): List<RecipeResponse> = recipes.findAllByStatusNotOrderByNameAsc(RecipeStatus.ARCHIVED)
        .filter { it.workspaceId == WorkspaceRequestContext.workspaceId() || it.catalogOrigin == "BUILTIN" }
        .filter { it.catalogOrigin != "TEST_FIXTURE" }
        .filter { FeaturedRecipes.includes(scope, it.catalogKey) }
        .groupBy { it.parentRecipeId ?: it.id }.values.flatMap { family ->
            val published = family.filter { it.status == RecipeStatus.USABLE }.maxWithOrNull(compareBy<Recipe> { it.versionNumber }.thenBy { it.id })
            listOfNotNull(published) + family.filter { it.status == RecipeStatus.DRAFT }
        }.sortedBy { it.name }.map { it.toResponse() }
    @GetMapping("/recipes/{id}") @Transactional(readOnly = true) fun getRecipe(@PathVariable id: Long): RecipeResponse = visibleRecipe(id).toResponse()
    @GetMapping("/recipes/{id}/versions")
    @Transactional(readOnly = true)
    fun listRecipeVersions(@PathVariable id: Long): List<RecipeVersionSummary> {
        val source = visibleRecipe(id)
        val familyId = source.parentRecipeId ?: id
        return recipes.findAllByIdOrParentRecipeId(familyId, familyId).filter { it.workspaceId == WorkspaceRequestContext.workspaceId() || it.catalogOrigin == "BUILTIN" }
            .sortedWith(compareByDescending<Recipe> { it.versionNumber }.thenByDescending { it.id })
            .map { RecipeVersionSummary(requireNotNull(it.id), it.name, it.versionNumber, it.status) }
    }
    @PostMapping("/recipes") @ResponseStatus(HttpStatus.CREATED) @Transactional fun createRecipe(@Valid @RequestBody request: RecipeRequest): RecipeResponse = recipes.save(Recipe().applyRequest(request, ingredients).apply { workspaceId = WorkspaceRequestContext.workspaceId() }).toResponse()
    @PutMapping("/recipes/{id}") @Transactional fun updateRecipe(@PathVariable id: Long, @Valid @RequestBody request: RecipeRequest): RecipeResponse { val recipe = ownedRecipe(id); if (recipe.status != RecipeStatus.DRAFT) throw Conflict("已发布或归档菜谱不可原地修改，请建立新版本"); checkVersion(recipe.recordVersion, request.expectedVersion); return recipes.saveAndFlush(recipe.applyRequest(request, ingredients)).toResponse() }
    @PostMapping("/recipes/{id}/versions") @ResponseStatus(HttpStatus.CREATED) @Transactional fun newVersion(@PathVariable id: Long): RecipeResponse { val source = visibleRecipe(id); val copy = Recipe(name = source.name, category = source.category, cuisine = source.cuisine, flavorTags = source.flavorTags, difficulty = source.difficulty, servings = source.servings, sourceNote = source.sourceNote, catalogOrigin = if (source.catalogOrigin == "BUILTIN") "USER" else source.catalogOrigin, catalogKey = source.catalogKey, assetKey = source.assetKey, versionNumber = source.versionNumber + 1, parentRecipeId = source.parentRecipeId ?: source.id, workspaceId = WorkspaceRequestContext.workspaceId()); source.ingredients.forEach { copy.ingredients += RecipeIngredient(recipe = copy, ingredient = it.ingredient, displayName = it.displayName, quantity = it.quantity, unit = it.unit, specification = it.specification, optionalItem = it.optionalItem, usedInRecipe = it.usedInRecipe) }; source.steps.forEach { copy.steps += RecipeStep(recipe = copy, stepOrder = it.stepOrder, instructionText = it.instructionText, durationSeconds = it.durationSeconds, activeCook = it.activeCook, equipmentType = it.equipmentType, continuousGroup = it.continuousGroup, dependsOnOrders = it.dependsOnOrders, reminderNote = it.reminderNote, shortTitle = it.shortTitle, heatLevel = it.heatLevel, technique = it.technique, completionCriteria = it.completionCriteria, troubleshooting = it.troubleshooting, minDurationSeconds = it.minDurationSeconds, maxDurationSeconds = it.maxDurationSeconds, safetyNote = it.safetyNote) }; return recipes.saveAndFlush(copy).toResponse() }
    @PostMapping("/recipes/{id}/publish") @Transactional fun publishRecipe(@PathVariable id: Long): RecipeResponse {
        catalog.lockRelease()
        val recipe = ownedRecipe(id)
        require(recipe.status == RecipeStatus.DRAFT) { "只有草稿可以发布" }
        validatePublishable(recipe)
        catalog.requirePublishedIngredients(recipe.ingredients.map { requireNotNull(it.ingredient?.id) })
        catalog.requireIngredientNames(recipe.ingredients.map { requireNotNull(it.ingredient?.id) to it.displayName })
        recipe.status = RecipeStatus.USABLE
        return recipes.saveAndFlush(recipe).toResponse()
    }
    @DeleteMapping("/recipes/{id}") @Transactional @ResponseStatus(HttpStatus.NO_CONTENT) fun archiveRecipe(@PathVariable id: Long) { val recipe = ownedRecipe(id); recipe.status = RecipeStatus.ARCHIVED; recipes.save(recipe) }

    private fun visibleRecipe(id: Long): Recipe = recipes.findById(id).orElseThrow { missing("菜谱", id) }.takeIf { it.workspaceId == WorkspaceRequestContext.workspaceId() || it.catalogOrigin == "BUILTIN" } ?: throw missing("菜谱", id)
    private fun ownedRecipe(id: Long): Recipe = visibleRecipe(id).takeIf { it.workspaceId == WorkspaceRequestContext.workspaceId() && it.catalogOrigin == "USER" } ?: throw missing("菜谱", id)
}

private fun missing(type: String, id: Long) = NoSuchElementException("$type #$id 不存在")
private fun checkVersion(current: Long?, expected: Long?) { if (expected == null || current != expected) throw Conflict("记录版本已变化，请刷新后重试") }
private fun split(value: String) = value.split("|").filter { it.isNotBlank() }
private fun join(values: List<String>) = values.map(String::trim).filter(String::isNotBlank).distinct().joinToString("|")

/** The caller holds the catalog lock and owns the profile write transaction. */
internal fun PersonProfileRepository.insertPersonalProfile(request: ProfileRequest, ingredients: IngredientRepository,
    catalog: FoodCatalogService, requirementStorage: FoodRequirementStorage,
): PersonProfile {
    val allergy = request.allergySelection?.let { catalog.prepareRequirement("ALLERGY", it) } ?: catalog.prepareLegacy(request.allergies)
    val dietary = request.dietarySelection?.let { catalog.prepareRequirement("DIETARY_RESTRICTION", it) } ?: catalog.prepareLegacy(request.dietaryRestrictions)
    val person = PersonProfile().applyRequest(request, ingredients).apply {
        workspaceId = WorkspaceRequestContext.workspaceId()
        allergies = join(allergy.legacyValues)
        dietaryRestrictions = join(dietary.legacyValues)
    }
    saveAndFlush(person)
    val owner = FoodRequirementOwner.Profile(requireNotNull(person.id))
    requirementStorage.replace(owner, "ALLERGY", allergy, "PROFILE_SAVE")
    requirementStorage.replace(owner, "DIETARY_RESTRICTION", dietary, "PROFILE_SAVE")
    return person
}

internal fun PersonProfile.toResponse(requirementStorage: FoodRequirementStorage): ProfileResponse {
    val id = requireNotNull(id)
    return toResponse(requirementStorage.readProfiles(listOf(id))[id].orEmpty())
}

private fun PersonProfile.applyRequest(r: ProfileRequest, ingredients: IngredientRepository) = apply {
    displayName = r.displayName.trim(); ageGroup = r.ageGroup.trim(); hometown = r.hometown?.trim()?.ifBlank { null }; cuisinePreferences = join(r.cuisinePreferences); flavorPreferences = join(r.flavorPreferences); allergies = join(r.allergies); dietaryRestrictions = join(r.dietaryRestrictions); notes = r.notes?.trim()?.ifBlank { null }
    gender = r.gender ?: gender
    avatarMode = r.avatarMode ?: avatarMode
    val nextKey = r.avatarKey ?: avatarKey
    PersonAppearance.validate(avatarMode, nextKey)
    avatarKey = if (avatarMode == AvatarMode.AUTO) null else nextKey
    r.dislikedIngredientIds?.let { ids ->
        require(ids.size <= 200 && ids.distinct().size == ids.size && ids.all { it > 0 }) { "不喜欢食材请选择不同的标准食材" }
        val found = ingredients.findAllById(ids)
        require(found.size == ids.size) { "不喜欢食材包含不存在的标准食材" }
        dislikedIngredients.clear(); dislikedIngredients.addAll(found)
    }
}
private fun PersonProfile.toResponse(requirements: Map<String, FoodRequirementSelection> = emptyMap()) = ProfileResponse(requireNotNull(id), displayName, ageGroup, hometown, split(cuisinePreferences), split(flavorPreferences), split(allergies), split(dietaryRestrictions), notes, archived, version ?: 0, gender, avatarMode, PersonAppearance.resolve(ageGroup, gender, avatarMode, avatarKey), dislikedIngredients.mapNotNull { it.id }.sorted(), dislikedIngredients.map { DislikedIngredientView(requireNotNull(it.id), it.name) }.sortedBy { it.id }, requirements["ALLERGY"], requirements["DIETARY_RESTRICTION"])
private fun KitchenConfig.applyRequest(r: KitchenRequest) = apply { name = r.name.trim(); stoveBurners = r.stoveBurners; woks = r.woks; steamers = r.steamers; riceCookers = r.riceCookers; ovens = r.ovens; notes = r.notes?.trim()?.ifBlank { null } }
private fun KitchenConfig.toResponse() = KitchenResponse(requireNotNull(id), name, stoveBurners, woks, steamers, riceCookers, ovens, notes, version ?: 0)
private fun Ingredient.applyRequest(r: IngredientRequest) = apply { name = r.name.trim(); aliases = join(r.aliases); category = r.category.trim(); baseUnit = r.baseUnit.trim() }
private fun Ingredient.toResponse() = IngredientResponse(requireNotNull(id), name, split(aliases), category, baseUnit, assetKey)
private fun Recipe.applyRequest(r: RecipeRequest, ingredientRepository: IngredientRepository) = apply { require(r.ingredients.all { it.usedInRecipe || it.optionalItem }) { "只有可选食材可以设为不使用" }; name = r.name.trim(); category = r.category.trim(); cuisine = r.cuisine.trim(); flavorTags = join(r.flavorTags); difficulty = r.difficulty.trim(); servings = r.servings; sourceNote = r.sourceNote?.trim()?.ifBlank { null }; ingredients.clear(); r.ingredients.forEach { item -> ingredients += RecipeIngredient(recipe = this, ingredient = item.ingredientId?.let { ingredientRepository.findById(it).orElseThrow { missing("食材", it) } }, displayName = item.displayName.trim(), quantity = item.quantity, unit = item.unit.trim(), specification = item.specification?.trim()?.ifBlank { null }, optionalItem = item.optionalItem, usedInRecipe = item.usedInRecipe) }; steps.clear(); r.steps.sortedBy { it.stepOrder }.forEach { step -> steps += RecipeStep(recipe = this, stepOrder = step.stepOrder, instructionText = step.instructionText.trim(), durationSeconds = step.durationSeconds, activeCook = step.activeCook, equipmentType = step.equipmentType?.trim()?.ifBlank { null }, continuousGroup = step.continuousGroup?.trim()?.ifBlank { null }, dependsOnOrders = step.dependsOnOrders.distinct().sorted().joinToString(","), reminderNote = step.reminderNote?.trim()?.ifBlank { null }, shortTitle = step.shortTitle?.trim()?.ifBlank { null }, heatLevel = step.heatLevel, technique = step.technique, completionCriteria = step.completionCriteria, troubleshooting = step.troubleshooting, minDurationSeconds = step.minDurationSeconds, maxDurationSeconds = step.maxDurationSeconds, safetyNote = step.safetyNote) } }
private fun Recipe.toResponse() = RecipeResponse(requireNotNull(id), name, category, cuisine, split(flavorTags), difficulty, servings, sourceNote, status, versionNumber, parentRecipeId, recordVersion ?: 0, ingredients.map { RecipeIngredientRequest(it.ingredient?.id, it.displayName, it.quantity, it.unit, it.specification, it.optionalItem, it.ingredient?.assetKey, it.usedInRecipe) }, steps.map { RecipeStepRequest(it.stepOrder, it.instructionText, it.durationSeconds, it.activeCook, it.equipmentType, it.continuousGroup, it.dependsOnOrders.split(",").mapNotNull(String::toIntOrNull), it.reminderNote, it.shortTitle, it.heatLevel, it.technique, it.completionCriteria, it.troubleshooting, it.minDurationSeconds, it.maxDurationSeconds, it.safetyNote) }, parentRecipeId ?: requireNotNull(id), catalogOrigin, catalogKey, assetKey)
private fun validatePublishable(recipe: Recipe) {
    require(recipe.ingredients.isNotEmpty()) { "菜谱至少需要一项食材" }
    require(recipe.ingredients.any { it.usedInRecipe }) { "菜谱至少需要一项实际使用的食材" }
    require(recipe.ingredients.all { it.usedInRecipe || it.optionalItem }) { "只有可选食材可以设为不使用" }
    require(recipe.ingredients.all { it.ingredient?.id != null && it.quantity > BigDecimal.ZERO && it.unit.isNotBlank() }) { "所有食材须关联标准食材且有明确正数量和单位" }
    require(recipe.steps.isNotEmpty()) { "菜谱至少需要一个步骤" }
    val orders = recipe.steps.map { it.stepOrder }
    require(orders.size == orders.distinct().size) { "步骤序号不能重复" }
    require(recipe.steps.all { it.durationSeconds > 0 && it.instructionText.isNotBlank() }) { "每个步骤必须有说明和正时长" }
    require(recipe.steps.all { it.activeCook || !it.equipmentType.isNullOrBlank() || !it.reminderNote.isNullOrBlank() }) { "等待步骤须说明占用设备或提醒节点" }
    require(recipe.steps.all { (it.shortTitle?.length ?: 0) <= 80 && (it.heatLevel?.length ?: 0) <= 80 && listOf(it.technique,it.completionCriteria,it.troubleshooting,it.safetyNote).all { text -> (text?.length ?: 0) <= 500 } }) { "步骤说明过长" }
    require(recipe.steps.all { (it.minDurationSeconds == null || it.minDurationSeconds!! > 0) && (it.maxDurationSeconds == null || it.maxDurationSeconds!! >= (it.minDurationSeconds ?: 1)) }) { "步骤时长范围不正确" }
    val allowedEquipment = setOf("炒锅", "蒸锅", "灶台", "炉灶", "电饭煲", "烤箱", "WOK", "STEAMER", "BURNER", "RICE_COOKER", "OVEN")
    require(recipe.steps.all { it.equipmentType.isNullOrBlank() || it.equipmentType in allowedEquipment }) { "步骤使用了不支持的厨具类型" }
    recipe.steps.filter { !it.continuousGroup.isNullOrBlank() }.groupBy { it.continuousGroup }.values.forEach { group ->
        val sorted = group.map { it.stepOrder }.sorted()
        require(sorted.zipWithNext().all { (before, after) -> after == before + 1 }) { "连续操作组的步骤序号必须相邻" }
    }
    val dependencies = recipe.steps.associate { step ->
        step.stepOrder to step.dependsOnOrders.split(",").filter(String::isNotBlank).map(String::toInt).also { values ->
            require(values.all { it in orders && it != step.stepOrder }) { "步骤依赖必须引用其他存在的步骤" }
        }
    }
    val visiting = mutableSetOf<Int>()
    val visited = mutableSetOf<Int>()
    fun visit(order: Int) {
        require(order !in visiting) { "菜谱步骤不能形成循环依赖" }
        if (!visited.add(order)) return
        visiting += order
        dependencies.getValue(order).forEach(::visit)
        visiting -= order
    }
    orders.forEach(::visit)
}

@RestControllerAdvice
class ApiErrorHandler {
    @ExceptionHandler(NoSuchElementException::class)
    fun missing(error: NoSuchElementException) = ResponseEntity.status(HttpStatus.NOT_FOUND).body(mapOf("message" to error.message))

    @ExceptionHandler(IllegalArgumentException::class)
    fun invalid(error: IllegalArgumentException) = ResponseEntity.badRequest().body(mapOf("message" to error.message))

    @ExceptionHandler(ObjectOptimisticLockingFailureException::class)
    fun stale(error: ObjectOptimisticLockingFailureException) = ResponseEntity.status(HttpStatus.CONFLICT).body(mapOf("message" to "记录版本已变化，请刷新后重试"))
}
