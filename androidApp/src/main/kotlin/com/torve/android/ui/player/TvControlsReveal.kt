package com.torve.android.ui.player

/**
 * Keep the whole OK gesture at the player root, even after focus moves to
 * a newly mounted control. A fresh press always starts a new gesture.
 */
internal class TvControlsReveal {
    private var openingKey: Int? = null

    fun consume(keyCode: Int, down: Boolean, repeated: Boolean, canReveal: Boolean, reveal: () -> Unit): Boolean {
        if (!down) {
            if (openingKey != keyCode) return false
            openingKey = null
            return true
        }
        if (repeated) return openingKey == keyCode || canReveal
        openingKey = if (canReveal) keyCode else null
        if (!canReveal) return false
        reveal()
        return true
    }
}
