package com.yanxu.api.phasethree

data class KitchenIdentityInput(val displayName: String, val avatarKey: String, val deviceSecret: String)
data class CreateKitchenInput(val expectedMealVersion: Long, val identity: KitchenIdentityInput)
data class JoinKitchenInput(val code: String, val identity: KitchenIdentityInput)
data class KitchenMemberView(val id: Long, val role: String, val displayName: String, val avatarKey: String, val state: String, val connected: Boolean = false)
data class KitchenView(
    val mealId: Long, val sessionId: Long, val state: String, val revision: Long,
    val structureRevision: Long, val myMemberId: Long, val members: List<KitchenMemberView>,
    val proposedPlanId: Long?, val activePlanId: Long?, val serverNowEpochMillis: Long,
    val schedule: ScheduleView? = null, val assignments: List<KitchenAssignmentView> = emptyList(),
    val confirmations: List<Long> = emptyList(), val handoffs: List<KitchenHandoffView> = emptyList(), val equipment: List<KitchenEquipmentView> = emptyList(),
    val mealOwner: Boolean = false,
    val mealStatus: String? = null,
)
data class KitchenCreateResult(val kitchen: KitchenView, val inviteCode: String, val expiresAtEpochMillis: Long)
data class KitchenAssignmentView(val taskId: Long, val suggestedMemberId: Long, val memberId: Long, val actualMemberId: Long?)
data class KitchenHandoffView(val id: Long, val taskId: Long, val fromMemberId: Long, val toMemberId: Long, val kind: String, val state: String, val version: Long)
data class KitchenEquipmentView(val resource: String, val label: String, val capacity: Int, val inUse: Int, val holders: List<String>, val holderMenuItemIds: List<Long> = emptyList())
data class KitchenProposalInput(val operationKey: String, val expectedStructureRevision: Long, val mode: String = "SPEED", val assignments: Map<Long, Long>? = null)
data class KitchenRevisionInput(val operationKey: String, val expectedStructureRevision: Long)
data class KitchenStartInput(val operationKey: String, val expectedStructureRevision: Long)
data class KitchenTaskInput(val operationKey: String, val expectedStructureRevision: Long, val expectedTaskVersion: Long)
data class KitchenHandoffCreateInput(val operationKey: String, val expectedStructureRevision: Long, val taskId: Long, val toMemberId: Long)
data class KitchenHandoffResolveInput(val operationKey: String, val expectedStructureRevision: Long, val expectedHandoffVersion: Long, val expectedTaskVersion: Long? = null, val startNow: Boolean = false)
data class KitchenTakeoverInput(val operationKey: String, val expectedStructureRevision: Long, val runningDecisions: Map<Long, String>)
data class KitchenSoloInput(val operationKey: String, val expectedStructureRevision: Long, val runningDecisions: Map<Long, String>)
