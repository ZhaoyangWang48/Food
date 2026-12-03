package com.yanxu.api

import com.yanxu.api.market.*
import com.yanxu.api.catalogenhancement.*
import com.yanxu.api.phaseone.*
import com.yanxu.api.phasetwo.Conflict
import com.yanxu.api.phasetwo.MealInput
import com.yanxu.api.phasetwo.MealService
import com.yanxu.api.phasetwo.RestrictionEvaluator
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class PriceParsingTests {
    @Test fun outliersNeedEnoughComparableObservationsAndAllowOrdinaryChanges() {
        val history=listOf("2.0","2.1","2.2","2.3","2.4").map(String::toBigDecimal)
        assertTrue(PriceAnomalies.isOutlier(BigDecimal("20"),history))
        assertFalse(PriceAnomalies.isOutlier(BigDecimal("2.8"),history))
        assertFalse(PriceAnomalies.isOutlier(BigDecimal("20"),history.take(3)))
    }
    @Test fun unitConversionRejectsMassToCountAndPreservesVolume() {
        assertEquals(BigDecimal("0.00570000"),PriceUnits.unitPrice(BigDecimal("2.85"),"元／500克","克"))
        assertEquals(BigDecimal("0.01331000"),PriceUnits.unitPrice(BigDecimal("66.55"),"元／5升","毫升"))
        assertEquals(BigDecimal("0.00400000"),PriceUnits.unitPrice(BigDecimal("4"),"元/公斤","克"))
        assertNull(PriceUnits.unitPrice(BigDecimal("5.87"),"元/500克","个"))
        assertNull(PriceUnits.unitPrice(BigDecimal("2.21"),"元/袋","克"))
        assertNull(PriceUnits.quantityToBase(BigDecimal.ONE,"毫升","克"))
    }
    @Test fun publicSourceParserKeepsChannelsDatesAndRejectsChangedSpecification() {
        val mapper=JsonMapper.builder().build()
        val sample=mapper.readTree("""[{"ItemName":"西红柿","ItemLevel":"新鲜中等","ItemUnit":"元／500克","PriceDate":"2026-10-04","Price02":"1.48","Price03":"2.85","Price04":"2.95"}]""")
        val result=BeijingFgwParser.parse(sample,FgwMapping(1,"E000005","西红柿",null,"明确同品种"),LocalDate.of(2026,10,5))
        assertEquals(3,result.size)
        assertEquals(BigDecimal("2.85"),result.single { it.channel=="FARMERS_RETAIL" }.quote.rawPrice)
        assertTrue(result.all { it.quote.observedAt==LocalDate.of(2026,10,4) })
        assertThrows(IllegalArgumentException::class.java) { BeijingFgwParser.parse(sample,FgwMapping(1,"x","水果番茄",null,""),LocalDate.of(2026,10,5)) }
        assertThrows(IllegalArgumentException::class.java) { BeijingFgwParser.parse(sample,FgwMapping(1,"x","西红柿","有机",""),LocalDate.of(2026,10,5)) }
        assertTrue(BeijingFgwParser.parse(sample,FgwMapping(1,"x","西红柿",null,""),LocalDate.of(2026,10,3)).isEmpty())
        val missing=mapper.readTree("""[{"ItemName":"西红柿","ItemUnit":"元/斤","PriceDate":"2026-10-04","Price02":"0","Price03":"-","Price04":"0.00"}]""")
        assertTrue(BeijingFgwParser.parse(missing,FgwMapping(1,"x","西红柿",null,""),LocalDate.of(2026,10,5)).isEmpty())
    }
}

