package com.yanxu.api.market

import com.yanxu.api.phasetwo.Conflict
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import com.yanxu.api.ops.WorkspaceRequestContext
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.sql.ResultSet
import java.time.LocalDate
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

val marketZone: ZoneId = ZoneId.of("Asia/Shanghai")
val priceChannels = setOf("FARMERS_RETAIL", "SUPERMARKET_RETAIL", "WHOLESALE_REFERENCE")
data class UserPreferences(val regionCode: String, val regionName: String, val channel: String, val defaultOccasion: String, val freshDays: Int, val staleDays: Int, val version: Long)
data class PreferencesRequest(val regionCode: String, val regionName: String, val channel: String, val defaultOccasion: String, val freshDays: Int = 7, val staleDays: Int = 14, val expectedVersion: Long)
data class MarketContext(val regionCode: String, val regionName: String, val channel: String)
data class PriceItem(val ingredientId: Long, val name: String, val baseUnit: String, val status: String, val unitPrice: BigDecimal?, val displayUnit: String, val displayPrice: BigDecimal?, val observedAt: LocalDate?, val fetchedAt: OffsetDateTime?, val sourceName: String?, val sourceUrl: String?, val specification: String?, val qualityNote: String, val seasonalMonths: List<Int> = emptyList(), val seasonalityNote: String = "暂无已核实的地区季节资料", val mappingStatus: String = "MISSING_SOURCE", val assetKey: String? = null)
data class PriceCoverage(val total: Int, val priced: Int, val missing: Int)
data class RefreshRun(val id: Long, val periodStart: LocalDate, val status: String, val startedAt: OffsetDateTime, val completedAt: OffsetDateTime?, val importedCount: Int, val skippedCount: Int, val errorCount: Int, val message: String?)
data class PriceList(val regionCode: String, val channel: String, val items: List<PriceItem>, val coverage: PriceCoverage, val latestRun: RefreshRun?)
data class IngredientCostLine(val ingredientId: Long, val name: String, val requiredQuantity: BigDecimal, val inventoryQuantity: BigDecimal, val purchaseQuantity: BigDecimal, val baseUnit: String, val unitPrice: BigDecimal?, val usageCost: BigDecimal?, val purchaseCost: BigDecimal?, val status: String, val observedAt: LocalDate?, val sourceName: String?)
data class MenuCostEstimate(val knownUsageCost: BigDecimal, val knownPurchaseCost: BigDecimal, val missingIngredientIds: List<Long>, val lines: List<IngredientCostLine>, val regionCode: String, val channel: String, val qualityNote: String = "已知部分的小计；缺价不按零价处理，过期行情仅作历史参考。")
data class ImportQuote(val ingredientId: Long, val externalCode: String, val specification: String, val rawUnit: String, val rawPrice: BigDecimal, val observedAt: LocalDate, val qualityNote: String = "人工记录，未独立核验")
data class ImportPricesRequest(@field:NotBlank val operationKey: String, val regionCode: String, val channel: String, @field:NotBlank val sourceName: String, val sourceUrl: String, val quotes: List<ImportQuote>)
data class ImportResult(val imported: Int, val unchanged: Int)

