package com.torve.android.ui.community

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/** Resolve UI copy before entering the non-composable semantics callback. */
@Composable
fun Modifier.localizedUiDescription(value: String): Modifier {
    val description = parityLabel(value)
    return semantics { contentDescription = description }
}
