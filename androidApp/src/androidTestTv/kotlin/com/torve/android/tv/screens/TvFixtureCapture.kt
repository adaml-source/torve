package com.torve.android.tv.screens

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry

/** Opt-in, single Compose root only. Never capture the keyboard or another app's window. */
internal fun ComposeContentTestRule.recordTvFixture(name: String) {
    if (InstrumentationRegistry.getArguments().getString("screenshots") != "yes") return
    val bitmap = onRoot().captureToImage().asAndroidBitmap()
    val target = InstrumentationRegistry.getInstrumentation().targetContext
    target.openFileOutput("check-$name.png", Context.MODE_PRIVATE).use {
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
    }
}