/** Price conversion is dimensional: mass, volume and count must never cross without evidence. */
object PriceUnits {
    fun quantityToBase(quantity: BigDecimal, unit: String, baseUnit: String): BigDecimal? {
        val normalized = unit.trim().lowercase()
        if (normalized == baseUnit.trim().lowercase()) return quantity
        val mass = mapOf("克" to BigDecimal.ONE, "g" to BigDecimal.ONE, "千克" to BigDecimal(1000), "公斤" to BigDecimal(1000), "kg" to BigDecimal(1000), "斤" to BigDecimal(500))
        val volume = mapOf("毫升" to BigDecimal.ONE, "ml" to BigDecimal.ONE, "升" to BigDecimal(1000), "l" to BigDecimal(1000))
        val set = if (baseUnit in setOf("克", "g")) mass else if (baseUnit in setOf("毫升", "ml")) volume else return null
        return set[normalized]?.multiply(quantity)
    }
    fun unitPrice(rawPrice: BigDecimal, rawUnit: String, baseUnit: String): BigDecimal? {
        val unit = rawUnit.replace("／", "/").replace(" ", "").removePrefix("元/")
        val match = Regex("^(\\d+(?:\\.\\d+)?)?(克|g|千克|公斤|kg|斤|毫升|ml|升|l|个|枚)$", RegexOption.IGNORE_CASE).matchEntire(unit) ?: return null
        val qty = match.groupValues[1].ifBlank { "1" }.toBigDecimal()
        val itemUnit = if (match.groupValues[2] == "枚") "个" else match.groupValues[2]
        val divisor = quantityToBase(qty, itemUnit, baseUnit) ?: return null
        if (divisor <= BigDecimal.ZERO) return null
        val normalized=rawPrice.divide(divisor, 8, RoundingMode.HALF_UP)
        require(normalized <= BigDecimal("99999999")) { "换算后单价超过可支持范围，请核对单位" }
        return normalized
    }
}

/** Flag large deviations with enough comparable observations; never invent or silently delete prices. */
object PriceAnomalies {
    fun isOutlier(value: BigDecimal, comparable: List<BigDecimal>): Boolean {
        if (comparable.size < 5) return false
        val sorted=comparable.sorted()
        val median=sorted[sorted.size/2]
        val deviations=sorted.map { (it-median).abs() }.sorted()
        val mad=deviations[deviations.size/2]
        val threshold=(mad*BigDecimal(6)).max(median*BigDecimal("0.8"))
        return (value-median).abs()>threshold
    }
}

@Service
class MarketPriceService(private val jdbc: JdbcTemplate, private val mapper: ObjectMapper) {
    private fun ensurePreferences() {
        val workspaceId=WorkspaceRequestContext.workspaceId()
        jdbc.update("""INSERT IGNORE INTO user_preferences(workspace_id,region_code,region_name,channel,default_occasion,fresh_days,stale_days,version)
            SELECT ?,region_code,region_name,channel,default_occasion,fresh_days,stale_days,0 FROM user_preferences WHERE workspace_id=1
            """, workspaceId)
    }
    fun preferences(): UserPreferences {
        return jdbc.queryForObject("SELECT * FROM user_preferences WHERE workspace_id=?", { rs, _ -> UserPreferences(rs.getString("region_code"), rs.getString("region_name"), rs.getString("channel"), rs.getString("default_occasion"), rs.getInt("fresh_days"), rs.getInt("stale_days"), rs.getLong("version")) }, WorkspaceRequestContext.workspaceId())!!
    }

    @Transactional
    fun updatePreferences(r: PreferencesRequest): UserPreferences {
        validateContext(r.regionCode, r.channel)
        require(r.regionName.isNotBlank() && r.regionName.length <= 80 && r.defaultOccasion.isNotBlank() && r.defaultOccasion.length <= 80) { "请填写地区名称和常用场合" }
        require(r.freshDays in 1..30 && r.staleDays in r.freshDays..90) { "价格新鲜度范围不正确" }
        ensurePreferences()
        val changed = jdbc.update("UPDATE user_preferences SET region_code=?,region_name=?,channel=?,default_occasion=?,fresh_days=?,stale_days=?,version=version+1 WHERE workspace_id=? AND version=?", r.regionCode, r.regionName.trim(), r.channel, r.defaultOccasion.trim(), r.freshDays, r.staleDays, WorkspaceRequestContext.workspaceId(), r.expectedVersion)
        if (changed != 1) throw Conflict("设置已变化，请刷新后重试")
        return preferences()
    }

