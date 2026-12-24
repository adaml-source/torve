package com.torve.android.ui.channels

internal fun programmeFragmentWidth(left: Int, width: Int, viewport: Int): Int =
    (minOf(viewport, left + width) - maxOf(0, left)).coerceAtLeast(0)
