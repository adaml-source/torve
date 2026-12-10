package com.torve.android.player

import android.text.SpannableStringBuilder
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.ui.SubtitleView
import com.torve.android.tv.settings.TvSubtitlePosition

@UnstableApi
internal class PositionedSubtitleOutput(
    private val output: TextOutput,
    private val preferredPosition: () -> TvSubtitlePosition,
) : TextOutput {
    @Suppress("DEPRECATION") // Media3 still dispatches both cue callbacks to listeners.
    override fun onCues(cueGroup: CueGroup) {
        val positionedGroup = if (cueGroup.cues.isEmpty()) cueGroup else {
            val position = preferredPosition()
            val (text, images) = cueGroup.cues.partition { it.bitmap == null }
            CueGroup(positionImages(images, position) + positionText(text, position), cueGroup.presentationTimeUs)
        }
        output.onCues(positionedGroup.cues)
        output.onCues(positionedGroup)
    }

    private fun positionText(cues: List<Cue>, position: TvSubtitlePosition): List<Cue> {
        val firstCue = cues.firstOrNull() ?: return emptyList()
        val builder = firstCue.buildUpon().setVerticalType(Cue.TYPE_UNSET)
        if (position == TvSubtitlePosition.TOP) {
            builder.setLine(SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION, Cue.LINE_TYPE_FRACTION)
                .setLineAnchor(Cue.ANCHOR_TYPE_START)
        } else {
            // An unset line lets SubtitleView apply its bottom padding and control clearance.
            builder.setLine(Cue.DIMEN_UNSET, Cue.TYPE_UNSET).setLineAnchor(Cue.TYPE_UNSET)
        }
        if (cues.size > 1 || firstCue.verticalType != Cue.TYPE_UNSET) {
            builder.setPosition(Cue.DIMEN_UNSET)
                .setPositionAnchor(Cue.TYPE_UNSET)
                .setTextAlignment(null)
                .setSize(Cue.DIMEN_UNSET)
        }
        if (cues.size > 1) {
            // Stack simultaneous text cues before drawing so they cannot overlap.
            val text = SpannableStringBuilder()
            cues.forEach { cue ->
                if (text.isNotEmpty()) text.append('\n')
                text.append(cue.text)
            }
            builder.setText(text)
        }
        return listOf(builder.build())
    }

    private fun positionImages(cues: List<Cue>, position: TvSubtitlePosition): List<Cue> {
        if (cues.isEmpty()) return cues
        val inset = SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION
        val pinToTop = position == TvSubtitlePosition.TOP
        val targetLine = if (pinToTop) inset else 1f - inset
        // Bitmap formats can put several regions on screen together. Move them as a group.
        val (positioned, unmeasured) = cues.partition {
            it.lineType == Cue.LINE_TYPE_FRACTION && it.line in 0f..1f && it.bitmapHeight in 0f..1f
        }
        val shift = if (pinToTop) {
            val top = positioned.minOfOrNull { it.line - it.heightAboveAnchor() } ?: targetLine
            (targetLine - top).coerceAtMost(0f)
        } else {
            val bottom = positioned.maxOfOrNull { it.line + it.bitmapHeight - it.heightAboveAnchor() } ?: targetLine
            (targetLine - bottom).coerceAtLeast(0f)
        }
        return positioned.map { cue ->
            if (shift == 0f) cue else cue.buildUpon().setLine(cue.line + shift, Cue.LINE_TYPE_FRACTION).build()
        } + unmeasured.map { cue ->
            cue.buildUpon()
                .setLine(targetLine, Cue.LINE_TYPE_FRACTION)
                .setLineAnchor(if (pinToTop) Cue.ANCHOR_TYPE_START else Cue.ANCHOR_TYPE_END)
                .build()
        }
    }

    private fun Cue.heightAboveAnchor() = when (lineAnchor) {
        Cue.ANCHOR_TYPE_END -> bitmapHeight
        Cue.ANCHOR_TYPE_MIDDLE -> bitmapHeight / 2f
        else -> 0f
    }
}