@SpringBootTest(properties=["yanxu.market.refresh.enabled=false"])
@Transactional
class CatalogMarketIntegrationTests @Autowired constructor(
    private val jdbc:JdbcTemplate,private val market:MarketPriceService,private val controller:PhaseOneController,
    private val templates:CatalogTemplateService,private val meals:MealService,private val mapper:tools.jackson.databind.ObjectMapper,
    private val restrictions: RestrictionEvaluator,
) {
    private fun ingredient(name:String)=jdbc.queryForObject("SELECT id FROM ingredients WHERE name=?",Long::class.java,name)!!
    private fun reference(id:Long,price:String="2.85",date:LocalDate=LocalDate.now(marketZone))=ImportPricesRequest("price-${UUID.randomUUID()}","110000","FARMERS_RETAIL","隔离测试价格","",listOf(ImportQuote(id,"test-product","标准规格","元/500克",BigDecimal(price),date)))

    @Test fun everyBuiltInIngredientSharesItsIllustrationWithTheMarket() {
        val custom = controller.createIngredient(IngredientRequest("目录回归-${UUID.randomUUID()}", category = "自定义", baseUnit = "克"))
        val contract = listOf(File("../shared/pixel-assets-v1.json"), File("shared/pixel-assets-v1.json")).single { it.isFile }
        val bindings = mapper.readTree(contract).required("assets").filter { it.path("category").asText() == "ingredient" }
        assertTrue(bindings.isNotEmpty())
        val catalog = controller.listIngredients().associateBy { it.name }
        val byId = market.priceList("110000", "FARMERS_RETAIL").items.associateBy { it.ingredientId }
        bindings.forEach { binding ->
            val name = binding.required("binding").required("standardIngredientName").asText()
            val key = binding.required("assetKey").asText()
            val standard = catalog.getValue(name)
            assertTrue(key.isNotBlank(), name)
            assertEquals(key, standard.assetKey, name)
            val item = mapper.readTree(mapper.writeValueAsString(byId.getValue(standard.id)))
            assertEquals(key, item.required("assetKey").asText(), name)
        }
        assertNull(catalog.getValue(custom.name).assetKey)
        assertNull(byId.getValue(custom.id).assetKey)
    }

    @Test fun marketAuditTimesPreserveDatabaseInstantsWithAnExplicitBeijingOffset() {
        val id=ingredient("番茄")
        market.importManual(reference(id))
        val expectedPriceEpoch=jdbc.queryForObject("SELECT UNIX_TIMESTAMP(fetched_at) FROM ingredient_price_quotes WHERE ingredient_id=? AND source_id='MANUAL' ORDER BY id DESC LIMIT 1",Long::class.java,id)!!
        val fetched=market.quote(id,"110000","FARMERS_RETAIL").fetchedAt!!
        assertEquals(expectedPriceEpoch,fetched.toEpochSecond())
        assertEquals(ZoneOffset.ofHours(8),fetched.offset)
        val historyTime=market.quoteHistory(id,"110000","FARMERS_RETAIL").first()["fetched_at"] as OffsetDateTime
        assertEquals(fetched,historyTime)
        jdbc.update("INSERT INTO price_refresh_runs(period_start,trigger_type,status,completed_at) VALUES(?,'TEST','SUCCEEDED',CURRENT_TIMESTAMP)",LocalDate.now(marketZone))
        val run=market.latestRun()!!
        val expectedRunEpoch=jdbc.queryForObject("SELECT UNIX_TIMESTAMP(started_at) FROM price_refresh_runs WHERE id=?",Long::class.java,run.id)!!
        val expectedCompletedEpoch=jdbc.queryForObject("SELECT UNIX_TIMESTAMP(completed_at) FROM price_refresh_runs WHERE id=?",Long::class.java,run.id)!!
        assertEquals(expectedRunEpoch,run.startedAt.toEpochSecond())
        assertEquals(expectedCompletedEpoch,run.completedAt!!.toEpochSecond())
        assertEquals(ZoneOffset.ofHours(8),run.startedAt.offset)
        assertEquals(ZoneOffset.ofHours(8),run.completedAt.offset)
        assertEquals(run,market.refreshHistory().first())
        val serialized=mapper.readTree(mapper.writeValueAsString(run))
        val serializedStart=OffsetDateTime.parse(serialized.path("startedAt").asText())
        assertEquals(expectedRunEpoch,serializedStart.toEpochSecond())
        assertEquals(ZoneOffset.ofHours(8),serializedStart.offset)
    }

    @Test fun importIsIdempotentRegionScopedAndRetainsSupersededHistory() {
        val id=ingredient("番茄")
        val initial=reference(id)
        assertEquals(1,market.importManual(initial).imported)
        assertEquals(market.importManual(initial),market.importManual(initial))
        assertThrows(Conflict::class.java) { market.importManual(initial.copy(sourceName="different")) }
        assertEquals(BigDecimal("0.00570000"),market.quote(id,"110000","FARMERS_RETAIL").unitPrice)
        assertEquals("BUDGET",market.quote(id,"310000","FARMERS_RETAIL").status)
        assertEquals("BUDGET",market.quote(id,"110000","SUPERMARKET_RETAIL").status)
        market.importManual(initial.copy(operationKey="revision-${UUID.randomUUID()}",quotes=initial.quotes.map { it.copy(rawPrice=BigDecimal("3.00")) }))
        assertEquals(BigDecimal("0.00600000"),market.quote(id,"110000","FARMERS_RETAIL").unitPrice)
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM ingredient_price_quotes WHERE ingredient_id=? AND source_id='MANUAL' AND external_code='test-product'",Int::class.java,id))
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM ingredient_price_quotes WHERE ingredient_id=? AND source_id='MANUAL' AND external_code='test-product' AND superseded=TRUE",Int::class.java,id))
    }
    @Test fun staleAndUnitMissingAreExplicitWithoutChangingObservationDate() {
        val id=ingredient("鸡蛋")
        val old=LocalDate.now(marketZone).minusDays(30)
        market.importManual(reference(id,"5.87",old))
        val egg=market.quote(id,"110000","FARMERS_RETAIL")
        assertNull(egg.unitPrice)
        assertEquals(BigDecimal("5.8700"),egg.displayPrice)
        assertEquals("MISSING",egg.status)
        assertEquals(old,egg.observedAt)
        val tomato=ingredient("番茄")
        market.importManual(reference(tomato,"2.85",old))
        assertEquals("STALE",market.quote(tomato,"110000","FARMERS_RETAIL").status)
        assertEquals(old,market.quote(tomato,"110000","FARMERS_RETAIL").observedAt)
    }
    @Test fun usageAndPurchaseCostUseRecipeServingsAndSharedStock() {
        // Exercise genuinely missing ingredients independently of the bundled budget basis.
        jdbc.update("DELETE FROM ingredient_budget_prices WHERE ingredient_id IN (SELECT id FROM ingredients WHERE name IN ('鸡蛋','大米'))")
        val id=ingredient("番茄")
        market.importManual(reference(id,"2.00"))
        jdbc.update("INSERT INTO inventory_balances(ingredient_id,quantity) VALUES(?,100) ON DUPLICATE KEY UPDATE quantity=100",id)
        val recipe=controller.listRecipes().single { it.name=="番茄炒蛋" && it.status==RecipeStatus.USABLE }
        val cost=market.estimate(mapOf(recipe.id to BigDecimal(4)),"110000","FARMERS_RETAIL")
        val line=cost.lines.single { it.ingredientId==id }
        assertEquals(BigDecimal("600.000"),line.requiredQuantity)
        assertEquals(BigDecimal("500.000"),line.purchaseQuantity)
        assertEquals(BigDecimal("2.40"),line.usageCost)
        assertEquals(BigDecimal("2.00"),line.purchaseCost)
        assertTrue(cost.missingIngredientIds.contains(ingredient("鸡蛋")))
        assertTrue(cost.qualityNote.contains("小计"))
        val rice=controller.listRecipes().single { it.name=="白米饭" && it.status==RecipeStatus.USABLE }
        val egg=ingredient("鸡蛋")
        market.importManual(reference(egg).copy(operationKey="egg-${UUID.randomUUID()}", quotes=listOf(
            ImportQuote(egg,"egg-test","标准规格","元/个",BigDecimal("1.20"),LocalDate.now(marketZone)))))
        val candidates=mapOf(recipe.id to recipe.servings,rice.id to rice.servings)
        val shared=market.candidateUsageCosts(candidates,"110000","FARMERS_RETAIL")
        candidates.forEach { (recipeId, servings) ->
            val separate=market.estimate(mapOf(recipeId to servings),"110000","FARMERS_RETAIL")
            assertEquals(separate.knownUsageCost.takeIf { separate.missingIngredientIds.isEmpty() },shared[recipeId])
        }
        assertNotNull(shared[recipe.id])
        assertNull(shared[rice.id])
    }
    @Test fun preferenceChangesDoNotRewriteExistingMealSnapshot() {
        val p=market.preferences()
        val meal=meals.createMeal(MealInput("设置快照测试","家常"))
        market.updatePreferences(PreferencesRequest("310000","上海","SUPERMARKET_RETAIL","朋友来访",7,14,p.version))
        assertEquals(p.regionCode,market.mealContext(meal.id).regionCode)
        assertEquals("310000",market.preferences().regionCode)
        assertThrows(Conflict::class.java) { market.updatePreferences(PreferencesRequest("110000","北京","FARMERS_RETAIL","家常",7,14,p.version)) }
    }
    @Test fun templatesAreReadOnlyUntilCopiedAndRetryDoesNotDuplicatePeople() {
        val before=jdbc.queryForObject("SELECT COUNT(*) FROM person_profiles",Int::class.java)
        val all=templates.templates()
        assertEquals(18,all.profiles.size)
        assertEquals(8,all.occasions.size)
        assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM person_profiles",Int::class.java))
        val request=CopyProfileTemplateRequest("示例复制测试","copy-${UUID.randomUUID()}")
        val first=templates.copy("shellfish",request)
        val second=templates.copy("shellfish",request)
        assertEquals(first.id,second.id)
        assertEquals(listOf("甲壳类"),first.allergies)
        assertEquals(before!!+1,jdbc.queryForObject("SELECT COUNT(*) FROM person_profiles",Int::class.java))
    }

    @Test fun databaseExamplesKeepConfirmedAllergiesAndDislikesWhenCopiedToAMeal() {
        val count = jdbc.queryForObject("SELECT COUNT(*) FROM profile_catalog_examples", Int::class.java)
        assertEquals(6, count)
        val examples = templates.templates().profiles.filter { it.id.startsWith("guest-") }
        assertEquals(6, examples.size)
        assertTrue(examples.all { it.profile.displayName.startsWith("示例·") && it.profile.dislikedIngredientIds.orEmpty().size >= 4 })
        val request = CopyProfileTemplateRequest(operationKey = "copy-${UUID.randomUUID()}")
        val profile = templates.copy("guest-qin", request)
        val replay = templates.copy("guest-qin", request)
        assertEquals(profile, replay)
        assertEquals(setOf("蛋类", "花生", "甲壳类"), profile.allergies.toSet())
        assertEquals(listOf("猪肉"), profile.dietaryRestrictions)
        assertEquals(3, profile.allergySelection?.conceptIds?.size)
        assertTrue(profile.allergySelection?.pendingText.orEmpty().isEmpty())
        assertEquals(setOf("大蒜", "洋葱", "青椒", "南瓜", "胡萝卜", "香菇"), profile.dislikedIngredients.map { it.name }.toSet())

        val meal = meals.createMeal(MealInput("示例档案验收", "家庭聚餐", profileIds = listOf(profile.id)))
        val recipeIds = controller.listRecipes().filter {
            it.status == RecipeStatus.USABLE && it.name in setOf("番茄炒蛋", "花生拌黄瓜", "青椒肉丝", "姜香蒸南瓜")
        }.map { it.id }
        assertEquals(4, recipeIds.size)
        val result = restrictions.evaluate(recipeIds, meal.participants, meal.id)
        assertTrue(result.conflicts.any { it.recipeName == "番茄炒蛋" && it.source == "ALLERGY" && it.severity == "HARD" })
        assertTrue(result.conflicts.any { it.recipeName == "花生拌黄瓜" && it.source == "ALLERGY" })
        assertTrue(result.conflicts.any { it.recipeName == "青椒肉丝" && it.source == "DIETARY_RESTRICTION" })
        assertTrue(result.warnings.any { it.recipeName == "姜香蒸南瓜" && it.matchedIngredient == "南瓜" && it.severity == "SOFT" })
        assertFalse(result.conflicts.any { it.recipeName == "姜香蒸南瓜" })
    }
    @Test fun detailedRecipesAreLatestFamiliesAndOldVersionStaysAddressable() {
        val catalog=controller.listRecipes().filter { it.catalogOrigin in setOf("BUILTIN","SHOWCASE") && it.status==RecipeStatus.USABLE }
        val everyday = catalog.filter { it.sourceNote == "宴序双人份家常菜谱" }
        val detailed = catalog - everyday.toSet()
        assertEquals(40, catalog.size)
        assertEquals(40, catalog.map { it.familyId }.distinct().size)
        assertEquals(8, everyday.size)
        assertEquals(24, everyday.sumOf { it.steps.size })
        everyday.forEach { recipe ->
            assertEquals(recipe.catalogKey!!.replaceFirst("recipe.", "dish."), recipe.assetKey)
            assertTrue(recipe.ingredients.all { it.ingredientId != null && it.quantity > BigDecimal.ZERO }, recipe.name)
            recipe.steps.forEachIndexed { index, step ->
                assertEquals(index + 1, step.stepOrder)
                assertEquals(if (index == 0) emptyList() else listOf(index), step.dependsOnOrders)
                assertTrue(step.durationSeconds > 0 && !step.shortTitle.isNullOrBlank())
                assertFalse(step.technique.isNullOrBlank())
                assertFalse(step.completionCriteria.isNullOrBlank())
                assertFalse(step.troubleshooting.isNullOrBlank())
            }
        }
        assertEquals(204,detailed.sumOf { it.steps.size })
        detailed.forEach { recipe ->
            assertTrue(recipe.steps.size>=6,recipe.name)
            recipe.steps.forEach { step ->
                assertFalse(step.shortTitle.isNullOrBlank(),recipe.name)
                assertFalse(step.completionCriteria.isNullOrBlank(),recipe.name)
                assertFalse(step.technique.isNullOrBlank(),recipe.name)
                assertFalse(step.troubleshooting.isNullOrBlank(),recipe.name)
                assertTrue(step.dependsOnOrders.all { it<step.stepOrder },recipe.name)
            }
        }
        val tomato=catalog.single { it.name=="番茄炒蛋" }
        val original=controller.getRecipe(tomato.familyId)
        assertEquals(4,original.steps.size)
        assertEquals(1,original.versionNumber)
        val copied=controller.newVersion(tomato.id)
        assertEquals(tomato.steps,copied.steps)
        assertEquals(tomato.familyId,copied.familyId)
        val published=controller.publishRecipe(copied.id)
        assertEquals(published.id,controller.listRecipes().single { it.familyId==tomato.familyId && it.status==RecipeStatus.USABLE }.id)
    }

    @Test fun recipeHistoryIncludesArchivedAndOlderPublishedVersionsFromTheSameFamily() {
        val featured = controller.listRecipes(RecipeScope.FEATURED).filter { it.status == RecipeStatus.USABLE }
        val tomato = featured.single { it.name == "番茄炒蛋" }
        val original = controller.getRecipe(tomato.familyId)
        val other = featured.first { it.familyId != tomato.familyId }
        val firstPersonalVersion = controller.newVersion(tomato.id)
        val published = controller.publishRecipe(firstPersonalVersion.id)
        val draft = controller.newVersion(published.id)
        controller.archiveRecipe(firstPersonalVersion.id)

        val history = controller.listRecipeVersions(draft.id)
        assertEquals(listOf(draft.id, published.id, tomato.id, original.id), history.map { it.id })
        assertEquals(listOf(RecipeStatus.DRAFT, RecipeStatus.ARCHIVED, RecipeStatus.USABLE, RecipeStatus.USABLE), history.map { it.status })
        assertEquals(history, controller.listRecipeVersions(original.id))
        assertTrue(controller.listRecipeVersions(other.id).none { row -> history.any { it.id == row.id } })
        assertEquals(RecipeStatus.USABLE, controller.getRecipe(original.id).status)
    }
}
