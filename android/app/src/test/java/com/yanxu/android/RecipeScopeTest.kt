package com.yanxu.android

import com.yanxu.android.data.*
import org.junit.Assert.*
import org.junit.Test

class RecipeScopeTest {
    @Test fun legacySessionsRestoreAllWhileNewSessionsExplicitlyRequestFeatured() {
        assertEquals(RecipeScope.ALL, RecipeScope.fromSession(null))
        assertEquals(RecipeScope.ALL, RecipeScope.fromSession(""))
        assertEquals(RecipeScope.ALL, RecipeScope.fromSession("ALL"))
        assertEquals(RecipeScope.FEATURED, RecipeScope.fromSession("FEATURED"))
        val request = newMenuSessionFields("create-once", 17)
        assertEquals("FEATURED", request["recipeScope"])
        assertEquals(17L, request["expectedMealVersion"])
        assertEquals("create-once", request["operationKey"])
    }

    @Test fun directoryScopeIsSentToServerBeforeSearch() {
        assertEquals("/recipes?scope=FEATURED", RecipeScope.FEATURED.catalogPath)
        assertEquals("/recipes?scope=ALL", RecipeScope.ALL.catalogPath)
    }

    @Test(expected = IllegalArgumentException::class)
    fun unknownSessionScopeDoesNotSilentlyExpandCandidates() {
        RecipeScope.fromSession("NEW_UNKNOWN_SCOPE")
    }

    @Test fun scopeTurnPreservesVersionAndOperationKeyWithoutMenuMutationFields() {
        val request = recipeScopeTurnFields("scope-retry", 29, RecipeScope.ALL)
        assertEquals("SET_RECIPE_SCOPE", request["action"])
        assertEquals("ALL", request["recipeScope"])
        assertEquals(29L, request["expectedSessionVersion"])
        assertEquals("scope-retry", request["operationKey"])
        assertFalse(request.containsKey("items"))
        assertFalse(request.containsKey("answer"))
        assertFalse(request.containsKey("servings"))
        assertFalse(request.containsKey("locked"))
    }

    @Test fun onlyCurrentIdleDraftCanAuthorizeCandidateAddition() {
        assertTrue(canUseSessionCandidates("SCENE", "IDLE", 8, 8, 8))
        assertTrue(canUseSessionCandidates("REFINE", "COMPLETED", 8, 8, 8))
        assertFalse(canUseSessionCandidates("APPLIED", "IDLE", 8, 8, 8))
        assertFalse(canUseSessionCandidates("REFINE", "RUNNING", 8, 8, 8))
        assertFalse(canUseSessionCandidates("REFINE", "STALE", 8, 8, 8))
        assertFalse(canUseSessionCandidates("REFINE", "IDLE", 8, 9, 8))
        assertFalse(canUseSessionCandidates("REFINE", "IDLE", 8, 8, 9))
    }
}
