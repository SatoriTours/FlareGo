package com.flarego

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

/** Opt-in isolated demo captures; never mix runs with pre-existing evidence. */
internal fun domainEvidenceDir(): File? {
    val run = InstrumentationRegistry.getArguments().getString("domainEvidence") ?: return null
    require(run.matches(Regex("[a-zA-Z0-9_-]+")))
    return File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null),
        "domain-evidence-$run").apply { mkdirs() }
}

internal fun ComposeTestRule.captureDomainEvidence(name: String, includeIme: Boolean = false) {
    val folder = domainEvidenceDir() ?: return
    waitForIdle()
    val bitmap = if (includeIme) checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        else onRoot().captureToImage().asAndroidBitmap()
    try {
        File(folder, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    } finally {
        bitmap.recycle()
    }
}