    fun mealContext(mealId: Long): MarketContext = jdbc.query("SELECT region_code,region_name,channel FROM meal_market_context WHERE meal_id=?", { rs, _ -> MarketContext(rs.getString(1), rs.getString(2), rs.getString(3)) }, mealId).firstOrNull() ?: preferences().let { MarketContext(it.regionCode, it.regionName, it.channel) }

    @Transactional
    fun snapshotDefaults(mealId: Long) {
        val p = preferences()
        jdbc.update("INSERT IGNORE INTO meal_market_context(meal_id,region_code,region_name,channel) VALUES(?,?,?,?)", mealId, p.regionCode, p.regionName, p.channel)
    }

    @Transactional
    fun saveMealContext(mealId: Long, regionCode: String, channel: String): MarketContext {
        validateContext(regionCode, channel)
        val p = preferences()
        val name = if (regionCode == "110000") "北京" else if (regionCode == p.regionCode) p.regionName else regionCode
        jdbc.update("INSERT INTO meal_market_context(meal_id,region_code,region_name,channel) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE region_code=VALUES(region_code),region_name=VALUES(region_name),channel=VALUES(channel)", mealId, regionCode, name, channel)
        return MarketContext(regionCode, name, channel)
    }

    fun quote(ingredientId: Long, regionCode: String, channel: String): PriceItem = priceList(regionCode, channel).items.firstOrNull { it.ingredientId == ingredientId } ?: throw NoSuchElementException("食材不存在")

    fun priceList(regionCode: String, channel: String): PriceList {
        validateContext(regionCode, channel)
        val p = preferences()
        val today = LocalDate.now(marketZone)
        val sql = """SELECT i.id,i.name,i.base_unit,i.asset_key,q.id AS market_quote_id,q.unit_price,q.raw_unit,q.raw_price,q.observed_at,UNIX_TIMESTAMP(q.fetched_at) AS fetched_at_epoch,q.source_name,q.source_url,q.specification,q.quality_note,
            s.months,s.description,m.mapping_status,m.notes AS mapping_note,
            b.unit_price AS budget_price,b.source_name AS budget_source,b.notes AS budget_notes
            FROM ingredients i
            LEFT JOIN ingredient_price_quotes q ON q.id=(SELECT qq.id FROM ingredient_price_quotes qq WHERE qq.ingredient_id=i.id AND qq.region_code=? AND qq.channel=? AND qq.superseded=FALSE ORDER BY qq.observed_at DESC,qq.fetched_at DESC,qq.id DESC LIMIT 1)
            LEFT JOIN seasonality_references s ON s.ingredient_id=i.id AND s.region_code=?
            LEFT JOIN price_product_mappings m ON m.ingredient_id=i.id AND m.source_id='BEIJING_FGW'
            LEFT JOIN ingredient_budget_prices b ON b.ingredient_id=i.id AND b.base_unit=i.base_unit
            ORDER BY i.name"""
        val items = jdbc.query(sql, { rs, _ ->
            val date = rs.getDate("observed_at")?.toLocalDate()
            val marketPrice = rs.getBigDecimal("unit_price")
            val budgetPrice = rs.getBigDecimal("budget_price")
            val budgetOnly = rs.getObject("market_quote_id") == null && budgetPrice != null
            val price = if (budgetOnly) budgetPrice else marketPrice
            val days = date?.let { ChronoUnit.DAYS.between(it, today) }
            val status = if (price == null) "MISSING" else if (budgetOnly) "BUDGET" else if (days!! <= p.freshDays) "FRESH" else if (days <= p.staleDays) "AGING" else "STALE"
            val note = rs.getString("quality_note") ?: if (regionCode != "110000") "该地区暂无可用来源；不会沿用北京行情" else rs.getString("mapping_note") ?: "尚无匹配规格的公开报价，可手动录入有日期的参考价"
            PriceItem(rs.getLong("id"), rs.getString("name"), rs.getString("base_unit"), status, price,
                if (budgetOnly) "元/${rs.getString("base_unit")}" else rs.getString("raw_unit") ?: "元/${rs.getString("base_unit")}",
                if (budgetOnly) budgetPrice else rs.getBigDecimal("raw_price"),
                if (budgetOnly) null else date, if (budgetOnly) null else rs.marketTime("fetched_at_epoch"),
                if (budgetOnly) rs.getString("budget_source") else rs.getString("source_name"),
                if (budgetOnly) null else rs.getString("source_url"),
                if (budgetOnly) "备餐预算基准" else rs.getString("specification"),
                if (budgetOnly) rs.getString("budget_notes") else note,
                rs.getString("months")?.split(",")?.mapNotNull(String::toIntOrNull) ?: emptyList(),
                rs.getString("description") ?: "暂无已核实的地区季节资料",
                if (regionCode == "110000") rs.getString("mapping_status") ?: "MISSING_SOURCE" else "MISSING_SOURCE",
                assetKey = rs.getString("asset_key"))
        }, regionCode, channel, regionCode)
        return PriceList(regionCode, channel, items, PriceCoverage(items.size, items.count { it.unitPrice != null }, items.count { it.unitPrice == null }), latestRun())
    }

