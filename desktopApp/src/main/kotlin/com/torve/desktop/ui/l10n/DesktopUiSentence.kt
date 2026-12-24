package com.torve.desktop.ui.l10n

import java.util.Locale

/** Complete app-owned sentence templates. Captured names are never translated. */
internal class DesktopUiSentence private constructor(
    private val english: String,
    private val translated: String,
    private val locale: Locale,
    val anchor: String,
) {
    private val slots = placeholder.findAll(english).toList()
    private val expression by lazy {
        Regex(buildString {
            var end = 0
            slots.forEach {
                append(Regex.escape(english.substring(end, it.range.first)))
                append("(.*?)")
                end = it.range.last + 1
            }
            append(Regex.escape(english.substring(end)))
        }, RegexOption.DOT_MATCHES_ALL)
    }

    fun translate(value: String): String? {
        if (!value.contains(anchor)) return null
        val match = expression.matchEntire(value) ?: return null
        val arguments = arrayOfNulls<Any>(slots.size)
        slots.forEachIndexed { index, slot ->
            val position = slot.groupValues[1].toIntOrNull()?.minus(1) ?: index
            if (position !in arguments.indices) return null
            val captured = match.groupValues[index + 1]
            arguments[position] = when (slot.groupValues[2]) {
                "d" -> captured.toLongOrNull() ?: return null
                "f" -> captured.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
                else -> captured
            }
        }
        if (arguments.any { it == null }) return null
        return runCatching { String.format(locale, translated, *arguments) }.getOrNull()
    }

    companion object {
        private val placeholder = Regex("%(?:(\\d+)\\$)?(?:0?\\d+)?(?:\\.\\d+)?([sdf])")
        fun create(key: String, value: String, locale: Locale): DesktopUiSentence? {
            val english = key.replace("%%", "%")
            val slots = placeholder.findAll(english).toList()
            if (slots.isEmpty()) return null
            var end = 0
            val literals = slots.map { slot ->
                english.substring(end, slot.range.first).also { end = slot.range.last + 1 }
            } + english.substring(end)
            val anchor = literals.maxBy { it.length }
            if (!anchor.any { it.isLetter() }) return null
            return DesktopUiSentence(english, value, locale, anchor)
        }
    }
}
