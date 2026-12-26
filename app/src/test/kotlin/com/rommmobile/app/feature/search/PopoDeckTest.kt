package com.rommmobile.app.feature.search

import org.junit.Assert.*
import org.junit.Test

class PopoDeckTest {
    @Test fun deckFitsAndEveryControlIsReachable() {
        for (page in DeckPage.entries) {
            val rows = deckRows(page)
            assertEquals(4, rows.size)
            for ((y, row) in rows.withIndex()) {
                val gutter = if (y == 1) 1 else 0
                assertEquals(gutter, row.first().x)
                assertEquals(20 - gutter, row.last().x + row.last().units)
                row.zipWithNext().forEach { (a,b) -> assertEquals(a.x + a.units, b.x) }
                for (key in row) assertEquals(key, row.nearest(key.center))
            }
            assertEquals(listOf("mode", "hide", "space", "search"), rows.last().map { it.command })
            assertEquals("delete", rows[2].last().command)
            assertEquals(listOf(0, 1, 2, 3), rows.first().map { it.zone }.distinct())
        }
    }

    @Test fun fourPadZonesMatchKeysAndThumbNavigation() {
        val letters = deckRows(DeckPage.LETTERS)
        assertEquals(('a'..'z').toList(), letters.flatten().map { it.command }.filter { it.length == 1 }.map { it.single() }.sorted())
        for ((key, zone) in listOf("a" to 0, "f" to 1, "h" to 2, "p" to 3)) {
            assertEquals(zone, letters.flatten().single { it.command == key }.zone)
        }
        val accents = deckRows(DeckPage.NUMBERS).flatten().map { it.command }
        for (key in "1234567890àèéìòù") assertTrue(key.toString() in accents)
    }

    @Test fun printableAsciiIsCompleteForPathsUrlsAndPasswords() {
        val chars = DeckPage.entries.flatMap { deckRows(it).flatten() }
            .map { it.command }.filter { it.length == 1 }.map { it.single() }.toSet()
        assertTrue(('!'..'~').all { it in chars || it.lowercaseChar() in chars })
    }

    @Test fun cursorInTheMiddlePreservesBothSides() {
        val host = DeckText("https://host:8123").place(12)
        val edited = host.replace(".lan", 64)
        assertEquals("https://host.lan:8123", edited.text)
        assertEquals(16, edited.cursor)
        assertEquals("https://host.la:8123", edited.erase().text)
        assertEquals("https://host.lan8123", edited.erase(forward = true).text)
        assertEquals(0, host.place(-9).cursor)
        assertEquals(host.text.length, host.place(9999).cursor)
    }

    @Test fun pasteRemovesLineBreaksAndLeavesPunctuation() {
        val text = DeckText("http://").selectAll()
        val pasted = text.replace("https://host:81/\r\napi?x=1&y=2\u2028", 80)
        assertEquals("https://host:81/api?x=1&y=2", pasted.text)
        assertFalse(pasted.all)
        assertSame(text, text.replace("\n\r", 80))
        assertEquals("", text.erase().text)
        assertEquals(0, text.move(false).cursor)
        assertEquals(7, text.move(true).cursor)
    }

    @Test fun unicodeNavigationNeverSplitsAPair() {
        val b = DeckText("a🐾z").place(3)
        assertEquals("az", b.erase().text)
        assertEquals("az", b.place(1).erase(true).text)
        assertEquals(1, b.place(2).cursor)
        assertEquals(1, b.move(false).cursor)
        assertEquals(3, b.move(false).move(true).cursor)
        assertEquals("🐾z", b.place(0).erase(true).text)
    }

    @Test fun searchLimitDoesNotTruncateTokensOrPaths() {
        val longValue = "abc".repeat(300)
        val form = Keyboard("", form = true, startOpen = true)
        val query = Keyboard("", form = false, startOpen = true)
        for (k in listOf(form, query)) {
            k.paste = { longValue }
            k.toolAction(3)
        }
        assertEquals(longValue, form.buffer.text)
        assertEquals("", query.buffer.text)
        repeat(121) { query.activate(query.selected) }
        assertEquals("q".repeat(120), query.buffer.text)
        query.activate(DeckKey("delete", 17, 3))
        assertEquals(119, query.buffer.text.length)
    }

    @Test fun cursorBarAndPasteAreExplicitAndReachableByPad() {
        val k = Keyboard("abc", form = true, startOpen = true)
        var reads = 0
        k.paste = { reads++; "game" }
        k.move(0, -1)
        assertEquals(0, k.tool)
        k.move(-1, 0)
        assertEquals(4, k.tool)
        repeat(2) { k.move(-1, 0) }
        k.toolAction(k.tool)
        assertTrue(k.buffer.all)
        assertEquals(0, reads)
        k.move(1, 0)
        k.toolAction(k.tool)
        assertEquals("game", k.buffer.text)
        assertEquals(1, reads)
        k.move(0, 1)
        assertEquals(-1, k.tool)
        assertEquals("q", k.selected.command)
    }

    private fun Keyboard.tap(vararg commands: String) {
        for (command in commands) activate(rows.flatten().single { it.command == command })
    }

    @Test fun capsLockStaysOnUntilExplicitlyToggledOff() {
        for (form in listOf(false, true)) {
            val k = Keyboard("", form = form, startOpen = true)
            assertFalse(k.capsLock)
            k.tap("shift")
            assertTrue(k.capsLock)
            k.tap("a", "b", "space", "c", "delete", "d")
            assertEquals("AB D", k.buffer.text)
            assertTrue(k.capsLock)
            k.tap("shift", "e", "f")
            assertFalse(k.capsLock)
            assertEquals("AB Def", k.buffer.text)
        }
    }

    @Test fun capsLockSurvivesNumbersSymbolsAndAccentedLetters() {
        val k = Keyboard("", form = false, startOpen = true)
        k.tap("shift", "mode", "2", "à", "symbols", "_", "symbols", "è", "mode", "b")
        assertTrue(k.capsLock)
        assertEquals("2À_ÈB", k.buffer.text)
        k.tap("shift", "mode", "à")
        assertEquals("2À_ÈBà", k.buffer.text)
    }

    @Test fun physicalInputKeepsItsOwnCaseWithoutChangingCapsLock() {
        val k = Keyboard("", form = true, startOpen = true)
        k.activate(k.selected, physical = "Q")
        k.tap("shift")
        k.activate(k.selected, physical = "q")
        k.tap("q")
        assertEquals("QqQ", k.buffer.text)
        assertTrue(k.capsLock)
    }

    @Test fun hidingOrSubmittingResetsCapsLockBeforeReopening() {
        for (command in listOf("hide", "search")) {
            val k = Keyboard("", form = true, startOpen = true)
            var submitted: Boolean? = null
            k.onClose = { submitted = it }
            k.tap("shift", "a", "mode", command)
            assertEquals(command == "search", submitted)
            assertFalse(k.open)
            assertFalse(k.capsLock)
            assertEquals(0, k.stroke)
            k.openDeck(true)
            k.tap("b")
            assertEquals("Ab", k.buffer.text)
        }
    }
}
