package com.yanxu.android

import com.yanxu.android.ui.components.*
import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class ParticipantSeatEntryTest {
    private fun keys(count: Int) = List(count) { UUID(0, it.toLong() + 1).toString() }

    @Test fun entryScaleSettlesOnceAndNeverShrinksExistingPeople() {
        assertEquals(.82f, participantSeatEntryScale(0f), .0001f)
        assertEquals(1.04f, participantSeatEntryScale(.72f), .0001f)
        assertEquals(1f, participantSeatEntryScale(1f), .0001f)
        assertEquals(1f, participantSeatEntryScale(2f), .0001f)
        (0..100).map { participantSeatEntryScale(it / 100f) }.forEach { assertTrue(it in .8199f..1.0401f) }
    }

    @Test fun entranceStartsOutsideTableButAlwaysInsideScene() {
        for (width in listOf(240f, 320f, 400f)) for (font in listOf(1f, 1.6f)) for (count in listOf(1, 2, 8, 9, 16)) {
            val layout = participantDiningLayout(keys(count), width, font)
            layout.seats.forEach { seat ->
                val table = layout.tables.first { it.index == seat.tableIndex }
                val offset = participantSeatEntryOffset(seat, table, width, layout.height)
                assertTrue(seat.x + offset.x - seat.width / 2f >= -.001f)
                assertTrue(seat.x + offset.x + seat.width / 2f <= width + .001f)
                assertTrue(seat.y + offset.y - seat.height / 2f >= -.001f)
                assertTrue(seat.y + offset.y + seat.height / 2f <= layout.height + .001f)
                assertTrue(offset.x * (seat.x - table.x) + offset.y * (seat.y - table.y) >= -.001f)
            }
        }
    }

    @Test fun interruptedEntryKeepsRemainingDurationInsteadOfReplaying() {
        assertEquals(480, participantSeatEntryRemainingMillis(0f))
        assertEquals(240, participantSeatEntryRemainingMillis(.5f))
        assertEquals(1, participantSeatEntryRemainingMillis(1f))
    }

    @Test fun initialLoadStaticAndReducedMotionFinishesInterruptedEntryWithoutFrames() = runTest {
        val first = participantDiningLayout(keys(8), 320f)
        val payloads = keys(8).map { DiningPersonPayload(it, "{}") }
        val motion = ParticipantDiningMotion(first, payloads)
        assertTrue(motion.nodes.all { !it.awaitingSeat && it.entryProgress.value == 1f && it.entryScale == 1f })
        val interrupted = motion.nodes[3]
        interrupted.entryProgress.snapTo(.4f)
        interrupted.presence.snapTo(.3f)
        interrupted.active = false
        interrupted.awaitingSeat = true
        val after = participantDiningLayout(keys(9), 320f)
        val noFrame = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = error("Reduced motion requested an animation frame")
        }
        withContext(noFrame) { motion.moveTo(after, keys(9).map { DiningPersonPayload(it, "{}") }, true) }
        assertSame(interrupted, motion.nodes.first { it.key == interrupted.key })
        assertTrue(motion.nodes.all { it.active && !it.awaitingSeat && it.entryProgress.value == 1f && it.presence.value == 1f && it.entryScale == 1f })
    }
}
