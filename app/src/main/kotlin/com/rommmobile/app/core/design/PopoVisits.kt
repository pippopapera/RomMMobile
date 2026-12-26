package com.rommmobile.app.core.design

import kotlin.random.Random

/** One shared sequence for all platforms. Only successful visits advance the saved order. */
internal class PopoVisits(
    private val random: Random = Random.Default,
    saved: String? = null,
    private val persist: (String) -> Unit = {},
) {
    private var cursor = 0
    private var order = restore(saved) ?: deal(emptyList())

    fun peek(): Int = order[cursor]

    fun advance() {
        cursor++
        if (cursor == order.size) {
            order = deal(order)
            cursor = 0
        }
        persist(cursor.toString() + ":" + order.joinToString(","))
    }

    private fun restore(saved: String?): List<Int>? {
        if (saved == null || saved.length > 512) return null
        val index = saved.substringBefore(':').toIntOrNull() ?: return null
        if (index !in 0 until SIZE) return null
        val ids = saved.substringAfter(':').split(',').map { it.toIntOrNull() ?: return null }
        if (ids.size != SIZE || ids.toSet() != ALL_IDS) return null
        cursor = index
        return ids
    }

    private fun deal(previous: List<Int>): List<Int> {
        fun deck(range: IntRange): Iterator<Int> {
            if (previous.isEmpty()) return range.shuffled(random).iterator()
            // Draw from a moving window of the oldest lines. Each can move forward
            // by at most two five-visit groups, even across a full reshuffle.
            val left = previous.filterTo(mutableListOf()) { it in range }
            val window = 1 + left.size / 10
            return List(left.size) { left.removeAt(random.nextInt(minOf(window, left.size))) }.iterator()
        }

        val johnny = deck(JOHNNY_IDS)
        val popo = deck(POPO_IDS)
        val ghost = deck(GHOST_IDS)
        return buildList(SIZE) {
            repeat(SIZE / 5) { group ->
                // Keep the original introduction. Every group ends on the Relic,
                // with one other glitch in slot two or three, never back to back.
                val pattern = if (previous.isEmpty() && group == 0) 0 else random.nextInt(4)
                val j = johnny.next()
                val p = popo.next()
                val g = ghost.next()
                val q = popo.next()
                when (pattern) {
                    0 -> { add(j); add(p); add(g); add(q) }
                    1 -> { add(p); add(j); add(g); add(q) }
                    2 -> { add(p); add(g); add(j); add(q) }
                    else -> { add(p); add(g); add(q); add(j) }
                }
                add(ghost.next())
            }
        }
    }

    companion object {
        const val JOHNNY = 0
        const val POPO = 100
        const val GHOST = 200
        val JOHNNY_IDS = JOHNNY until JOHNNY + 20
        val POPO_IDS = POPO until POPO + 40
        val GHOST_IDS = GHOST until GHOST + 40
        private val ALL_IDS = (JOHNNY_IDS + POPO_IDS + GHOST_IDS).toSet()
        private val SIZE = ALL_IDS.size
    }
}
