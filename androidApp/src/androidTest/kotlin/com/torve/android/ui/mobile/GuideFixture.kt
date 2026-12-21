package com.torve.android.ui.mobile

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import com.torve.domain.model.*
import com.torve.presentation.channels.*

class GuideFixture(start: Long) {
    private val stations = listOf("ZDF", "ZDF Info", "ZDF Neo", "Zee One", "3sat", "Allgäu.TV", "Amasia", "ARD Plus Krimi")
    private val shows = listOf("Bares für Rares", "Die Zeitreise", "Das tapfere Schneiderlein", "Kinozeit", "Kulturzeit", "Regionalnachrichten", "Reisejournal", "Tatort")
    private val next = listOf("Heute", "Chronik", "Der Salzprinz", "Filmmagazin", "nano", "Das Magazin", "Kultur heute", "Polizeiruf 110")
    val rows = stations.mapIndexed { i, name ->
        EnrichedChannel(Channel(name = name, playlistId = "p1", tvgId = "s$i", groupTitle = "Joyn",
            url = "https://example.test/tv/$i"))
    }
    val schedule = stations.indices.associate { i ->
        val key = "p1::s$i"
        key to (0..47).map { h ->
            EpgProgramme(key, start + h * 3_600_000L, start + (h + 1) * 3_600_000L, if (h % 2 == 0) shows[i] else next[i])
        }
    }
}

fun ComposeContentTestRule.captureGuide(name: String) {
    if (InstrumentationRegistry.getArguments().getString("guideScreenshots") != "true") return
    val image = onRoot().captureToImage().asAndroidBitmap()
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    context.openFileOutput("$name.png", 0).use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
