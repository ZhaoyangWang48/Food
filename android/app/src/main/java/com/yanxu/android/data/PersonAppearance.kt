package com.yanxu.android.data

val personAgeChoices = listOf("未指定", "儿童", "成人", "长者")
val personGenderChoices = linkedMapOf("UNSPECIFIED" to "未填写", "FEMALE" to "女", "MALE" to "男", "OTHER" to "其他")
val personAvatarChoices: Map<String, String> get() = PixelAssetRegistry.labels.filterKeys { it.startsWith("avatar.") }

/** Only explicitly entered age groups and gender participate; names and notes never do. */
fun automaticPersonAvatar(ageGroup: String, gender: String): String {
    val age = when(ageGroup) {
        "儿童", "幼儿", "青少年" -> "child"
        "成人", "青年", "中年" -> "adult"
        "老人", "老年", "长者" -> "elder"
        else -> return "avatar.unknown.neutral"
    }
    val appearance = when(gender) { "MALE" -> "masculine"; "FEMALE" -> "feminine"; else -> "neutral" }
    return "avatar.$age.$appearance"
}

fun personAvatarKey(ageGroup: String, gender: String, mode: String, key: String?): String =
    if(mode == "MANUAL" && key in personAvatarChoices) key!! else automaticPersonAvatar(ageGroup, gender)

/** An empty value means no information was supplied, even if the meal was confirmed. */
fun restrictionSummary(values: List<String>): String = values.joinToString("、").ifBlank { "未填写，请核对" }

fun compactPersonList(values:List<String>,emptyText:String):String =
    if(values.isEmpty())emptyText else values.take(2).joinToString("、")+if(values.size>2)" 等${values.size}项"else""
