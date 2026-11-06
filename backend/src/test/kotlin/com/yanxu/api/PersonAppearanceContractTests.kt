package com.yanxu.api

import com.yanxu.api.phaseone.AvatarMode
import com.yanxu.api.phaseone.Gender
import com.yanxu.api.phaseone.PersonAppearance
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** Pure appearance rules: no Spring, datasource, files, or services. */
class PersonAppearanceContractTests {
    @Test fun autoUsesOnlyTheExplicitAgeWhitelistAndGenderSuffix() {
        val ages = mapOf("儿童" to "child", "幼儿" to "child", "青少年" to "child",
            "成人" to "adult", "青年" to "adult", "中年" to "adult",
            "老人" to "elder", "老年" to "elder", "长者" to "elder")
        val suffixes = mapOf(Gender.MALE to "masculine", Gender.FEMALE to "feminine",
            Gender.OTHER to "neutral", Gender.UNSPECIFIED to "neutral")
        ages.forEach { (age, group) -> suffixes.forEach { (gender, suffix) ->
            assertEquals("avatar.$group.$suffix", PersonAppearance.resolve(age, gender, AvatarMode.AUTO, null))
        } }
        assertEquals("avatar.adult.feminine", PersonAppearance.resolve(" 成人 ", Gender.FEMALE, AvatarMode.AUTO, null))
    }

    @Test fun freeTextAgesNeverGuessAgeOrGenderAndAutoDoesNotReuseManualAppearance() {
        listOf("", "unknown", "成年男子", "老年朋友", "12岁", "60", "成人（女）", "未填写").forEach { age ->
            Gender.entries.forEach { gender ->
                assertEquals("avatar.unknown.neutral", PersonAppearance.resolve(age, gender, AvatarMode.AUTO, null))
            }
        }
        assertEquals("avatar.child.masculine", PersonAppearance.resolve("儿童", Gender.MALE, AvatarMode.AUTO, "avatar.elder.feminine"))
    }

    @Test fun manualAcceptsExactlyTenAvatarKeysAndRejectsPathsDishKeysAndMissingChoice() {
        val expected = setOf("avatar.child.masculine", "avatar.child.feminine", "avatar.child.neutral",
            "avatar.adult.masculine", "avatar.adult.feminine", "avatar.adult.neutral",
            "avatar.elder.masculine", "avatar.elder.feminine", "avatar.elder.neutral", "avatar.unknown.neutral")
        assertEquals(expected, PersonAppearance.avatarKeys)
        expected.forEach { key ->
            assertDoesNotThrow { PersonAppearance.validate(AvatarMode.MANUAL, key) }
            assertEquals(key, PersonAppearance.resolve("自由年龄", Gender.UNSPECIFIED, AvatarMode.MANUAL, key))
        }
        listOf(null, "", "dish.tomato_egg", "../avatar.adult.feminine", "pixel_v1/avatar.adult.feminine.png", "avatar.unknown.feminine").forEach { key ->
            assertThrows(IllegalArgumentException::class.java) { PersonAppearance.validate(AvatarMode.MANUAL, key) }
        }
        assertDoesNotThrow { PersonAppearance.validate(AvatarMode.AUTO, null) }
        assertThrows(IllegalArgumentException::class.java) { PersonAppearance.validate(AvatarMode.AUTO, "../secret") }
    }
}
