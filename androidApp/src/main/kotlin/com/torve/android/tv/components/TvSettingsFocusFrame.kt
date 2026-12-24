package com.torve.android.tv.components

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/** Shared by nested editors, buttons, server forms and picker rows. No scaling or
 * shadow, so the focus outline stays inside scroll and dialog bounds. */
internal fun Modifier.fireFormRow(focused: Boolean, selected: Boolean = false): Modifier {
    val shape = RoundedCornerShape(6.dp)
    return when {
        focused -> background(Color(0xFF30291B), shape).border(2.dp, Color(0xFFFFD05C), shape)
        selected -> background(Color(0xFF28241B), shape)
        else -> drawBehind {
            val inset = 12.dp.toPx().coerceAtMost(size.width / 2)
            val y = size.height - .4.dp.toPx()
            drawLine(Color(0xFF282C35), Offset(inset, y), Offset(size.width - inset, y), .8.dp.toPx())
        }
    }
}

/** A roomy, contrasting TV focus frame. Reserved space keeps neighbouring controls still. */
@Composable
fun Modifier.tvSettingsFocusFrame(focused: Boolean): Modifier = if (LocalFireForm.current) fireFormRow(focused)
else if (LocalTvSettingsStyle.current) this
    .padding(4.dp)
    .border(if (focused) 2.dp else 1.dp,
        if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        RoundedCornerShape(20.dp))
else this
    .padding(4.dp)
    .zIndex(if (focused) 1f else 0f)
    .graphicsLayer { scaleX = if (focused) 1.015f else 1f; scaleY = if (focused) 1.035f else 1f }
    .border(if (focused) 3.dp else 1.dp,
        if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        RoundedCornerShape(20.dp))
