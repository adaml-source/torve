package com.torve.android.tv.components

import androidx.compose.runtime.Composable

/**
 * Keeps part of a large screen in a method of its own. Android never compiles a method above 10,000 instructions and
 * interprets it on every recomposition instead, which makes the remote feel slow. It adds no layout, and the content
 * can use everything declared before it, up to about 240 values: one call cannot carry more than 255, and going over
 * crashes at runtime without a build error.
 */
@Composable
internal fun ScreenPart(content: @Composable () -> Unit) {
    content()
}