    fun seasonalIngredientIds(regionCode: String, month: Int): Set<Long> {
        require(month in 1..12)
        return jdbc.query("SELECT ingredient_id FROM seasonality_references WHERE region_code=? AND FIND_IN_SET(?,months)>0", { rs, _ -> rs.getLong(1) }, regionCode, month.toString()).toSet()
    }

    @Transactional(readOnly = true)
    fun estimate(recipePortions: Map<Long, BigDecimal>, regionCode: String, channel: String): MenuCostEstimate {
        validateContext(regionCode, channel)
        require(recipePortions.size <= 30 && recipePortions.values.all { it > BigDecimal.ZERO && it <= BigDecimal(100) }) { "菜品份量应大于0且不超过100" }
        return estimateWithInputs(recipePortions, regionCode, channel, estimateInputs(regionCode, channel))
    }

    private data class EstimateInputs(val prices: Map<Long, PriceItem>, val balances: Map<Long, BigDecimal>)

    private fun estimateInputs(regionCode: String, channel: String) = EstimateInputs(
        priceList(regionCode, channel).items.associateBy { it.ingredientId },
        jdbc.query("SELECT ingredient_id,quantity FROM inventory_balances WHERE workspace_id=?", { rs, _ -> rs.getLong(1) to rs.getBigDecimal(2) }, WorkspaceRequestContext.workspaceId()).toMap(),
    )

    /** Share a single price and inventory snapshot across candidate scores. */
    @Transactional(readOnly = true)
    internal fun candidateUsageCosts(recipePortions: Map<Long, BigDecimal>, regionCode: String, channel: String): Map<Long, BigDecimal?> {
        validateContext(regionCode, channel)
        require(recipePortions.values.all { it > BigDecimal.ZERO && it <= BigDecimal(100) }) { "菜品份量应大于0且不超过100" }
        if (recipePortions.isEmpty()) return emptyMap()
        val inputs = estimateInputs(regionCode, channel)
        return recipePortions.mapValues { (id, portions) ->
            val estimate = estimateWithInputs(mapOf(id to portions), regionCode, channel, inputs)
            estimate.knownUsageCost.takeIf { estimate.missingIngredientIds.isEmpty() }
        }
    }

