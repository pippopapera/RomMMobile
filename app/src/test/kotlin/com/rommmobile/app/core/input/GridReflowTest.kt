package com.rommmobile.app.core.input

import androidx.compose.foundation.lazy.grid.LazyGridState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GridReflowTest {
    private fun exercise(block: GridFocusCoordinator.() -> Unit) {
        val scope = CoroutineScope(StandardTestDispatcher())
        try {
            GridFocusCoordinator(LazyGridState(), scope).run(block)
        } finally {
            scope.cancel()
        }
    }

    @Test fun verticalMovesFollowTheItemWhenColumnCountChanges() = exercise {
        columns = 5
        itemCount = 21
        onItemFocused(9)
        columns = 3
        assertTrue(move(down = false))
        assertEquals(6, cursor)
        onItemFocused(6)
        columns = 4
        assertTrue(move(down = true))
        assertEquals(10, cursor)
    }

    @Test fun recomposingAShortLastRowKeepsThePreferredColumn() = exercise {
        columns = 5
        itemCount = 12
        onItemFocused(9)
        assertTrue(move(down = true))
        assertEquals(11, cursor)
        onItemFocused(11)
        columns = 5
        assertTrue(move(down = false))
        assertEquals(9, cursor)
    }

    @Test fun choosingAnotherItemInTheShortRowChangesThePreferredColumn() = exercise {
        columns = 5
        itemCount = 12
        onItemFocused(9)
        assertTrue(move(down = true))
        onItemFocused(11)
        onItemFocused(10)
        assertTrue(move(down = false))
        assertEquals(5, cursor)
    }
}
