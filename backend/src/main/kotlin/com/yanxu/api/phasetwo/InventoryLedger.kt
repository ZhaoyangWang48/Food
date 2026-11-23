package com.yanxu.api.phasetwo

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.support.GeneratedKeyHolder
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.sql.Statement
import com.yanxu.api.ops.WorkspaceRequestContext

data class ConsumptionRecordView(val mealId: Long?, val sourceType: String, val quantity: BigDecimal)
data class ReceiptAvailability(val tracked: Boolean, val reversibleQuantity: BigDecimal, val consumedQuantity: BigDecimal?, val consumptionRecords: List<ConsumptionRecordView>)

/** All writers share ingredient-row locks; callers own the encompassing business transaction. */
@Service
class InventoryLedger(private val jdbc: JdbcTemplate) {
    private val zero = BigDecimal.ZERO
    private fun workspaceId() = WorkspaceRequestContext.workspaceId()

    fun lockIngredients(ids: Collection<Long>): Map<Long, BigDecimal> = ids.distinct().sorted().associateWith { id ->
        jdbc.update("INSERT IGNORE INTO inventory_balances(ingredient_id,quantity,workspace_id) VALUES(?,0,?)", id, workspaceId())
        val balance = jdbc.queryForObject("SELECT quantity FROM inventory_balances WHERE ingredient_id=? AND workspace_id=? FOR UPDATE", BigDecimal::class.java, id, workspaceId())!!
        val lots = jdbc.query("SELECT remaining_quantity FROM inventory_lots WHERE ingredient_id=? AND workspace_id=? ORDER BY id FOR UPDATE", { rs, _ -> rs.getBigDecimal(1) }, id, workspaceId()).fold(zero, BigDecimal::add)
        check(balance.compareTo(lots) == 0) { "食材 #$id 库存批次与余额不一致，请先核对库存账" }
        balance
    }

    fun receive(id: Long, quantity: BigDecimal, unit: String, source: String, sourceId: Long?, key: String, note: String, purchaseLineId: Long? = null) {
        require(quantity > zero) { "入库数量必须大于零" }
        val current = lockIngredients(listOf(id)).getValue(id)
        val movement = movement(id, quantity, unit, source, sourceId, key, note)
        insert("INSERT INTO inventory_lots(ingredient_id,purchase_line_id,origin_movement_id,source_type,initial_quantity,remaining_quantity,workspace_id) VALUES(?,?,?,?,?,?,?)", id, purchaseLineId, movement, source, quantity, quantity, workspaceId())
        jdbc.update("UPDATE inventory_balances SET quantity=?,version=version+1 WHERE ingredient_id=? AND workspace_id=?", current.add(quantity), id, workspaceId())
    }

    fun consume(id: Long, quantity: BigDecimal, unit: String, source: String, sourceId: Long?, key: String, note: String, mealId: Long? = null) {
        require(quantity > zero) { "消耗数量必须大于零" }
        val current = lockIngredients(listOf(id)).getValue(id)
        require(current >= quantity) { "食材 #$id 库存不足，不能扣成负数" }
        val lots = jdbc.query("SELECT id,remaining_quantity FROM inventory_lots WHERE ingredient_id=? AND workspace_id=? AND remaining_quantity>0 ORDER BY id FOR UPDATE", { rs, _ -> rs.getLong(1) to rs.getBigDecimal(2) }, id, workspaceId())
        val movement = movement(id, quantity.negate(), unit, source, sourceId, key, note)
        allocate(lots, quantity, movement, source, mealId)
        jdbc.update("UPDATE inventory_balances SET quantity=?,version=version+1 WHERE ingredient_id=? AND workspace_id=?", current.subtract(quantity), id, workspaceId())
    }

    fun reversePurchase(id: Long, lineId: Long, quantity: BigDecimal, unit: String, key: String) {
        require(quantity > zero) { "撤回数量必须大于零" }
        val current = lockIngredients(listOf(id)).getValue(id)
        val lots = jdbc.query("SELECT id,remaining_quantity FROM inventory_lots WHERE ingredient_id=? AND purchase_line_id=? AND workspace_id=? AND remaining_quantity>0 ORDER BY id DESC FOR UPDATE", { rs, _ -> rs.getLong(1) to rs.getBigDecimal(2) }, id, lineId, workspaceId())
        val available = lots.fold(zero) { sum, row -> sum.add(row.second) }
        if (available < quantity) throw Conflict("这笔采购已有消耗，最多可撤回 ${available.stripTrailingZeros().toPlainString()} $unit", "PURCHASE_ALREADY_CONSUMED", mapOf("lineId" to lineId, "reversibleQuantity" to available))
        val movement = movement(id, quantity.negate(), unit, "PURCHASE_REVERSAL", lineId, key, "采购记录更正；保留原入库及消耗事实")
        allocate(lots, quantity, movement, "PURCHASE_REVERSAL", null)
        jdbc.update("UPDATE inventory_balances SET quantity=?,version=version+1 WHERE ingredient_id=? AND workspace_id=?", current.subtract(quantity), id, workspaceId())
    }

