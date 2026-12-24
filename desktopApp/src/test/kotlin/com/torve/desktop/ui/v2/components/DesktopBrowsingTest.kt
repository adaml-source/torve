package com.torve.desktop.ui.v2.components

import com.torve.domain.model.MediaType
import com.torve.domain.model.WatchProgress
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*

class DesktopBrowsingTest {
    @Test fun customBackgroundIsPrivateAndSurvivesMovingTheOriginal() {
        val root = Files.createTempDirectory("torve-wallpaper").toFile()
        try {
            val files = BackgroundFiles(root, "first")
            val other = BackgroundFiles(root, "second")
            val source = File(root, "test.png")
            ImageIO.write(BufferedImage(2880, 1440, BufferedImage.TYPE_INT_RGB), "png", source)
            val bitmap = files.importImage(source)
            assertTrue(bitmap.width <= 2560)
            files.save(BackgroundChoice(BackgroundMode.PERSONAL, .42f, true, bitmap))
            source.delete()
            val restored = BackgroundFiles(root, "first").read()
            assertEquals(.42f, restored.opacity)
            assertTrue(restored.fit)
            assertNotNull(restored.image)
            assertEquals(BackgroundChoice(), other.read())
            source.writeText("bad")
            assertFails { files.importImage(source) }
            assertNotNull(files.read().image)
            files.remove()
            assertEquals(BackgroundMode.PLAIN, files.read().mode)
            assertTrue(source.isFile)
        } finally { root.deleteRecursively() }
    }

    @Test fun resumeKeepsIdentityAndRoundsOnlyKnownTime() {
        val progress = WatchProgress("42", MediaType.SERIES, "Episode", seasonNumber = 2,
            episodeNumber = 7, showTitle = "Show", durationMs = 121001, positionMs = 61000)
        assertEquals(2L, progress.remainingMinutes())
        assertNull(progress.copy(durationMs = 0).remainingMinutes())
        assertNull(progress.copy(positionMs = 121001).remainingMinutes())
        assertEquals("42", progress.resumeItem().id)
        assertEquals("Show", progress.resumeItem().title)
        assertEquals(MediaType.SERIES, progress.resumeItem().type)
    }
}
