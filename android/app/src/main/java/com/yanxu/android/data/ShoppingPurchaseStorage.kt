package com.yanxu.android.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Kept per service and meal, so changing a debug endpoint cannot replay another database's commands. */
class DeviceShoppingPurchaseJournal(context:Context,mealId:Long):ShoppingPurchaseJournal {
    private val prefs=context.applicationContext.getSharedPreferences(ApiEndpoint.scopedName("shopping-purchase-journal"),Context.MODE_PRIVATE)
    private val key="${ApiEndpoint.restBaseUrl}|${ApiEndpoint.scopedName("account")}|$mealId"
    override fun read():ShoppingJournalSnapshot {
        val text=prefs.getString(key,null)?:return ShoppingJournalSnapshot()
        // A malformed journal is not silently erased or retried as a fresh purchase.
        val root=JSONObject(text)
        val pending=root.list("pending").map { row ->
            val c=row.getJSONObject("command")
            ShoppingPendingPurchase(row.getJSONObject("line").toShoppingLine(),ShoppingPurchaseCommand(c.getBoolean("desiredState"),c.getString("quantity"),c.str("actualUnitPrice").takeIf{it.isNotBlank()},c.getLong("expectedVersion"),c.getString("operationKey")),ShoppingSyncPhase.valueOf(row.getString("phase")),row.str("message"))
        }
        val drafts=root.list("drafts").associate{it.getLong("id") to ShoppingDraft(it.str("quantity"),it.str("price"),if(it.isNull("expectedVersion"))null else it.getLong("expectedVersion"))}
        return ShoppingJournalSnapshot(pending,drafts)
    }
    override suspend fun write(value:ShoppingJournalSnapshot)=withContext(Dispatchers.IO) {
        val body=JSONObject().put("pending",JSONArray().apply{value.pending.forEach{item->
            val c=item.command
            put(JSONObject().put("line",item.line.storedJson()).put("command",JSONObject().put("desiredState",c.desiredState).put("quantity",c.quantity).put("actualUnitPrice",c.actualUnitPrice?:JSONObject.NULL).put("expectedVersion",c.expectedVersion).put("operationKey",c.operationKey)).put("phase",item.phase.name).put("message",item.message))
        }}).put("drafts",JSONArray().apply{value.drafts.forEach{(id,d)->put(JSONObject().put("id",id).put("quantity",d.quantity).put("price",d.price).put("expectedVersion",d.expectedVersion?:JSONObject.NULL))}})
        check(prefs.edit().putString(key,body.toString()).commit()){ "无法保存采购操作到本机；尚未发送，请重试" }
    }
}

private fun ShoppingLine.storedJson()=JSONObject().put("id",id).put("ingredientId",ingredientId).put("ingredientName",name).put("category",category).put("requestedQuantity",quantity).put("unit",unit).put("estimatedUnitPrice",estimate?:JSONObject.NULL).put("priceSource",source).put("priceUpdatedAt",priceDate).put("checked",checked).put("boughtQuantity",bought?:JSONObject.NULL).put("actualUnitPrice",actualPrice?:JSONObject.NULL).put("version",version).put("canPurchase",canPurchase).put("purchaseReason",purchaseReason).put("canUndo",canUndo).put("undoReason",undoReason).put("reversibleQuantity",reversibleQuantity).put("consumedQuantity",consumedQuantity?:JSONObject.NULL).put("suggestedPurchaseQuantity",suggestedPurchaseQuantity).put("consumptionRecords",JSONArray().apply{consumptionRecords.forEach{put(JSONObject().put("mealId",it.mealId?:JSONObject.NULL).put("sourceType",it.sourceType).put("quantity",it.quantity))}})
    .put("requiredQuantity", requiredQuantity ?: JSONObject.NULL).put("coveredByStockQuantity", coveredByStockQuantity)