    private fun estimateWithInputs(recipePortions: Map<Long, BigDecimal>, regionCode: String, channel: String, inputs: EstimateInputs): MenuCostEstimate {
        val quantities = linkedMapOf<Long, BigDecimal>()
        val unmapped = linkedSetOf<Long>()
        recipePortions.forEach { (recipeId, servings) ->
            val rows = jdbc.queryForList("SELECT ri.ingredient_id,ri.quantity,ri.unit,i.base_unit,r.servings FROM recipes r JOIN recipe_ingredients ri ON ri.recipe_id=r.id LEFT JOIN ingredients i ON i.id=ri.ingredient_id WHERE r.id=? AND ri.used_in_recipe=TRUE AND (i.category IS NULL OR i.category<>'调味料')", recipeId)
            require(rows.isNotEmpty()) { "菜谱 #$recipeId 缺少结构化食材" }
            rows.forEach { row ->
                val ingredientId = (row["ingredient_id"] as? Number)?.toLong() ?: throw IllegalArgumentException("菜谱食材未关联标准食材")
                val quantity = (row["quantity"] as BigDecimal).multiply(servings).divide(row["servings"] as BigDecimal, 8, RoundingMode.HALF_UP)
                val converted = PriceUnits.quantityToBase(quantity, row["unit"].toString(), row["base_unit"].toString())
                if (converted == null) unmapped += ingredientId else quantities[ingredientId] = (quantities[ingredientId] ?: BigDecimal.ZERO) + converted
            }
        }
        val lines = (quantities.keys + unmapped).map { id ->
            val q = quantities[id] ?: BigDecimal.ZERO
            val have = inputs.balances[id] ?: BigDecimal.ZERO
            val purchase = (q - have).max(BigDecimal.ZERO)
            val price = inputs.prices.getValue(id)
            val unitPrice = if (id in unmapped) null else price.unitPrice
            IngredientCostLine(id, price.name, q.setScale(3, RoundingMode.HALF_UP), have, purchase.setScale(3, RoundingMode.HALF_UP), price.baseUnit, unitPrice, unitPrice?.multiply(q)?.setScale(2, RoundingMode.HALF_UP), unitPrice?.multiply(purchase)?.setScale(2, RoundingMode.HALF_UP), if (id in unmapped) "UNIT_UNMATCHED" else price.status, price.observedAt, price.sourceName)
        }
        return MenuCostEstimate(lines.mapNotNull { it.usageCost }.fold(BigDecimal.ZERO, BigDecimal::add).setScale(2), lines.mapNotNull { it.purchaseCost }.fold(BigDecimal.ZERO, BigDecimal::add).setScale(2), lines.filter { it.unitPrice == null }.map { it.ingredientId }, lines, regionCode, channel)
    }

    @Transactional
    fun importManual(r: ImportPricesRequest): ImportResult {
        require(r.operationKey.length in 1..80 && r.quotes.size in 1..200) { "请提供操作编号以及1–200条价格" }
        validateContext(r.regionCode, r.channel)
        require(r.sourceName.isNotBlank() && r.sourceName.length <= 120 && r.sourceUrl.length <= 500) { "来源名称或链接不正确" }
        require(r.sourceUrl.isBlank() || r.sourceUrl.startsWith("https://") || r.sourceUrl.startsWith("http://")) { "来源链接须为http或https" }
        val hash = sha256(mapper.writeValueAsString(r))
        // One low-frequency import at a time; the lock also serializes identical operation keys.
        ensurePreferences()
        jdbc.queryForObject("SELECT id FROM user_preferences WHERE workspace_id=? FOR UPDATE", Int::class.java, WorkspaceRequestContext.workspaceId())
        val previous = jdbc.queryForList("SELECT request_hash,result_json FROM price_import_operations WHERE operation_key=?", r.operationKey).firstOrNull()
        if (previous != null) {
            if (previous["request_hash"] != hash) throw Conflict("同一操作编号不能对应不同报价")
            return mapper.readValue(previous["result_json"].toString(), ImportResult::class.java)
        }
        val result = importQuotes("MANUAL", r.regionCode, r.channel, r.sourceName, r.sourceUrl, r.quotes)
        jdbc.update("INSERT INTO price_import_operations(operation_key,request_hash,result_json) VALUES(?,?,?)", r.operationKey, hash, mapper.writeValueAsString(result))
        return result
    }

