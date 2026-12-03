package com.yanxu.android.ui.records

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoAnalysisMessageTest {
    @Test fun upstreamFailuresExplainWhatHappenedAndUnknownCodesStayPrivate() {
        val explanations = mapOf("PROVIDER_TIMEOUT" to "还没收到", "PROVIDER_BUSY" to "正忙",
            "PROVIDER_REJECTED" to "无法受理", "INVALID_OUTPUT" to "完整结果", "INTERRUPTED" to "中断")
        for ((code, reason) in explanations) assertTrue(photoAnalysisFailure(code).contains(reason))
        val unknown = "UNRECOGNIZED_PROVIDER_CODE"
        assertEquals(photoAnalysisFailure(null), photoAnalysisFailure(unknown))
        assertFalse(photoAnalysisFailure(unknown).contains(unknown))
    }
}
