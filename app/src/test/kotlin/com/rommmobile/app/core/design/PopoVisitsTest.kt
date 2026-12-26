package com.rommmobile.app.core.design

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class PopoVisitsTest {
    private val all = (PopoVisits.JOHNNY_IDS + PopoVisits.POPO_IDS + PopoVisits.GHOST_IDS).toSet()
    private fun PopoVisits.read() = peek().also { advance() }

    @Test fun firstMeetingIntroducesJohnnyThenPopoThenTheRelic() {
        val visits = PopoVisits(Random(2077))
        assertTrue(visits.read() in PopoVisits.JOHNNY_IDS)
        assertTrue(visits.read() in PopoVisits.POPO_IDS)
        assertTrue(visits.read() in PopoVisits.GHOST_IDS)
    }

    @Test fun oneHundredDifferentLinesBeforeRefillingEvenOnASinglePlatform() {
        val visits = PopoVisits(Random(10))
        var previous = emptyList<Int>()
        repeat(40) {
            val cycle = List(100) { visits.read() }
            assertEquals(all, cycle.toSet())
            assertNotEquals(previous, cycle)
            previous = cycle
        }
    }

    @Test fun noCloseRepeatsAtTheBoundaryAndNoLongWaitForTheRelic() {
        val visits = PopoVisits(Random(21))
        var lastGhost = -1
        var lastActor = -1
        var ghosts = 0
        val lastLine = mutableMapOf<Int, Int>()
        repeat(20_000) { i ->
            val id = visits.read()
            val actor = id / 100
            assertNotEquals(lastActor, actor)
            lastActor = actor
            lastLine.put(id, i)?.let { assertTrue(i - it >= 86) }
            if (id in PopoVisits.GHOST_IDS) {
                lastGhost = i
                ghosts++
            }
            assertTrue(i - lastGhost <= 2)
            if (i % 5 == 4) assertEquals((i + 1) / 5 * 2, ghosts)
        }
        assertEquals(8_000, ghosts)
    }

    @Test fun repeatedlyReadingTheSameVisibleLineDoesNotSpendVisits() {
        val snapshots = mutableListOf<String>()
        val visits = PopoVisits(Random(13)) { snapshots.add(it) }
        val first = visits.peek()
        repeat(100) { assertEquals(first, visits.peek()) }
        assertTrue(snapshots.isEmpty())
        visits.advance()
        assertNotEquals(first, visits.peek())
        assertEquals(1, snapshots.size)
    }

    @Test fun evenRestartingAfterEveryVisitPreservesTheQueueAndTheRefill() {
        var state: String? = null
        val draws = List(1_000) { i ->
            val visits = PopoVisits(Random(i), state) { state = it }
            val id = visits.read()
            assertEquals(visits.peek(), PopoVisits(Random(i + 1), state).peek())
            id
        }
        draws.chunked(100).forEach { assertEquals(all, it.toSet()) }
        draws.windowed(86).forEach { assertEquals(86, it.toSet().size) }
    }

    @Test fun invalidSnapshotsCannotProduceAnInvalidArrayIndex() {
        val order = all.joinToString(",")
        for (invalid in listOf("", "17", "-1:$order", "100:$order", "7:1,2", "0:broken",
            "1:" + List(100) { 0 }.joinToString(","), "1:" + order.replaceFirst("0,", "99,"))) {
            val visits = PopoVisits(Random(3), invalid)
            assertEquals(all, List(100) { visits.read() }.toSet())
        }
    }

    @Test fun bothLanguagesHaveOneDistinctShortLineForEveryId() {
        for (locale in listOf("values", "values-it")) {
            val file = File("src/main/res/$locale/popo_visits.xml")
            val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val arrays = xml.getElementsByTagName("string-array")
            val text = mutableSetOf<String>()
            for (i in 0 until arrays.length) {
                val group = arrays.item(i) as Element
                val range = when (group.getAttribute("name")) {
                    "popo_johnny" -> PopoVisits.JOHNNY_IDS
                    "popo_gamer" -> PopoVisits.POPO_IDS
                    "popo_ghost" -> PopoVisits.GHOST_IDS
                    else -> continue
                }
                val lines = group.getElementsByTagName("item")
                assertEquals(range.count(), lines.length)
                for (j in 0 until lines.length) {
                    val line = lines.item(j).textContent.trim()
                    assertTrue(line, line.length in 1..66)
                    assertTrue(line, text.add(line.lowercase()))
                }
            }
            assertEquals(all.size, text.size)
        }
    }

    @Test fun allSpritesHaveOneCompleteLoop() {
        for (actor in PopoActor.entries) {
            assertEquals(78, actor.timeline.size)
            assertTrue(actor.timeline.all { it >= 0 })
        }
    }
}
