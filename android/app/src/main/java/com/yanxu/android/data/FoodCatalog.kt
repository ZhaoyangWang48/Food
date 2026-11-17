package com.yanxu.android.data

import org.json.JSONObject

/** Load one consistent published catalog; a changing release requires a fresh read. */
suspend fun loadPublishedFoodCatalog(): List<JSONObject> {
    val all = mutableListOf<JSONObject>()
    var version: Long? = null
    var total: Int
    do {
        val page = LocalApi.objectRequest("GET", "/food-catalog?offset=${all.size}&limit=100")
        val nextVersion = page.getLong("catalogVersion")
        if (version != null && version != nextVersion) throw IllegalStateException("食材库已更新，请重新加载")
        version = nextVersion
        total = page.getInt("total")
        val next = page.list("items")
        if (next.isEmpty() && all.size < total) throw IllegalStateException("食材库读取不完整，请重试")
        all.addAll(next)
    } while (all.size < total)
    return all.distinctBy { it.optLong("id") }
}
