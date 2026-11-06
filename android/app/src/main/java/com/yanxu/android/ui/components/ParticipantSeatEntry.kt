package com.yanxu.android.ui.components

import kotlin.math.hypot

internal const val ParticipantSeatEntryDurationMillis = 480

/** One gentle settling motion: new guests only; existing seats never restart this progress. */
internal fun participantSeatEntryScale(progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    if (p == 0f) return .82f
    if (p == 1f) return 1f
    fun smooth(t: Float) = t * t * (3f - 2f * t)
    return if (p <= .72f) .82f + .22f * smooth(p / .72f)
    else 1.04f - .04f * smooth((p - .72f) / .28f)
}

internal data class ParticipantSeatEntryOffset(val x: Float, val y: Float)

/** Begin a short distance outside the final seat, bounded by the actual scene rectangle. */
internal fun participantSeatEntryOffset(
    pose: ParticipantSeatPose, table: ParticipantTablePose, sceneWidth: Float, sceneHeight: Float
): ParticipantSeatEntryOffset {
    val dx = pose.x - table.x
    val dy = pose.y - table.y
    val length = hypot(dx, dy).coerceAtLeast(1f)
    val startX = (pose.x + dx / length * 14f).coerceIn(pose.width / 2f, sceneWidth - pose.width / 2f)
    val startY = (pose.y + dy / length * 14f).coerceIn(pose.height / 2f, sceneHeight - pose.height / 2f)
    return ParticipantSeatEntryOffset(startX - pose.x, startY - pose.y)
}

internal fun participantSeatEntryRemainingMillis(progress: Float): Int =
    ((1f - progress.coerceIn(0f, 1f)) * ParticipantSeatEntryDurationMillis).toInt().coerceAtLeast(1)
