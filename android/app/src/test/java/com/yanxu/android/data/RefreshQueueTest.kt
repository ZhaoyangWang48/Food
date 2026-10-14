package com.yanxu.android.data

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RefreshQueueTest {
    @Test fun slowReadsCoalesceBurstsIntoOneFollowUp()=runTest {
        val release=Channel<Unit>(Channel.UNLIMITED)
        var calls=0
        val queue=RefreshQueue(backgroundScope){calls++;release.receive()}
        val first=queue.request()
        runCurrent()
        val followUp=queue.request()
        repeat(1000){assertSame(followUp,queue.request())}
        assertEquals(1,calls)
        release.send(Unit);runCurrent()
        assertTrue(first.isCompleted)
        assertEquals(2,calls)
        assertFalse(followUp.isCompleted)
        release.send(Unit);runCurrent()
        followUp.await()
        assertEquals(2,calls)
    }

    @Test fun mutationWaitsForAReadThatStartedAfterTheWrite()=runTest {
        val release=Channel<Unit>(Channel.UNLIMITED)
        var serverVersion=1
        var shownVersion=0
        val queue=RefreshQueue(backgroundScope){val captured=serverVersion;release.receive();shownVersion=captured}
        queue.request();runCurrent()
        serverVersion=2
        val afterWrite=queue.request()
        release.send(Unit);runCurrent()
        assertEquals(1,shownVersion)
        assertFalse(afterWrite.isCompleted)
        release.send(Unit);runCurrent()
        afterWrite.await()
        assertEquals(2,shownVersion)
    }

    @Test fun failureDoesNotPreventLaterRefresh()=runTest {
        var attempts=0
        val queue=RefreshQueue(backgroundScope){if(++attempts==1)error("offline")}
        val first=queue.request();runCurrent()
        assertEquals("offline",runCatching{first.await()}.exceptionOrNull()?.message)
        val retry=queue.request();runCurrent();retry.await()
        assertEquals(2,attempts)
    }

    @Test fun clearingOwnerCancelsBothCurrentAndQueuedWaiters()=runTest {
        val owner=CoroutineScope(SupervisorJob()+StandardTestDispatcher(testScheduler))
        var attempts=0
        val queue=RefreshQueue(owner){attempts++;awaitCancellation()}
        val current=queue.request();runCurrent()
        val pending=queue.request()
        owner.cancel();runCurrent()
        assertTrue(current.isCancelled)
        assertTrue(pending.isCancelled)
        assertEquals(1,attempts)
    }
}
