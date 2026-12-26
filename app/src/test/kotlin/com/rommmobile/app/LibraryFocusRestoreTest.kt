package com.rommmobile.app

import androidx.paging.LoadState
import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.feature.library.LibraryFocusTarget
import com.rommmobile.app.feature.library.libraryFocusReady
import com.rommmobile.app.feature.library.libraryFocusTarget
import com.rommmobile.app.feature.library.librarySearchAnchor
import com.rommmobile.app.feature.library.newGlobalResults
import org.junit.Test
import java.io.IOException

class LibraryFocusRestoreTest {
    private val idle = LoadState.NotLoading(false)

    @Test fun changingGlobalResultsDiscardsOffsetsFromEitherViewMode() {
        assertThat(newGlobalResults(true, "wave", "wave 2")).isTrue()
        assertThat(newGlobalResults(true, "wave 4", "wave 5")).isTrue()
    }

    @Test fun reopeningTheSameResultsOrRestoringThePagerKeepsTheSelection() {
        for ((before, after) in listOf("travel" to "travel", "travel" to "", "" to "travel", "" to "")) {
            assertThat(newGlobalResults(true, before, after)).isFalse()
        }
    }

    @Test fun folderSearchKeepsItsOwnReturnHandling() {
        assertThat(newGlobalResults(false, "wave", "wave 2")).isFalse()
    }

    @Test fun restoredFolderWaitsForItsOwnResultsEvenIfTheUnfilteredPageHasArrived() {
        val saved = "  travel "
        assertThat(libraryFocusReady("", "", saved, idle)).isFalse()
        assertThat(libraryFocusReady(saved, "", saved, idle)).isFalse()
        assertThat(libraryFocusReady(saved, "travel", saved, LoadState.Loading)).isFalse()
        assertThat(libraryFocusReady(saved, "travel", saved, idle)).isTrue()
    }

    @Test fun clearingAFieldDoesNotConsumeTheOldResultPage() {
        assertThat(libraryFocusReady("travel", "travel", "", idle)).isFalse()
        assertThat(libraryFocusReady("", "travel", "", idle)).isFalse()
        assertThat(libraryFocusReady("", "", "", idle)).isTrue()
        assertThat(libraryFocusReady(" a ", "", " a ", idle)).isTrue()
    }

    @Test fun slowRetryWaitsForACompletedRefresh() {
        assertThat(libraryFocusReady("", "", null, LoadState.Error(IOException()))).isFalse()
        assertThat(libraryFocusReady("", "", null, LoadState.Loading)).isFalse()
        assertThat(libraryFocusReady("", "", null, idle)).isTrue()
        assertThat(libraryFocusReady("Travel", "Other", null, idle)).isFalse()
    }

    @Test fun slotBecomesFocusableWithoutACountOrLoadStateChange() {
        val destination = 690
        val count = 780
        val placeholder = libraryFocusTarget(destination, count) { it in 0..79 }
        val focused = libraryFocusTarget(destination, count) { it in 640..719 }
        assertThat(placeholder).isEqualTo(LibraryFocusTarget(690, false))
        assertThat(focused).isEqualTo(LibraryFocusTarget(690, true))
        assertThat(focused).isNotEqualTo(placeholder)
    }

    @Test fun onlyTheLatestDestinationIsInspected() {
        val inspected = mutableListOf<Int>()
        val target = libraryFocusTarget(2237, 2245) { inspected.add(it); it >= 2200 }
        assertThat(inspected).containsExactly(2237)
        assertThat(target).isEqualTo(LibraryFocusTarget(2237, true))
    }

    @Test fun noPendingRequestOrNoItemsDoesNotInspectAnInvalidSlot() {
        assertThat(libraryFocusTarget(null, 780) { error("no focus request") }).isNull()
        assertThat(libraryFocusTarget(690, 0) { error("empty list") }).isNull()
    }

    @Test fun aSmallerCatalogueClampsBeforeLookingUpTheSlot() {
        assertThat(libraryFocusTarget(690, 79) { it == 78 }).isEqualTo(LibraryFocusTarget(78, true))
        assertThat(libraryFocusTarget(-1, 79) { it == 0 }).isEqualTo(LibraryFocusTarget(0, true))
    }

    @Test fun openingSearchCapturesTheVisibleGameBeforeGridReflow() {
        for (focus in listOf(690, 691)) {
            // W685..X692 are visible when the search is opened. Reflow hides the last cards.
            var visible = (684..691).toList()
            val saved = librarySearchAnchor(true, false, focus) { visible }
            visible = (684..689).toList()
            assertThat(librarySearchAnchor(true, false, focus) { visible }).isEqualTo(684)
            assertThat(saved).isEqualTo(focus)
            assertThat(libraryFocusTarget(saved, 780) { it in 640..719 }).isEqualTo(LibraryFocusTarget(focus, true))
        }
    }

    @Test fun touchScrollOutsideTheSelectionReturnsToTheFirstVisibleGame() {
        assertThat(librarySearchAnchor(true, false, 10) { (684..691).toList() }).isEqualTo(684)
        assertThat(librarySearchAnchor(true, false, 685) { listOf(684, 686, 687) }).isEqualTo(684)
    }

    @Test fun listKeepsItsLastVisibleRowAndAnEmptyLayoutKeepsTheCursor() {
        assertThat(librarySearchAnchor(true, false, 691) { (687..691).toList() }).isEqualTo(691)
        assertThat(librarySearchAnchor(true, false, 691) { emptyList() }).isEqualTo(691)
    }

    @Test fun restoringAnOpenSearchOrClosingItNeverOverwritesTheSavedAnchor() {
        for ((open, wasOpen) in listOf(true to true, false to true, false to false)) {
            assertThat(librarySearchAnchor(open, wasOpen, 0) { error("must not read the viewport") }).isNull()
        }
    }
}
