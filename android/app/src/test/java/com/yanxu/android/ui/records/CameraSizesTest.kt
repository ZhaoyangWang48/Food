package com.yanxu.android.ui.records

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraSizesTest {
    @Test fun portraitViewUsesMatchingSensorRatiosAndBoundedResolutions() {
        val preview = listOf(320 to 240, 1280 to 720, 1920 to 1080, 1280 to 960)
        val picture = listOf(4000 to 3000, 640 to 480, 1600 to 1200, 1920 to 1080)
        val sizes = selectCameraSizes(preview, picture, 1000, 1750)
        assertEquals((1280 to 720) to (1920 to 1080), sizes)
        assertEquals(sizes, selectCameraSizes(preview.reversed(), picture.reversed(), 1750, 1000))
    }

    @Test fun fourByThreeStillKeepsItsMatchingPreviewEvenOnATallScreen() {
        assertEquals((1280 to 960) to (1600 to 1200), selectCameraSizes(
            listOf(1280 to 720, 1280 to 960), listOf(1600 to 1200), 900, 1800,
        ))
    }

    @Test fun devicesWithOnlySmallOrOversizedStreamsUseTheNearestPracticalPair() {
        assertEquals((640 to 480) to (2560 to 1920), selectCameraSizes(
            listOf(320 to 240, 640 to 480), listOf(640 to 480, 2560 to 1920, 4032 to 3024), 0, 0,
        ))
        assertEquals(null, selectCameraSizes(emptyList(), listOf(640 to 480), 800, 600))
    }
}
