package com.yanxu.android.ui.cooking

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import com.yanxu.android.theme.FarmhouseTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals

class DualKitchenSceneTest {
    @get:Rule val compose = createComposeRule()

    private fun member(id: Long, name: String, avatar: String) = JSONObject()
        .put("id", id).put("displayName", name).put("avatarKey", avatar).put("state", "ACTIVE")
    private fun task(id: Long, dish: String, state: String, equipment: String?, active: Boolean, itemId: Long = id) = JSONObject()
        .put("id", id).put("menuItemId", itemId).put("dishName", dish).put("state", state).put("equipmentType", equipment)
        .put("activeCook", active).put("shortTitle", "测试步骤").put("version", 1)

    @Test fun stationsAndCompletedDishesFollowActualState() {
        val members = listOf(member(1, "小王", "avatar.adult.masculine"), member(2, "小李", "avatar.adult.feminine"))
        val room = JSONObject().put("myMemberId", 1).put("equipment", JSONArray().put(JSONObject()
            .put("resource", "RICE_COOKER").put("label", "电饭煲").put("capacity", 1).put("inUse", 1)
            .put("holders", JSONArray().put("白米饭")).put("holderMenuItemIds", JSONArray().put(1))))
        val tasks = mutableStateOf(listOf(task(1, "白米饭", "RUNNING", "电饭煲", false), task(2, "宫保鸡丁", "NOT_STARTED", null, true)))
        compose.setContent { FarmhouseTheme { KitchenScene(room, members, mapOf(1L to 2L, 2L to 1L), tasks.value) } }
        compose.onNodeWithText("展开").performClick()
        compose.onNodeWithText("等待检查 · 白米饭 · 小李").assertExists()
        compose.onNodeWithText("还没有完成的菜品").assertExists()
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("小王的头像").fetchSemanticsNodes().isNotEmpty() && compose.onAllNodesWithContentDescription("小李的头像").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("小王的头像").assertExists()
        compose.onNodeWithContentDescription("小李的头像").assertExists()
        compose.runOnIdle { tasks.value = listOf(task(1, "白米饭", "COMPLETED", "电饭煲", false), task(2, "宫保鸡丁", "NOT_STARTED", null, true)) }
        compose.onNodeWithText("白米饭 · 已完成").assertExists()
        compose.onNodeWithText("等待检查 · 白米饭 · 小李").assertDoesNotExist()
    }

    @Test fun sameNamedDishesRemainSeparateUntilEveryStepOfEachIsCompleted() {
        val first = task(1, "同名菜", "COMPLETED", null, true, 10).put("continuousGroup", "炒制")
        val unfinished = task(2, "同名菜", "RUNNING", null, true, 10).put("continuousGroup", "炒制")
        val other = task(3, "同名菜", "COMPLETED", null, true, 20).put("continuousGroup", "炒制")
        val missing = task(4, "同名菜", "COMPLETED", null, true).apply { remove("menuItemId") }
        assertTrue(sameKitchenStepGroup(first, unfinished))
        assertFalse(sameKitchenStepGroup(first, other))
        assertFalse(sameKitchenStepGroup(first, missing))
        assertEquals(listOf(20L), completedKitchenDishes(listOf(first, unfinished, other, missing)).map { it.getLong("menuItemId") })
        unfinished.put("state", "COMPLETED")
        assertEquals(setOf(10L, 20L), completedKitchenDishes(listOf(first, unfinished, other)).map { it.getLong("menuItemId") }.toSet())
    }
    @Test fun senderReceiptReflectsOnlyCurrentAcceptedAssignment() {
        val task = task(40, "宫保鸡丁", "NOT_STARTED", null, true)
        fun handoff(id: Long, state: String) = JSONObject().put("id", id).put("taskId", 40)
            .put("fromMemberId", 1).put("toMemberId", 2).put("state", state)
        val accepted = handoff(10, "ACCEPTED")
        assertEquals(10L, latestAcceptedByPartner(listOf(accepted), listOf(task), mapOf(40L to 2L), 1)?.getLong("id"))
        assertEquals(10L, latestAcceptedByPartner(listOf(accepted), listOf(task), mapOf(40L to 2L), 1)?.getLong("id")) // identical refresh
        assertEquals(null, latestAcceptedByPartner(listOf(accepted, handoff(11, "PENDING")), listOf(task), mapOf(40L to 2L), 1))
        assertEquals(null, latestAcceptedByPartner(listOf(accepted), listOf(task), mapOf(40L to 1L), 1))
        task.put("state", "COMPLETED")
        assertEquals(null, latestAcceptedByPartner(listOf(accepted), listOf(task), mapOf(40L to 2L), 1))
    }

}
