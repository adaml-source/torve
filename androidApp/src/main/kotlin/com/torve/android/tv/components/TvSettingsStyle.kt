package com.torve.android.tv.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import com.torve.android.BuildConfig
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** Only provided by the Fire TV settings shell; phone styling is unaffected. */
val LocalTvSettingsStyle = staticCompositionLocalOf { false }
internal val LocalFireForm = staticCompositionLocalOf { false }
val TvSettingsDialogSurface = Color(0xFF171A22)

@Composable
fun TvSettingsStyle(enabled: Boolean = true, content: @Composable () -> Unit) {
    if (!enabled) { content(); return }
    val colors = MaterialTheme.colorScheme.copy(
        surface = Color(0xFF181B24), surfaceVariant = Color(0xFF252934),
        surfaceContainer = Color(0xFF1D2029), surfaceContainerLow = Color(0xFF181B24),
        surfaceContainerHigh = TvSettingsDialogSurface,
        onSurface = Color(0xFFF4F4F7), onSurfaceVariant = Color(0xFFBEC1CD),
        outline = Color(0xFF626776), outlineVariant = Color(0xFF373C49),
    )
    val fire = BuildConfig.FLAVOR.startsWith("amazon", ignoreCase = true)
    CompositionLocalProvider(LocalTvSettingsStyle provides true, LocalFireForm provides fire) {
        if (!fire) {
            MaterialTheme(colorScheme = colors, content = content)
            return@CompositionLocalProvider
        }
        val type = MaterialTheme.typography
        val title = type.titleMedium.copy(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
        val body = type.bodyMedium.copy(fontSize = 13.sp, lineHeight = 17.sp)
        val shape = RoundedCornerShape(6.dp)
        MaterialTheme(
            colorScheme = colors.copy(
                primary = Color(0xFFFFD05C), onPrimary = Color(0xFF211B11),
                primaryContainer = Color(0xFF30291B), onPrimaryContainer = Color(0xFFFFD05C),
                background = Color(0xFF0B0D12), surface = Color(0xFF151820),
                surfaceVariant = Color(0xFF1E222B), onSurfaceVariant = Color(0xFFACB2BE),
                outlineVariant = Color(0xFF282C35), error = Color(0xFFFF8887),
            ),
            shapes = MaterialTheme.shapes.copy(small = shape, medium = shape, large = shape, extraLarge = shape),
            typography = type.copy(
                headlineSmall = title.copy(fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
                titleLarge = title.copy(fontSize = 16.sp, lineHeight = 20.sp), titleMedium = title,
                titleSmall = title, bodyLarge = body.copy(fontSize = 14.sp, lineHeight = 18.sp),
                bodyMedium = body, bodySmall = body.copy(fontSize = 12.sp, lineHeight = 16.sp),
                labelLarge = title, labelMedium = body,
            ), content = content,
        )
    }
}
