package com.yanxu.android.data

/** Presentation only: these mappings never alter a person's stored restrictions or safety rules. */
enum class DiningRestrictionKind(val label: String) {
    ALLERGY("过敏"), DIETARY("禁食"), DISLIKE("不喜欢（软偏好）")
}

data class DiningRestrictionBadge(val kind: DiningRestrictionKind, val text: String, val assetKey: String?) {
    val description: String get() = "${kind.label}：$text"
}

private val ingredientArtworkByName = PixelAssetRegistry.labels
    .filterKeys { it.startsWith("ingredient.") }.entries.associate { it.value to it.key }

/** Exact display aliases only. A broad category like fish must not look like a specific bass. */
fun diningRestrictionAsset(text: String): String? = when (text.trim()) {
    "辣椒", "不吃辣", "忌辣" -> "restriction.chili"
    else -> ingredientArtworkByName[text.trim()]
}

fun diningRestrictionBadges(
    allergies: List<String>, dietary: List<String>, dislikes: List<String>
): List<DiningRestrictionBadge> {
    // An explicitly empty/unknown legacy entry does not become a danger or safe badge.
    val nonRestriction = setOf("", "无", "没有", "暂无", "无过敏", "无禁食", "未填写", "未指定", "未知", "待确认")
    fun badges(kind: DiningRestrictionKind, values: List<String>) = values.map(String::trim)
        .filterNot { it in nonRestriction }.distinct()
        .map { DiningRestrictionBadge(kind, it, diningRestrictionAsset(it)) }
    return badges(DiningRestrictionKind.ALLERGY, allergies) +
        badges(DiningRestrictionKind.DIETARY, dietary) + badges(DiningRestrictionKind.DISLIKE, dislikes)
}