    @Transactional
    fun importQuotes(sourceId: String, regionCode: String, channel: String, sourceName: String, sourceUrl: String, quotes: List<ImportQuote>): ImportResult {
        validateContext(regionCode, channel)
        var added = 0
        var unchanged = 0
        val units=quotes.map { it.ingredientId }.distinct().associateWith { id -> jdbc.query("SELECT base_unit FROM ingredients WHERE id=?",{ rs, _ -> rs.getString(1) },id).firstOrNull() ?: throw NoSuchElementException("食材 #$id 不存在") }
        quotes.sortedBy { it.observedAt }.forEach { q ->
            require(q.rawPrice > BigDecimal.ZERO && q.rawPrice <= BigDecimal("1000000")) { "参考价必须为正数，零值缺测不能导入" }
            require(!q.observedAt.isAfter(LocalDate.now(marketZone)) && q.observedAt >= LocalDate.of(2000,1,1)) { "行情日期不正确" }
            require(q.externalCode.length in 1..80 && q.specification.length <= 255 && q.rawUnit.length in 1..80 && q.qualityNote.length <= 500) { "报价字段过长或不完整" }
            val baseUnit = units.getValue(q.ingredientId)
            val normalized = PriceUnits.unitPrice(q.rawPrice, q.rawUnit, baseUnit)
            val comparable = if (normalized == null) emptyList() else jdbc.query("SELECT unit_price FROM ingredient_price_quotes WHERE ingredient_id=? AND source_id=? AND region_code=? AND channel=? AND specification=? AND superseded=FALSE AND observed_at<? AND observed_at>=? AND unit_price IS NOT NULL ORDER BY observed_at DESC LIMIT 14", { rs, _ -> rs.getBigDecimal(1) },q.ingredientId,sourceId,regionCode,channel,q.specification,q.observedAt,q.observedAt.minusDays(14))
            val anomaly=normalized!=null && PriceAnomalies.isOutlier(normalized,comparable)
            val note = q.qualityNote + if (normalized == null) "；原单位不能安全换算为菜谱单位，未纳入合计" else if (anomaly) "；偏离近期同规格行情明显，保留来源原值，请核对" else ""
            val fingerprint = sha256(listOf(q.ingredientId,sourceId,q.externalCode,regionCode,channel,q.specification,q.rawUnit,q.observedAt,q.rawPrice.stripTrailingZeros().toPlainString()).joinToString("|"))
            val existing = jdbc.queryForList("SELECT id FROM ingredient_price_quotes WHERE fingerprint=?", fingerprint).firstOrNull()
            jdbc.update("UPDATE ingredient_price_quotes SET superseded=TRUE WHERE ingredient_id=? AND source_id=? AND external_code=? AND region_code=? AND channel=? AND specification=? AND observed_at=? AND fingerprint<>?", q.ingredientId, sourceId, q.externalCode, regionCode, channel, q.specification, q.observedAt, fingerprint)
            if (existing == null) {
                jdbc.update("""INSERT INTO ingredient_price_quotes(ingredient_id,source_id,external_code,region_code,channel,specification,raw_unit,raw_price,unit_price,base_unit,observed_at,source_name,source_url,quality_note,fingerprint) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",q.ingredientId,sourceId,q.externalCode,regionCode,channel,q.specification,q.rawUnit,q.rawPrice,normalized,baseUnit,q.observedAt,sourceName,sourceUrl,note.take(500),fingerprint)
                added++
            } else {
                jdbc.update("UPDATE ingredient_price_quotes SET superseded=FALSE,fetched_at=CURRENT_TIMESTAMP WHERE fingerprint=?", fingerprint)
                unchanged++
            }
        }
        return ImportResult(added, unchanged)
    }

    fun latestRun(): RefreshRun? = jdbc.query("SELECT *,UNIX_TIMESTAMP(started_at) AS started_at_epoch,UNIX_TIMESTAMP(completed_at) AS completed_at_epoch FROM price_refresh_runs ORDER BY id DESC LIMIT 1", { rs, _ -> runFrom(rs) }).firstOrNull()
    fun refreshHistory(): List<RefreshRun> = jdbc.query("SELECT *,UNIX_TIMESTAMP(started_at) AS started_at_epoch,UNIX_TIMESTAMP(completed_at) AS completed_at_epoch FROM price_refresh_runs ORDER BY id DESC LIMIT 20", { rs, _ -> runFrom(rs) })
    fun quoteHistory(ingredientId: Long, regionCode: String, channel: String): List<Map<String, Any?>> {
        validateContext(regionCode, channel)
        return jdbc.query("SELECT id,raw_unit,raw_price,unit_price,observed_at,UNIX_TIMESTAMP(fetched_at) AS fetched_at_epoch,source_name,source_url,specification,quality_note,superseded FROM ingredient_price_quotes WHERE ingredient_id=? AND region_code=? AND channel=? ORDER BY observed_at DESC,id DESC LIMIT 90", { rs, _ ->
            mapOf("id" to rs.getLong("id"),"raw_unit" to rs.getString("raw_unit"),"raw_price" to rs.getBigDecimal("raw_price"),"unit_price" to rs.getBigDecimal("unit_price"),"observed_at" to rs.getDate("observed_at").toLocalDate(),"fetched_at" to rs.marketTime("fetched_at_epoch"),"source_name" to rs.getString("source_name"),"source_url" to rs.getString("source_url"),"specification" to rs.getString("specification"),"quality_note" to rs.getString("quality_note"),"superseded" to rs.getBoolean("superseded"))
        },ingredientId,regionCode,channel)
    }
    private fun runFrom(rs: ResultSet) = RefreshRun(rs.getLong("id"),rs.getDate("period_start").toLocalDate(),rs.getString("status"),requireNotNull(rs.marketTime("started_at_epoch")),rs.marketTime("completed_at_epoch"),rs.getInt("imported_count"),rs.getInt("skipped_count"),rs.getInt("error_count"),rs.getString("message"))
    // MySQL TIMESTAMP is an instant. Reading its epoch in SQL avoids JDBC/session/JVM
    // timezone disagreement; only market audit clocks are projected to an explicit Beijing offset.
    private fun ResultSet.marketTime(epochColumn: String): OffsetDateTime? =
        (getObject(epochColumn) as? Number)?.toLong()?.let { Instant.ofEpochSecond(it).atZone(marketZone).toOffsetDateTime() }
    private fun validateContext(regionCode: String, channel: String) { require(regionCode.matches(Regex("[0-9]{6}")) && channel in priceChannels) { "请使用6位地区代码和支持的购买渠道" } }
}

fun sha256(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

@RestController
@RequestMapping("/api/v1")
class MarketController(private val prices: MarketPriceService) {
    @GetMapping("/preferences") fun preferences() = prices.preferences()
    @PutMapping("/preferences") fun preferences(@RequestBody request: PreferencesRequest) = prices.updatePreferences(request)
    @GetMapping("/market/prices") fun prices(@RequestParam(required=false) regionCode: String?, @RequestParam(required=false) channel: String?): PriceList { val p=prices.preferences(); return prices.priceList(regionCode ?: p.regionCode,channel ?: p.channel) }
    @GetMapping("/market/prices/{ingredientId}/history") fun history(@PathVariable ingredientId: Long,@RequestParam regionCode:String,@RequestParam channel:String)=prices.quoteHistory(ingredientId,regionCode,channel)
    @PostMapping("/market/import") fun importPrices(@Valid @RequestBody request:ImportPricesRequest)=prices.importManual(request)
    @GetMapping("/market/refresh-runs") fun runs()=prices.refreshHistory()
    @GetMapping("/meals/{mealId}/market-context") fun mealContext(@PathVariable mealId:Long)=prices.mealContext(mealId)
}
