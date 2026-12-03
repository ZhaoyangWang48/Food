package com.yanxu.android.ui.records

import kotlin.math.abs

/** Camera1 reports sizes in sensor coordinates, independent of the display rotation. */
internal fun selectCameraSizes(
    previews: List<Pair<Int, Int>>, pictures: List<Pair<Int, Int>>,
    viewWidth: Int, viewHeight: Int,
): Pair<Pair<Int, Int>, Pair<Int, Int>>? {
    fun Pair<Int, Int>.edge() = maxOf(first, second)
    fun Pair<Int, Int>.ratio() = edge().toDouble() / minOf(first, second)
    fun candidates(sizes: List<Pair<Int, Int>>, target: Int): List<Pair<Int, Int>> {
        val valid = sizes.filter { it.first > 0 && it.second > 0 }
        val preferred = valid.filter { it.edge() in 1280..1920 }
        if (preferred.isNotEmpty()) return preferred
        val distance = valid.minOfOrNull { abs(it.edge() - target) }
        return valid.filter { abs(it.edge() - target) == distance }
    }
    val viewRatio = if (viewWidth > 0 && viewHeight > 0) (viewWidth to viewHeight).ratio() else 4.0 / 3.0
    val stills = candidates(pictures, 1920)
    return candidates(previews, 1280).flatMap { preview -> stills.map { preview to it } }
        .minWithOrNull(compareBy(
            { abs(it.first.ratio() - it.second.ratio()) },
            { abs(it.first.ratio() - viewRatio) },
            { abs(it.first.edge() - 1280) },
            { abs(it.second.edge() - 1920) },
        ))
}
