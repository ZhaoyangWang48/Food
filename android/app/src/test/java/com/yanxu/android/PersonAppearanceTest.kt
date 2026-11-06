package com.yanxu.android

import com.yanxu.android.data.*
import org.junit.Assert.*
import org.junit.Test

class PersonAppearanceTest {
    @Test fun unknownAgeRemainsGenericEvenWhenGenderIsFilled(){
        listOf("","未指定","23岁","大学阶段（旧值）","退休厨师").forEach{age->
            listOf("UNSPECIFIED","FEMALE","MALE","OTHER").forEach{gender->assertEquals("avatar.unknown.neutral",automaticPersonAvatar(age,gender))}
        }
    }
    @Test fun knownAgeGroupsUseOnlyExplicitGender(){
        assertEquals("avatar.child.neutral",automaticPersonAvatar("青少年","UNSPECIFIED"))
        assertEquals("avatar.adult.neutral",automaticPersonAvatar("中年","OTHER"))
        assertEquals("avatar.elder.feminine",automaticPersonAvatar("老人","FEMALE"))
        assertEquals("avatar.adult.masculine",automaticPersonAvatar("青年","MALE"))
    }
    @Test fun manualAvatarDoesNotRequireMatchingAgeOrGender(){
        assertEquals("avatar.child.feminine",personAvatarKey("长者","UNSPECIFIED","MANUAL","avatar.child.feminine"))
        assertEquals("avatar.elder.neutral",personAvatarKey("长者","UNSPECIFIED","AUTO","avatar.child.feminine"))
        assertEquals("avatar.unknown.neutral",personAvatarKey("自由填写","MALE","MANUAL","unregistered.asset"))
    }
    @Test fun avatarWhitelistHasExactlyTenChoicesAndEveryAutoResultIsRegistered(){
        assertEquals(10,personAvatarChoices.size)
        listOf("儿童","幼儿","青少年","成人","青年","中年","老人","老年","长者","未指定").forEach{age->
            personGenderChoices.keys.forEach{gender->assertTrue(automaticPersonAvatar(age,gender) in personAvatarChoices)}
        }
    }
    @Test fun emptyRestrictionsNeverClaimNoAllergyAndExplicitLegacyTextSurvives(){
        assertEquals("未填写，请核对",restrictionSummary(emptyList()))
        assertEquals("无",restrictionSummary(listOf("无")))
        assertEquals("花生、旧备注：待核对",restrictionSummary(listOf("花生","旧备注：待核对")))
    }
    @Test fun cardsKeepFirstTwoValuesAndTotalWhileDetailsRemainComplete(){
        val values=listOf("花生","鸡蛋","牛奶","小麦")
        assertEquals("花生、鸡蛋 等4项",compactPersonList(values,"未填写，请核对"))
        assertEquals("花生、鸡蛋、牛奶、小麦",restrictionSummary(values))
        assertEquals("未填写，请核对",compactPersonList(emptyList(),"未填写，请核对"))
        assertEquals("无",compactPersonList(listOf("无"),"未填写，请核对"))
    }
}
