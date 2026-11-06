package com.yanxu.api.phaseone

enum class Gender { UNSPECIFIED, FEMALE, MALE, OTHER }
enum class AvatarMode { AUTO, MANUAL }
data class DislikedIngredientView(val id: Long, val name: String)

object PersonAppearance {
    val avatarKeys = setOf("avatar.child.masculine", "avatar.child.feminine", "avatar.child.neutral",
        "avatar.adult.masculine", "avatar.adult.feminine", "avatar.adult.neutral",
        "avatar.elder.masculine", "avatar.elder.feminine", "avatar.elder.neutral", "avatar.unknown.neutral")
    fun validate(mode: AvatarMode, key: String?) {
        require(key == null || key in avatarKeys) { "头像请选择有效的十种人物素材" }
        require(mode != AvatarMode.MANUAL || key in avatarKeys) { "手动头像须明确选择人物素材" }
    }
    fun resolve(ageGroup: String, gender: Gender, mode: AvatarMode, key: String?): String {
        validate(mode, key)
        if (mode == AvatarMode.MANUAL) return requireNotNull(key)
        val age = when (ageGroup.trim()) {
            "儿童", "幼儿", "青少年" -> "child"
            "成人", "青年", "中年" -> "adult"
            "老人", "老年", "长者" -> "elder"
            else -> return "avatar.unknown.neutral"
        }
        val suffix = when (gender) { Gender.MALE -> "masculine"; Gender.FEMALE -> "feminine"; else -> "neutral" }
        return "avatar.$age.$suffix"
    }
}
