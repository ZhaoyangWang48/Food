package com.yanxu.android

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

internal fun acceptanceEvidence(name: String) {
    if (InstrumentationRegistry.getArguments().getString("acceptanceEvidence") != "true") return
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val directory = File(instrumentation.targetContext.getExternalFilesDir(null), "acceptance-records").apply { mkdirs() }
    instrumentation.waitForIdleSync()
    SystemClock.sleep(300) // Wait for the emulator to display the final dialog frame.
    val image = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
    try {
        File(directory, "$name.png").outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    } finally {
        image.recycle()
    }
}
