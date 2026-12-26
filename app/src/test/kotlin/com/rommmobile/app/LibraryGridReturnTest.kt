package com.rommmobile.app

import androidx.compose.foundation.lazy.grid.LazyGridState
import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.input.GridFocusCoordinator
import com.rommmobile.app.feature.library.LibraryFocusTarget
import com.rommmobile.app.feature.library.LibraryGridReturn
import com.rommmobile.app.feature.library.currentLibraryFocus
import com.rommmobile.app.feature.library.libraryFocusTarget
import com.rommmobile.app.feature.library.recoveryFocus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Test

class LibraryGridReturnTest {
    private val origin = LibraryGridReturn(index = 79, id = 1080, columns = 3, first = 75, offset = 182)

    // Exercise Compose's real lazy scroll position and cursor without rendering frames.
    private fun exercise(block: GridFocusCoordinator.(LazyGridState) -> Unit) {
        val scope = CoroutineScope(StandardTestDispatcher())
        val grid = LazyGridState(origin.first, origin.offset)
        try {
            GridFocusCoordinator(grid, scope).apply {
                columns = origin.columns
                itemCount = 145
                onItemFocused(origin.index)
                block(grid)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test fun downToSkeletonThenUpRestoresThePinnedCardAndExactScrollOffset() = exercise { grid ->
        val down = verticalTarget(true)!!
        val pending = recoveryFocus(down, itemCount) { it < 80 }
        assertThat(pending).isEqualTo(82)
        assertThat(move(true)).isTrue()
        grid.requestScrollToItem(down)
        assertThat(grid.firstVisibleItemIndex).isEqualTo(82)
        val up = verticalTarget(false)!!
        assertThat(recoveryFocus(up, itemCount) { it < 80 }).isNull()
        assertThat(origin.restore(grid, up, 1080, columns)).isTrue()
        assertThat(move(false)).isTrue()
        assertThat(cursor).isEqualTo(79)
        assertThat(grid.firstVisibleItemIndex).isEqualTo(75)
        assertThat(grid.firstVisibleItemScrollOffset).isEqualTo(182)
        assertThat(currentLibraryFocus(pending, null, cursor)).isFalse()
    }

    @Test fun secondDownSupersedesFirstAndKeepsTheSameColumn() = exercise { grid ->
        move(true)
        val first = cursor
        move(true)
        assertThat(cursor).isEqualTo(85)
        assertThat(currentLibraryFocus(first, cursor, cursor)).isFalse()
        assertThat(currentLibraryFocus(cursor, cursor, cursor)).isTrue()
        assertThat(origin.restore(grid, cursor, 1086, columns)).isFalse()
    }

    @Test fun actualSelectionWinsEvenWhenAKeyEnteredTheGridFromOutside() = exercise {
        moveCursor(80)
        onItemFocused(78)
        assertThat(currentLibraryFocus(80, 80, cursor)).isFalse()
        assertThat(verticalTarget(true)).isEqualTo(81)
    }

    @Test fun horizontalMovementOrAnExitDoesNotAllowALateHandoff() = exercise {
        move(true)
        val old = cursor
        moveCursor(origin.index)
        assertThat(currentLibraryFocus(old, null, cursor)).isFalse()
        assertThat(verticalTarget(false)).isEqualTo(76)
        onItemFocused(78)
        assertThat(currentLibraryFocus(old, old, cursor)).isFalse()
        assertThat(verticalTarget(false)).isEqualTo(75)
    }

    @Test fun changedGameMissingGameOrReflowCannotRestoreAnOldViewport() = exercise { grid ->
        grid.requestScrollToItem(82)
        assertThat(origin.restore(grid, 79, 2080, columns)).isFalse()
        assertThat(origin.restore(grid, 79, null, columns)).isFalse()
        columns = 4
        assertThat(origin.restore(grid, 79, 1080, columns)).isFalse()
        assertThat(grid.firstVisibleItemIndex).isEqualTo(82)
    }

    @Test fun processRestorationOrDetailReturnHasNoLiveMoveAndCanSetANewCursor() = exercise {
        itemCount = 780
        columns = 4
        val saved = 691
        assertThat(cursor).isNotEqualTo(saved)
        assertThat(currentLibraryFocus(saved, saved, liveCursor = null)).isTrue()
        assertThat(libraryFocusTarget(saved, itemCount) { it < 80 }).isEqualTo(LibraryFocusTarget(saved, false))
        assertThat(libraryFocusTarget(saved, itemCount) { it in 640..719 }).isEqualTo(LibraryFocusTarget(saved, true))
        focusAt(saved)
        assertThat(verticalTarget(true)).isEqualTo(695)
        assertThat(currentLibraryFocus(saved, 0, liveCursor = null)).isFalse()
    }
}
