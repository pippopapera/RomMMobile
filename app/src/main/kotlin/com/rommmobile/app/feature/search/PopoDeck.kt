package com.rommmobile.app.feature.search

import kotlin.math.abs

/** Units span one twentieth of the deck. Four groups correspond to the four keys on Popo's pad. */
internal data class DeckKey(val command: String, val x: Int, val units: Int) {
    val center get() = x + units / 2f
    val zone get() = (center / 5).toInt().coerceIn(0, 3)
}

internal enum class DeckPage { LETTERS, NUMBERS, SYMBOLS }

/** A prefilled scheme and LAN IPs put digits, dots and the port separator one tap away. */
internal fun addressPage(address: String): DeckPage {
    val host = address.substringAfter("://")
    return if (address == "http://" || host.firstOrNull()?.isDigit() == true) DeckPage.NUMBERS else DeckPage.LETTERS
}

internal fun deckRows(page: DeckPage, address: Boolean = false): List<List<DeckKey>> {
    val rows = when (page) {
        DeckPage.LETTERS -> listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        // Put the most frequent URL separators together, directly below the digits.
        DeckPage.NUMBERS -> if (address) listOf("1234567890", "-@'.:/+?&", "àèéìòù!")
            else listOf("1234567890", "àèéìòù-'.", "&!?:/+@")
        DeckPage.SYMBOLS -> listOf("[](){}<>#%", "=_,;£€$°*", "\\|~^\"`…")
    }
    fun chars(s: String) = s.mapIndexed { i, c -> DeckKey(c.toString(), 10 - s.length + i * 2, 2) }
    return listOf(
        chars(rows[0]), chars(rows[1]),
        listOf(DeckKey(if (page == DeckPage.LETTERS) "shift" else "symbols", 0, 3)) +
            chars(rows[2]) + DeckKey("delete", 17, 3),
        listOf(DeckKey("mode", 0, 3), DeckKey("hide", 3, 3), DeckKey("space", 6, 9), DeckKey("search", 15, 5))
    )
}

internal fun List<DeckKey>.nearest(x: Float): DeckKey = minBy { abs(it.center - x) }
