package com.torve.android.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.torve.android.test.TorveTestHostActivity
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class MobileSeekTapTest {
    // Keep press coroutines queued when down and up are delivered in one dispatch.
    @get:Rule val compose = createAndroidComposeRule<TorveTestHostActivity>(
        effectContext = StandardTestDispatcher(),
    )
    private val seeks = mutableListOf<Float>()
    private var toggles = 0

    private fun show(direction: LayoutDirection = LayoutDirection.Ltr, duration: Long = 180_000L) {
        compose.setContent {
            var value by remember { mutableFloatStateOf(0.12f) }
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Box(Modifier.clickable { toggles++ }) {
                    MobilePlayerControlsOverlay(
                        title = "Clockwork", badgeUrl = null, subtitle = null,
                        isLivePlayback = false, isFavorite = false, pictureFormatLabel = "",
                        showPictureFormatAction = false, showOrientationAction = false,
                        showGuideAction = false, showChannelListAction = false, castAvailable = false,
                        isCasting = false, showSubtitleAction = false, showAudioAction = false,
                        showFavoriteAction = false, showSettingsAction = false,
                        showPlaybackTransport = true, isPlaying = true,
                        currentPosition = 21_600L, duration = duration, sliderPosition = value,
                        isSeeking = false, seekPreviewPositionMs = 0L, skipSegments = emptyList(),
                        voiceOverlayMessage = null, onBack = {}, onOpenPictureFormat = {},
                        onRotateOrientation = {}, onOpenGuide = {}, onOpenChannelList = {},
                        onOpenMenu = {}, onToggleFavorite = {}, onTogglePlayback = {},
                        onSeekBack = {}, onSeekForward = {}, onOpenCast = {},
                        onOpenSubtitlePicker = {}, onOpenAudioPicker = {},
                        onSliderValueChange = { value = it },
                        onSliderValueChangeFinished = { seeks += value },
                    )
                }
            }
        }
    }

    private fun timeline() = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))

    private fun tap(fraction: Float) = timeline().performTouchInput {
        // Material 1.3 extends accessibility bounds by 10 dp on each side.
        // Touch coordinates follow the track between the two thumb centers.
        val inset = 10.dp.roundToPx() + 4.dp.roundToPx() / 2f
        down(Offset(inset + (width - 2 * inset) * fraction, center.y))
        up()
    }

    private fun expect(vararg positions: Float) = compose.runOnIdle {
        assertEquals(0, toggles)
        assertEquals(positions.size, seeks.size)
        positions.forEachIndexed { index, expected -> assertEquals(expected, seeks[index], 0.01f) }
    }

    @Test fun queuedPressNeverCommitsZeroOrPreviousTap() {
        show()
        tap(0.5f)
        tap(0.75f)
        tap(0.25f)
        expect(0.5f, 0.75f, 0.25f)
    }

    @Test fun rtlTapAndDeliberateStart() {
        show(LayoutDirection.Rtl)
        tap(0.25f)
        tap(1f)
        expect(0.75f, 0f)
    }

    @Test fun twoFingerHandoffDoesNotSeekToAnUnrelatedPosition() {
        show()
        timeline().performTouchInput {
            down(0, Offset(width * 0.65f, center.y))
            down(1, Offset(width * 0.80f, center.y))
            up(0)
            up(1)
        }
        expect()
        tap(0.5f)
        expect(0.5f)
    }

    @Test fun unknownDurationDoesNotTurnATapIntoASeekToZero() {
        show(duration = 0L)
        tap(0.5f)
        expect()
    }

    @Test fun cancelDragAndAccessibleSeekStayIndependent() {
        show()
        timeline().performTouchInput { down(center); cancel() }
        expect()
        timeline().performTouchInput {
            swipe(Offset(width * 0.2f, center.y), Offset(width * 0.8f, center.y))
        }
        timeline().performSemanticsAction(SemanticsActions.SetProgress) { it(0.4f) }
        compose.runOnIdle {
            assertEquals(0, toggles)
            assertEquals(2, seeks.size)
            assertEquals(0.8f, seeks[0], 0.08f)
            assertEquals(0.4f, seeks[1], 0.001f)
        }
    }
}