    fun availability(lineId: Long, bought: BigDecimal, locked: Boolean = false): ReceiptAvailability {
        val lock = if (locked) " FOR UPDATE" else ""
        val lots = jdbc.query("SELECT initial_quantity,remaining_quantity FROM inventory_lots WHERE purchase_line_id=? AND workspace_id=? ORDER BY id$lock", { rs, _ -> rs.getBigDecimal(1) to rs.getBigDecimal(2) }, lineId, workspaceId())
        if (lots.isEmpty()) return ReceiptAvailability(false, zero, null, emptyList())
        val allocations = jdbc.query("""SELECT a.meal_id,a.source_type,a.quantity FROM inventory_allocations a
            JOIN inventory_lots l ON l.id=a.lot_id WHERE l.purchase_line_id=?
            ORDER BY a.id$lock""", { rs, _ -> ConsumptionRecordView(rs.getLong(1).takeUnless { rs.wasNull() }, rs.getString(2), rs.getBigDecimal(3)) }, lineId)
        val reversals = allocations.filter { it.sourceType == "PURCHASE_REVERSAL" }.fold(zero) { sum, row -> sum.add(row.quantity) }
        val netReceived = lots.fold(zero) { sum, lot -> sum.add(lot.first) }.subtract(reversals)
        val tracked = netReceived.compareTo(bought) == 0
        val records = allocations.filter { it.sourceType != "PURCHASE_REVERSAL" }.groupBy { it.mealId to it.sourceType }
            .map { (key, rows) -> ConsumptionRecordView(key.first, key.second, rows.fold(zero) { sum, row -> sum.add(row.quantity) }) }
        val reversible = lots.fold(zero) { sum, lot -> sum.add(lot.second) }
        // Never label an unexplained historical amount as consumed merely because no lot remains.
        return ReceiptAvailability(tracked, reversible, if (tracked) records.fold(zero) { sum, row -> sum.add(row.quantity) } else null, records)
    }

    private fun allocate(lots: List<Pair<Long, BigDecimal>>, quantity: BigDecimal, movementId: Long, source: String, mealId: Long?) {
        var left = quantity
        lots.forEach { (lot, available) ->
            if (left > zero) {
                val take = left.min(available)
                jdbc.update("UPDATE inventory_lots SET remaining_quantity=remaining_quantity-? WHERE id=?", take, lot)
                jdbc.update("INSERT INTO inventory_allocations(lot_id,movement_id,meal_id,source_type,quantity) VALUES(?,?,?,?,?)", lot, movementId, mealId, source, take)
                left = left.subtract(take)
            }
        }
        check(left.compareTo(zero) == 0) { "库存批次不足，本次事务已取消" }
    }

    private fun movement(id: Long, quantity: BigDecimal, unit: String, source: String, sourceId: Long?, key: String, note: String): Long {
        val reused = jdbc.query("SELECT id FROM inventory_movements WHERE operation_key=? AND ingredient_id=? AND workspace_id=? FOR UPDATE", { rs, _ -> rs.getLong(1) }, key, id, workspaceId()).isNotEmpty()
        if (reused) throw Conflict("操作标识已用于另一笔库存记录，请重新发起操作", "OPERATION_KEY_REUSED")
        return insert("INSERT INTO inventory_movements(ingredient_id,delta_quantity,unit,source_type,source_id,operation_key,note,workspace_id) VALUES(?,?,?,?,?,?,?,?)", id, quantity, unit, source, sourceId, key, note, workspaceId())
    }

    private fun insert(sql: String, vararg values: Any?): Long {
        val holder = GeneratedKeyHolder()
        jdbc.update({ c -> c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS).apply { values.forEachIndexed { index, value -> setObject(index + 1, value) } } }, holder)
        return requireNotNull(holder.key).toLong()
    }
}
