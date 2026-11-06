package com.yanxu.android

import com.yanxu.android.data.*
import org.junit.Assert.*
import org.junit.Test

class DiningRestrictionsTest {
    @Test fun mapsOnlyExactKnownFoodAndExplicitChiliAliases() {
        assertEquals("ingredient.peanut", diningRestrictionAsset("花生"))
        assertEquals("restriction.chili", diningRestrictionAsset("不吃辣"))
        assertNull(diningRestrictionAsset("鱼类"))
        assertNull(diningRestrictionAsset("可能对花生过敏"))
        assertNull(diningRestrictionAsset("不吃辣但偶尔可以"))
    }
    @Test fun sameFoodRetainsItsCategoryAndSoftPreferenceNeverBecomesProhibition() {
        val badges = diningRestrictionBadges(listOf("花生"), listOf("不吃辣"), listOf("辣椒"))
        assertEquals(listOf(DiningRestrictionKind.ALLERGY, DiningRestrictionKind.DIETARY, DiningRestrictionKind.DISLIKE), badges.map { it.kind })
        assertEquals("不喜欢（软偏好）：辣椒", badges.last().description)
    }
    @Test fun unknownOrExplicitNoRestrictionNeverProducesFalseSafetyOrDanger() {
        assertTrue(diningRestrictionBadges(listOf("无", "未知"), listOf("未填写"), emptyList()).isEmpty())
        val unknown = diningRestrictionBadges(listOf("牛奶"), emptyList(), emptyList()).single()
        assertNull(unknown.assetKey)
        assertEquals("过敏：牛奶", unknown.description)
    }
    @Test fun allEntriesRetainedForOverflowAndDuplicateSourcesRemainSeparate() {
        val badges = diningRestrictionBadges(listOf("花生", "花生", "鸡蛋"), listOf("花生", "猪肉"), listOf("豆腐"))
        assertEquals(5, badges.size)
        assertEquals(listOf("花生", "鸡蛋", "花生", "猪肉", "豆腐"), badges.map { it.text })
    }
}
