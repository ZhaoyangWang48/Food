package com.yanxu.android.ui.meal

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class MenuRunPollingTest {
    @Test fun oneDisconnectDoesNotStrandAFinishedMenu() = runTest {
        var calls = 0
        assertTrue(pollMenuRun {
            calls++
            if (calls == 2) throw IOException()
            calls < 4
        })
        assertEquals(4, calls)
    }

    @Test fun repeatedDisconnectsAndPermanentlyRunningMenusStopAutomatically() = runTest {
        var calls = 0
        assertFalse(pollMenuRun { calls++; throw IOException() })
        assertEquals(4, calls)
        calls = 0
        assertFalse(pollMenuRun { calls++; true })
        assertTrue(calls in 4..100)
    }
}
