package com.yanxu.api

import com.yanxu.api.market.RefreshAttempt
import com.yanxu.api.market.RefreshDecision
import com.yanxu.api.market.RefreshRecoveryPolicy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDateTime

class MarketRecoveryPolicyTests {
    @Test fun weeklyPeriodChangesAtMondaySixInBeijing() {
        assertEquals(LocalDate.of(2026,9,28),RefreshRecoveryPolicy.scheduledPeriod(LocalDateTime.of(2026,10,5,5,59,59)))
        assertEquals(LocalDate.of(2026,10,5),RefreshRecoveryPolicy.scheduledPeriod(LocalDateTime.of(2026,10,5,6,0)))
        assertEquals(LocalDate.of(2026,10,5),RefreshRecoveryPolicy.scheduledPeriod(LocalDateTime.of(2026,10,11,23,59)))
        assertEquals(LocalDate.of(2026,10,5),RefreshRecoveryPolicy.scheduledPeriod(LocalDateTime.of(2026,10,12,5,0)))
    }
    @Test fun anEmptyNewPeriodCatchesUpOnlyWithoutAnActiveLease() {
        assertEquals(RefreshDecision.CATCH_UP,RefreshRecoveryPolicy.decide(emptyList(),false))
        assertEquals(RefreshDecision.NONE,RefreshRecoveryPolicy.decide(emptyList(),true))
    }
    @Test fun orphanedRunningAttemptCanRecoverOnceAfterLeaseExpiry() {
        val orphan=listOf(RefreshAttempt("RUNNING","CATCH_UP",900))
        assertEquals(RefreshDecision.RECOVERY,RefreshRecoveryPolicy.decide(orphan,false))
        assertEquals(RefreshDecision.NONE,RefreshRecoveryPolicy.decide(orphan,true))
        assertEquals(RefreshDecision.NONE,RefreshRecoveryPolicy.decide(listOf(orphan.first().copy(ageSeconds=899)),false))
    }
    @Test fun failedAndCompletedPeriodsDoNotLoopInBackground() {
        listOf("FAILED","PARTIAL","SUCCEEDED","INTERRUPTED").forEach { status ->
            assertEquals(RefreshDecision.NONE,RefreshRecoveryPolicy.decide(listOf(RefreshAttempt(status,"CATCH_UP",3600)),false))
        }
    }
    @Test fun aSecondInterruptedRecoveryIsOnlyMarkedAndNeverFetchedAgain() {
        val attempts=listOf(RefreshAttempt("RUNNING","RECOVERY",901),RefreshAttempt("INTERRUPTED","CATCH_UP",1801))
        assertEquals(RefreshDecision.MARK_INTERRUPTED,RefreshRecoveryPolicy.decide(attempts,false))
        val marked=attempts.map { if(it.status=="RUNNING") it.copy(status="INTERRUPTED") else it }
        assertEquals(RefreshDecision.NONE,RefreshRecoveryPolicy.decide(marked,false))
    }
    @Test fun staleQueuedRecoveryCannotRunAfterAnotherInstanceFinishes() {
        val attempts=listOf(RefreshAttempt("SUCCEEDED","RECOVERY",5),RefreshAttempt("INTERRUPTED","CATCH_UP",1800))
        assertEquals(RefreshDecision.NONE,RefreshRecoveryPolicy.decide(attempts,false))
        val failedWithOldOrphan=listOf(RefreshAttempt("FAILED","MANUAL",5),RefreshAttempt("RUNNING","CATCH_UP",1800))
        assertEquals(RefreshDecision.MARK_INTERRUPTED,RefreshRecoveryPolicy.decide(failedWithOldOrphan,false))
    }
}
