package com.rommmobile.app.feature.search

/** Single-line buffer. A cursor must never bisect a UTF-16 surrogate pair. */
internal class DeckText(
    val text: String,
    val cursor: Int = text.length,
    val all: Boolean = false,
) {
    fun place(index: Int): DeckText {
        val at = index.coerceIn(0, text.length)
        val split = at > 0 && at < text.length && text[at].isLowSurrogate() && text[at - 1].isHighSurrogate()
        return DeckText(text, if (split) at - 1 else at)
    }

    fun move(right: Boolean): DeckText = when {
        all -> place(if (right) text.length else 0)
        right && cursor < text.length -> place(text.offsetByCodePoints(cursor, 1))
        !right && cursor > 0 -> place(text.offsetByCodePoints(cursor, -1))
        else -> this
    }

    fun selectAll() = DeckText(text, text.length, text.isNotEmpty())

    fun replace(value: String, limit: Int): DeckText {
        val input = value.filterNot { it.isISOControl() || it == '\u2028' || it == '\u2029' }
        if (input.isEmpty() || input.length > limit - (if (all) 0 else text.length)) return this
        if (all) return DeckText(input)
        return DeckText(text.substring(0, cursor) + input + text.substring(cursor), cursor + input.length)
    }

    fun erase(forward: Boolean = false): DeckText {
        if (all) return DeckText("")
        val to = move(forward).cursor
        val start = minOf(cursor, to)
        return if (to == cursor) this else DeckText(text.removeRange(start, maxOf(cursor, to)), start)
    }
}
