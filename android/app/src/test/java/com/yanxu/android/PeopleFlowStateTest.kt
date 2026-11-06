package com.yanxu.android

import com.yanxu.android.data.*
import org.junit.Assert.*
import org.junit.Test

class PeopleFlowStateTest {
    private val guestA = PeopleDraftPerson("00000000-0000-4000-8000-000000000001", null, "sameName=来宾;age=自由文本;gender=OTHER;avatar=MANUAL;allergy=花生;dislike=31;notes=旧备注;future=value-A")
    private val profile = PeopleDraftPerson("00000000-0000-4000-8000-000000000002", 7L, "profile=7;gender=FEMALE;avatar=elder.feminine;diet=素食;hometown=原籍;future=value-P")
    private val guestB = PeopleDraftPerson("00000000-0000-4000-8000-000000000003", null, "sameName=来宾;age=自由文本;gender=UNSPECIFIED;allergy=;dislike=;future=value-B")
    private val mixed = OrderedPeopleDraft(listOf(guestA, profile, guestB))

    @Test fun mixedProfileAndTemporaryOrderMovesByStableIdentityWithoutRegrouping() {
        val moved = mixed.move(guestB.key, -1)
        assertEquals(listOf(guestA.key, guestB.key, profile.key), moved.people.map { it.key })
        assertEquals(listOf(guestA.snapshot, guestB.snapshot, profile.snapshot), moved.people.map { it.snapshot })
        assertEquals(listOf(guestA, profile, guestB), mixed.people)
        assertEquals(profile.key, moved.move(profile.key, -20).people.first().key)
    }

    @Test fun onlyExplicitTwinOccasionSuggestsTwoAndNeverChangesTheRoster() {
        assertEquals(2, occasionPeopleSuggestion("双人晚餐"))
        listOf("家庭聚餐", "周末家宴", "朋友聚餐", "商务宴请", "生日", "春节团圆", "", "自定义").forEach { assertNull(occasionPeopleSuggestion(it)) }
        assertEquals(3, mixed.people.size)
        assertEquals(listOf(guestA.key, profile.key, guestB.key), mixed.people.map { it.key })
    }

    @Test fun largerTargetIsOnlyAPlanUntilSpecificPeopleAreChosen() {
        val plan = PeopleCountPlan(mixed.people.size, 5)
        assertEquals(2, plan.addCount); assertEquals(0, plan.removeCount)
        assertEquals(mixed, mixed.copy())
        assertEquals(3, mixed.people.size)
        val added = mixed.add(PeopleDraftPerson("00000000-0000-4000-8000-000000000004", null, "explicit new guest;allergy=;diet=;dislike="))
        assertEquals(4, added.people.size)
        assertEquals("explicit new guest;allergy=;diet=;dislike=", added.people.last().snapshot)
    }

    @Test fun aReductionRequiresExactlyTheNamedPeopleAndNeverDefaultsToTheLast() {
        assertThrows(IllegalArgumentException::class.java) { mixed.applyReduction(2, emptySet()) }
        assertThrows(IllegalArgumentException::class.java) { mixed.applyReduction(1, setOf(guestA.key)) }
        assertThrows(IllegalArgumentException::class.java) { mixed.applyReduction(2, setOf("unknown")) }
        val reduced = mixed.applyReduction(2, setOf(profile.key))
        assertEquals(listOf(guestA, guestB), reduced.people)
        assertEquals(listOf(profile), reduced.removed)
        assertEquals(3, mixed.people.size)
    }

    @Test fun removingAndReaddingAProfileRestoresItsOriginalKeyAndEverySnapshotField() {
        val removed = mixed.remove(setOf(profile.key))
        val newerLibraryValue = PeopleDraftPerson("00000000-0000-4000-8000-000000000099", profile.profileId, "new long-term fields must not replace this meal snapshot")
        val restored = removed.add(newerLibraryValue)
        assertEquals(profile, restored.people.last())
        assertTrue(restored.removed.isEmpty())
        assertEquals(listOf(guestA, guestB, profile), restored.people)
    }

    @Test fun sameNamePeopleEditByKeyAndPreserveAllOtherOpaqueFields() {
        val edited = mixed.update(guestB.key, guestB.snapshot + ";new-note=changed")
        assertEquals(guestA, edited.people.first())
        assertEquals(profile, edited.people[1])
        assertEquals(guestB.key, edited.people.last().key)
        assertEquals(guestB.snapshot + ";new-note=changed", edited.people.last().snapshot)
        assertEquals(guestB.snapshot, mixed.people.last().snapshot)
        assertThrows(IllegalArgumentException::class.java) { mixed.update("unknown", "") }
    }

    @Test fun identityDuplicatesAndInvalidTargetsRejectInsteadOfSilentlyLosingPeople() {
        assertThrows(IllegalArgumentException::class.java) { OrderedPeopleDraft(listOf(guestA, guestA)) }
        assertThrows(IllegalArgumentException::class.java) { mixed.add(profile.copy(key = "another")) }
        assertThrows(IllegalArgumentException::class.java) { PeopleCountPlan(3, 0) }
        assertThrows(IllegalArgumentException::class.java) { PeopleCountPlan(3, -1) }
    }

    @Test fun restoringSavedOrderedStateAndTemporaryRemovalRetainsDraftKeysAndUnknownInformation() {
        val removed = mixed.remove(setOf(guestA.key))
        val restoredState = OrderedPeopleDraft(removed.people.toList(), removed.removed.toList())
        val readded = restoredState.add(guestA.copy(snapshot = "replacement must not overwrite retained snapshot"))
        assertEquals(guestA, readded.people.last())
        assertEquals(listOf(profile.key, guestB.key, guestA.key), readded.people.map { it.key })
        assertTrue(readded.people.last().snapshot.contains("future=value-A"))
    }

    @Test fun editingPeoplePreservesAnUnsetDishCountUntilTheUserExplicitlyChangesIt() {
        assertNull(resolvePeopleDishCount(edit = true, edited = false, text = ""))
        assertEquals(5, resolvePeopleDishCount(edit = true, edited = false, text = "5"))
        assertEquals(2, resolvePeopleDishCount(edit = true, edited = true, text = "2"))
        assertThrows(IllegalArgumentException::class.java) { resolvePeopleDishCount(edit = true, edited = true, text = "") }
        assertThrows(IllegalArgumentException::class.java) { resolvePeopleDishCount(edit = false, edited = false, text = "") }
    }
}
