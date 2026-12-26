package com.rommmobile.app.feature.main

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class HomeTabsTest {
    private val order = listOf(
        Section.PLATFORMS, Section.COLLECTIONS, Section.LOCAL, Section.SEARCH, Section.DOWNLOADS, Section.SETTINGS,
    )

    @Test fun shouldersVisitEveryVisibleTabAndWrapFromBothEnds() {
        assertEquals(order, Section.entries.toList())
        for ((i, section) in order.withIndex()) {
            val state = HomeTabs().select(section)
            assertEquals(order[(i + 1) % order.size], state.next().section)
            assertEquals(order[(i - 1 + order.size) % order.size], state.previous().section)
            assertEquals(section, state.next().previous().section)
            assertEquals(section, state.previous().next().section)
        }
    }

    @Test fun downloadsAndSettingsHaveOneReturnPointEvenAfterRepeatedSwitches() {
        for (start in order.take(4)) {
            val original = HomeTabs().select(start)
            var cursor = original.select(Section.DOWNLOADS)
            repeat(50) {
                cursor = cursor.next()
                assertEquals(Section.SETTINGS, cursor.section)
                assertEquals(original, cursor.back())
                cursor = cursor.previous()
                assertEquals(Section.DOWNLOADS, cursor.section)
                assertSame(cursor, cursor.select(Section.DOWNLOADS))
            }
            assertEquals(original, cursor.back())
            assertEquals(HomeTabs(), cursor.back().back())
        }
    }

    @Test fun shoulderWrapAndDirectShortcutsRespectLastBrowsingTab() {
        val settings = HomeTabs().previous()
        assertEquals(Section.SETTINGS, settings.section)
        assertEquals(HomeTabs(), settings.back())
        val search = settings.select(Section.SEARCH)
        assertEquals(search, search.next().next().back())
        assertEquals(HomeTabs(), search.next().next().next())
        val local = search.select(Section.DOWNLOADS).select(Section.LOCAL)
        assertEquals(local, local.select(Section.SETTINGS).back())
        assertEquals(HomeTabs(), local.back())
    }

    @Test fun savedHomePreservesSelectionAndBackDestination() {
        val search = HomeTabs().select(Section.SEARCH)
        val current = search.next().next()
        val out = ByteArrayOutputStream()
        ObjectOutputStream(out).use { it.writeObject(current) }
        val restored = ObjectInputStream(ByteArrayInputStream(out.toByteArray())).use { it.readObject() as HomeTabs }
        assertEquals(Section.SETTINGS, restored.section)
        assertEquals(search, restored.back())
    }
}
