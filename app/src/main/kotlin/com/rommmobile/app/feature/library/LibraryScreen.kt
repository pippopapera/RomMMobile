package com.rommmobile.app.feature.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ViewList
import com.rommmobile.app.core.design.RommIcon as Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.paging.LoadState
import androidx.paging.CombinedLoadStates
import androidx.paging.ItemSnapshotList
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.compose.foundation.layout.size
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.rounded.Search
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.text.style.TextOverflow
import com.rommmobile.app.R
import com.rommmobile.app.core.design.ErrorState
import com.rommmobile.app.core.design.EmptyState
import com.rommmobile.app.core.design.OfflineBanner
import com.rommmobile.app.core.design.PadBar
import com.rommmobile.app.core.design.RommDialog
import com.rommmobile.app.core.design.RommTheme
import com.rommmobile.app.core.design.PopoEncounter
import com.rommmobile.app.core.design.rememberPopoEncounter
import com.rommmobile.app.core.design.RommTopBar
import com.rommmobile.app.core.design.gamepadFocusIcon
import com.rommmobile.app.core.input.GamepadAction
import com.rommmobile.app.core.input.LocalGamepad
import com.rommmobile.app.core.input.LogicalButton
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.CompositionLocalProvider
import com.rommmobile.app.core.input.GridBringIntoViewSpec
import com.rommmobile.app.core.input.gridDpadNavigation
import com.rommmobile.app.core.input.gridFocusItem
import com.rommmobile.app.core.input.rememberGridFocusCoordinator
import com.rommmobile.app.core.input.rememberHasGamepad
import com.rommmobile.app.core.input.rightStickScroll
import com.rommmobile.app.core.network.ApiErrorKind
import com.rommmobile.app.core.network.ApiException
import com.rommmobile.app.data.prefs.ViewMode
import com.rommmobile.app.data.repo.LibrarySource
import com.rommmobile.app.data.repo.Rom
import com.rommmobile.app.data.repo.UnexpectedEmptyPage
import com.rommmobile.app.data.repo.isTransientLibraryError
import com.rommmobile.app.feature.downloads.DownloadMiniBar
import com.rommmobile.app.feature.downloads.FolderDialog
import com.rommmobile.app.feature.downloads.RedownloadDialog
import com.rommmobile.app.feature.main.key
import com.rommmobile.app.feature.search.InlineDeck
import com.rommmobile.app.feature.search.NetrunnerPane
import com.rommmobile.app.feature.search.PopoNetrunner
import com.rommmobile.app.feature.search.QueryLine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged

internal fun retryLibraryOnReturn(
    refresh: LoadState, prepend: LoadState, append: LoadState, populated: Boolean = false,
): Boolean {
    if (refresh is LoadState.Loading || (refresh is LoadState.Error && !populated)) return false
    val errors = listOfNotNull(refresh as? LoadState.Error, prepend as? LoadState.Error, append as? LoadState.Error)
    // Paging retries both directions at once. Do not retry an unrelated permanent error.
    return errors.isNotEmpty() && errors.all { it.error.isTransientLibraryError() }
}

// A viewport hint alone cannot restart a failed Paging load. A fresh user action can,
// but only when it needs the failed side and every failed load is safe to retry.
internal fun failedLibrarySelection(
    load: CombinedLoadStates, rows: ItemSnapshotList<*>, index: Int, allowBoundary: Boolean = false,
): LoadState.Error? {
    if (load.refresh is LoadState.Loading || rows.size == 0) return null
    // A client-side filter suppresses placeholders. Stepping past the last loaded row
    // can still reach a failed page, but cannot select a row until it exists.
    if (index !in rows.indices) {
        if (!allowBoundary || load.refresh is LoadState.Error) return null
        if (index == -1 && rows.placeholdersBefore != 0) return null
        if (index == rows.size && rows.placeholdersAfter != 0) return null
        if (index != -1 && index != rows.size) return null
    }
    val edge = when {
        index < rows.placeholdersBefore -> load.prepend
        index >= rows.size - rows.placeholdersAfter -> load.append
        else -> return null
    }
    val failure = load.refresh as? LoadState.Error ?: edge as? LoadState.Error ?: return null
    for (state in listOf(load.refresh, load.prepend, load.append)) {
        if (state !is LoadState.Error) continue
        val error = state.error
        if (!error.isTransientLibraryError() && (error as? ApiException)?.cause !is UnexpectedEmptyPage) return null
    }
    return failure
}

// Only an unloaded target still needs a handoff. A new move to a loaded game or
// out of the list must cancel the previous one, even while the old request is running.
internal inline fun recoveryFocus(index: Int, count: Int, loaded: (Int) -> Boolean): Int? =
    index.takeIf { it in 0 until count && !loaded(it) }

// A card keeps focus while the pad explores placeholders. Returning to the pinned
// card does not fire another focus event, so Compose will not scroll it back.
internal data class LibraryGridReturn(
    val index: Int, val id: Int, val columns: Int, val first: Int, val offset: Int,
) {
    fun matches(target: Int, currentId: Int?, currentColumns: Int): Boolean =
        target == index && currentId == id && currentColumns == columns

    fun restore(grid: LazyGridState, target: Int, currentId: Int?, currentColumns: Int): Boolean {
        if (!matches(target, currentId, currentColumns)) return false
        grid.requestScrollToItem(first, offset)
        return true
    }
}

// Only a live pad move or letter jump owns the cursor. A saved selection, a
// search and a return from details are allowed to move it to a new position.
internal fun currentLibraryFocus(expected: Int?, pending: Int?, liveCursor: Int?): Boolean =
    expected != null && pending == expected && (liveCursor == null || liveCursor == expected)

private fun effectiveTerm(s: String) = s.trim().let { if (it.length >= 2) it else "" }

// Only a different, applied global query invalidates both saved viewports.
// The pager briefly has no term when restoring the same search after process death.
internal fun newGlobalResults(global: Boolean, previous: String, applied: String): Boolean =
    global && previous.isNotEmpty() && applied.isNotEmpty() && previous != applied

// After process death the saved folder field can be restored a frame before the ViewModel.
internal fun libraryFocusReady(requested: String, applied: String, folderField: String?, refresh: LoadState): Boolean =
    refresh is LoadState.NotLoading && effectiveTerm(requested) == applied &&
        (folderField == null || effectiveTerm(folderField) == applied)

internal data class LibraryFocusTarget(val index: Int, val loaded: Boolean)

internal inline fun libraryFocusTarget(index: Int?, count: Int, loaded: (Int) -> Boolean): LibraryFocusTarget? {
    if (index == null || count == 0) return null
    val target = index.coerceIn(0, count - 1)
    return LibraryFocusTarget(target, loaded(target))
}

// Keep a visible selection. After a touch scroll the cursor can still be pinned off-screen,
// in which case return to the first game the user was actually looking at.
internal inline fun librarySearchAnchor(
    open: Boolean, wasOpen: Boolean, focused: Int, visibleIndices: () -> List<Int>,
): Int? {
    if (!open || wasOpen) return null
    val visible = visibleIndices()
    return if (focused in visible) focused else visible.firstOrNull() ?: focused
}

@Composable
fun libraryViewModel(source: LibrarySource, onlyPresent: Boolean = false): LibraryViewModel =
    hiltViewModel<LibraryViewModel, LibraryViewModel.Factory>(key = source.key + if (onlyPresent) ":present" else "") { factory ->
        factory.create(source, onlyPresent)
    }

/** Full-screen library for a platform or a collection. */
@Composable
fun LibraryScreen(
    source: LibrarySource,
    title: String,
    onBack: () -> Unit,
    onOpenGame: (Int) -> Unit,
    onOpenDownloads: () -> Unit,
    onlyPresent: Boolean = false,
) {
    // The filter travels in the ViewModel key: flipping it after the first composition built
    // the unfiltered pager first and threw it away, one full first page per opening.
    val vm = libraryViewModel(source, onlyPresent)
    val state by vm.state.collectAsStateWithLifecycle()
    var showSort by remember { mutableStateOf(false) }
    // Search scoped to this folder. Open/closed lives here so the top bar icon and the pad's
    // Select drive the same field; the text itself belongs to the content below.
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    val folderDeck = remember { mutableStateOf(false) }
    val typingShort = RommTheme.layout.isShort && searchOpen && folderDeck.value
    val meta by vm.meta.collectAsStateWithLifecycle()
    // On the Installed shelf the server total read "1043 giochi" above a hundred cards: the
    // number shown there is the one on the shelf card, what is actually on this device.
    val presence by vm.presence.collectAsStateWithLifecycle()
    val shownTotal = if (onlyPresent && source is LibrarySource.ByPlatform) presence[source.platformSlug]?.size else meta.total
    val visit = if (RommTheme.isPopo && source is LibrarySource.ByPlatform) {
        rememberPopoEncounter(source.platformSlug, visible = !searchOpen)
    } else null
    val subtitle = shownTotal?.let { pluralStringResource(R.plurals.n_games, it, it) }

    Column(Modifier.fillMaxSize()) {
        if (!typingShort) RommTopBar(title = title, subtitle = subtitle, onBack = onBack) {
            // Not on the Installed shelf: its list is the server's pages sieved through the local
            // index, and a term that leaves the first pages empty would stall Paging with a false
            // "nothing found". That shelf is short by nature; the folders are where search earns
            // its place.
            if (!onlyPresent) {
                IconButton(onClick = { searchOpen = !searchOpen }, modifier = Modifier.gamepadFocusIcon()) {
                    Icon(Icons.Rounded.Search, contentDescription = stringResource(R.string.hint_search))
                }
            }
            IconButton(onClick = { vm.toggleView() }, modifier = Modifier.gamepadFocusIcon()) {
                Icon(if (state.viewMode == ViewMode.GRID) Icons.Rounded.ViewList else Icons.Rounded.GridView, contentDescription = stringResource(R.string.action_toggle_view))
            }
            IconButton(onClick = { showSort = true }, modifier = Modifier.gamepadFocusIcon()) {
                Icon(Icons.Rounded.Tune, contentDescription = stringResource(R.string.sort_title))
            }
        }
        if (visit != null) PopoEncounter(visit)
        LibraryContent(
            vm = vm,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            showPlatform = source !is LibrarySource.ByPlatform,
            onOpenGame = onOpenGame,
            onOpenDownloads = onOpenDownloads,
            showSort = showSort,
            onShowSort = { showSort = it },
            onLeaveAfterDelete = onBack,
            searchPlaceholder = if (onlyPresent) null else stringResource(R.string.search_in_placeholder, title),
            searchOpen = searchOpen,
            folderDeckState = folderDeck,
            onSearchOpen = { searchOpen = it },
        )
        // Leave the short viewport to the keyboard until the user finishes editing.
        if (!typingShort) DownloadMiniBar(onClick = onOpenDownloads)
    }
}

/**
 * The grid / list itself, reusable by Search and the two-pane layout. Owns the alphabet rail,
 * the letter jumps, the focused item and the gamepad shortcuts of the list.
 */
@Composable
fun LibraryContent(
    vm: LibraryViewModel,
    modifier: Modifier = Modifier,
    showPlatform: Boolean,
    onOpenGame: (Int) -> Unit,
    onOpenDownloads: () -> Unit,
    showSort: Boolean = false,
    onShowSort: (Boolean) -> Unit = {},
    emptyMessage: String? = null,
    /** False when an enclosing screen already owns the R3 shortcut (Home shell, two-pane). */
    handleDownloadsShortcut: Boolean = true,
    /** Where a finished bulk delete leaves the user: back on the platform they came from. */
    onLeaveAfterDelete: () -> Unit = {},
    /**
     * Search inside this list, scoped to its source. Null for a list that has its own field (the
     * Search tab) - the placeholder names the folder, "Search in Game Boy".
     */
    searchPlaceholder: String? = null,
    searchOpen: Boolean = false,
    onSearchOpen: (Boolean) -> Unit = {},
    searchDeckOpen: Boolean = false,
    folderDeckState: MutableState<Boolean> = remember { mutableStateOf(false) },
) {
    val layout = RommTheme.layout
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val meta by vm.meta.collectAsStateWithLifecycle()
    val presence by vm.presence.collectAsStateWithLifecycle()
    val progress by vm.progressByRom.collectAsStateWithLifecycle()
    val pending by vm.enqueue.pending.collectAsStateWithLifecycle()
    val redownload by vm.enqueue.confirmRedownload.collectAsStateWithLifecycle()
    val items: LazyPagingItems<Rom> = vm.items.collectAsLazyPagingItems()
    // A cached pager retains a failed edge or letter jump when returning from another screen.
    // Take a single snapshot per resume. Watching every error would retry forever offline.
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(items, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val load = snapshotFlow { items.loadState }.first { it.refresh !is LoadState.Loading }
            if (retryLibraryOnReturn(load.refresh, load.prepend, load.append, items.itemCount > 0)) items.retry()
        }
    }
    val hasGamepad by rememberHasGamepad()
    val searchable = searchPlaceholder != null
    val globalSearch = vm.source == LibrarySource.Search
    // Keep the filter, not an open keyboard, across navigation and activity recreation.
    var folderDeck by folderDeckState
    val typing = searchDeckOpen || (searchable && searchOpen && folderDeck)
    // The term outlives this composition in the ViewModel (a game opened from the results and
    // closed again finds the same list); the field text is only its editable mirror.
    var text by rememberSaveable { mutableStateOf(state.searchTerm) }
    // What the pager shows versus what the field says. The ViewModel sets appliedTerm only once
    // a query's first page has landed, so "typed == applied" means the list on screen is the one
    // the user asked for, and anything that wants to move the cursor can trust its indices.
    val appliedTerm = state.appliedTerm
    val resultsShown = searchable && appliedTerm.isNotEmpty()
    val fieldFr = remember { FocusRequester() }
    val inputMode = LocalInputModeManager.current
    // The card the pad was on before the search opened; closing the search returns to it.
    var preSearchFocus by rememberSaveable { mutableIntStateOf(0) }
    // The pad's next stop in the list, owed until the list it refers to is on screen and the row
    // exists. Null when nothing is owed.
    var pendingFocus by rememberSaveable { mutableStateOf<Int?>(null) }
    var initialFocusDone by remember { mutableStateOf(pendingFocus != null) }
    fun editFolder(value: String) { text = value; vm.setSearchTerm(value) }

    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    // Paging takes its load hints from the VIEWPORT, not from every composed cell. The focused
    // card is pinned so it stays composed while the grid scrolls away under it; a pinned cell that
    // keeps asking for its own index reads to Paging as the user being THERE, far from the rows on
    // screen, which it answers by refreshing around it - the viewport turns to placeholders, asks
    // back, and the two ends refetch each other until the screen is left. So cells peek, and only
    // the first and last visible index ask; prefetch distance does the rest.
    // Keep the user's view preference. During entry, show titles in the space above the keys.
    val gridMode = state.viewMode == ViewMode.GRID && !typing
    // A letter jump scrolls at once but is not reported to Paging until jumps stop coming for a
    // moment, or the finger lifts. Each report is a refresh: a new generation, a fresh query on
    // the server around the new anchor. A scrub along the rail is a jump per letter crossed; when
    // every one was reported the server was handed a query per letter, cancelled or not, and the
    // one that mattered queued behind all the others while the grid sat on skeletons. L1/R1
    // pressed in a burst are the same scrub with buttons.
    var holdHints by remember { mutableStateOf(false) }
    var jumpSerial by remember { mutableIntStateOf(0) }
    val pad = LocalGamepad.current
    fun failedAt(index: Int, allowBoundary: Boolean = false): LoadState.Error? {
        val load = items.loadState
        if (load.refresh !is LoadState.Error && load.prepend !is LoadState.Error && load.append !is LoadState.Error) return null
        if (owner.lifecycle.currentState != Lifecycle.State.RESUMED || pad.modalDepth != 0) return null
        if (typing || state.offline || effectiveTerm(state.searchTerm) != appliedTerm) return null
        return failedLibrarySelection(load, items.itemSnapshotList, index, allowBoundary)
    }
    // Never use a previous gesture to retry a failure that happened after it. Scrubbing
    // the rail or holding L1/R1 commits only the final destination on release.
    var failedJump by remember { mutableStateOf<Pair<Int, LoadState.Error>?>(null) }
    var recoveringFocus by remember { mutableStateOf(false) }
    var queuedJump by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(jumpSerial, holdHints) {
        if (holdHints) {
            delay(220)
            holdHints = false
        } else {
            val request = failedJump ?: return@LaunchedEffect
            // The first shoulder repeat comes later than the normal 220 ms hint window.
            // Wait only on the failed path so holding a button cannot retry twice.
            pad.held.first { keys ->
                keys.none { code -> pad.logicalFor(code).let { it == LogicalButton.L1 || it == LogicalButton.R1 } }
            }
            if (request !== failedJump) return@LaunchedEffect
            val (index, error) = request
            failedJump = null
            if (failedAt(index) === error) items.retry()
        }
    }
    LaunchedEffect(items, gridMode) {
        snapshotFlow {
            val info = if (gridMode) gridState.layoutInfo.visibleItemsInfo.let { it.firstOrNull()?.index to it.lastOrNull()?.index }
            else listState.layoutInfo.visibleItemsInfo.let { it.firstOrNull()?.index to it.lastOrNull()?.index }
            // The refresh state is part of the key on purpose. Every Paging jump starts a new
            // generation, and one invalidated before its first page landed makes the next restart
            // from offset 0 while the viewport is parked far away, showing the very same indices
            // as before. Asking again once each refresh has settled is what tells that generation
            // where we are; without it the cells stayed skeletons until the screen was left.
            Triple(info.first, info.second, items.itemCount) to (items.loadState.refresh to holdHints)
        }.distinctUntilChanged().collect { (range, gate) ->
            val (first, last, count) = range
            val (refresh, hold) = gate
            // Released, the hold re-emits the same range and the report goes out then.
            if (hold || refresh !is LoadState.NotLoading) return@collect
            if (count == 0 || first == null || last == null) return@collect
            items[first.coerceIn(0, count - 1)]
            items[last.coerceIn(0, count - 1)]
        }
    }
    val gridFocus = rememberGridFocusCoordinator(gridState)
    val isGrid = gridMode
    fun failedTouchEdge(append: Boolean, visible: Boolean): LoadState.Error? {
        val rows = items.itemSnapshotList
        val missing = if (append) rows.placeholdersAfter else rows.placeholdersBefore
        val index = if (append) rows.size - missing else missing - 1
        val failed = failedAt(index, allowBoundary = true) ?: return null
        if (!visible) return failed
        val edge = if (isGrid) gridState.layoutInfo.visibleItemsInfo.let {
            (if (append) it.lastOrNull() else it.firstOrNull())?.index
        } else listState.layoutInfo.visibleItemsInfo.let {
            (if (append) it.lastOrNull() else it.firstOrNull())?.index
        }
        val canScroll = if (isGrid) {
            if (append) gridState.canScrollForward else gridState.canScrollBackward
        } else {
            if (append) listState.canScrollForward else listState.canScrollBackward
        }
        return failed.takeIf { touchesFailedEdge(append, rows.size, missing, edge, canScroll) }
    }
    val installed = state.presenceFilter == PresenceFilter.PRESENT
    val letters = remember(meta) { vm.letters(meta) }
    var gridColumns by remember { mutableIntStateOf(1) }
    // Where the SELECTION is when it is on screen, otherwise the middle of the first visible row.
    // Two reasons: with several columns the top row is usually shared between two letters, and at
    // the end of the list the grid cannot scroll further, so the top row lags a letter behind.
    val anchorIndex by remember(isGrid, gridColumns) {
        derivedStateOf {
            if (!isGrid) listState.firstVisibleItemIndex
            else {
                val info = gridState.layoutInfo.visibleItemsInfo
                val first = info.firstOrNull()?.index ?: 0
                val last = info.lastOrNull()?.index ?: first
                if (gridFocus.cursorValid && gridFocus.cursor in first..last) gridFocus.cursor
                else first + gridColumns / 2
            }
        }
    }
    // Only the letter is drawn. L1/R1 still read the exact anchor at the time of the press.
    val currentLetter by remember(letters, isGrid, gridColumns) {
        derivedStateOf { letters.letterAtAnchor(anchorIndex)?.label }
    }
    // The alphabet indexes the whole folder. Hide it during input and over search results.
    val railVisible = !typing && !globalSearch && state.railAvailable && letters.any { it.offset != null } && items.itemCount > 0 && !resultsShown

    // Survives leaving for a game and coming back, so B lands on the game you opened rather than
    // on the first card of the page.
    var lastFocused by rememberSaveable { mutableIntStateOf(0) }
    var gridReturn by remember { mutableStateOf<LibraryGridReturn?>(null) }
    fun returnPoint(): LibraryGridReturn? {
        if (!isGrid || !gridFocus.cursorValid || gridFocus.cursor != lastFocused) return null
        val index = lastFocused
        if (index !in 0 until items.itemCount) return null
        val id = items.peek(index)?.id ?: return null
        if (gridState.layoutInfo.visibleItemsInfo.none { it.index == index }) return null
        return LibraryGridReturn(index, id, gridColumns, gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset)
    }

    // Bulk uninstall lives only on the Installed shelf: everywhere else there is nothing to remove.
    var selecting by remember { mutableStateOf(false) }
    val picked = remember { mutableStateMapOf<Int, Rom>() }
    var confirmBulk by remember { mutableStateOf(false) }
    fun leaveSelection() { selecting = false; picked.clear() }
    // The two never contend today (search is off on the Installed shelf, the only place a
    // selection exists); the order still says which mode is the inner one should that change.
    BackHandler(enabled = searchOpen && !typing) { onSearchOpen(false) }
    BackHandler(enabled = selecting) { leaveSelection() }
    var pendingFocusIndex by remember { mutableIntStateOf(-1) }
    var jumpLabel by remember { mutableStateOf<String?>(null) }
    val containerFr = remember { FocusRequester() }

    // Letter jumps: scroll, then hand focus to the first item of that letter.
    LaunchedEffect(vm, isGrid) {
        vm.jumps.collect { offset ->
            if (queuedJump != offset) return@collect
            val serial = jumpSerial
            // A fresh generation has no items for a moment; a jump landing then would clamp to 0.
            if (items.itemCount == 0) withTimeoutOrNull(3_000) { snapshotFlow { items.itemCount }.first { it > 0 } }
            if (items.itemCount == 0 || queuedJump != offset || jumpSerial != serial) return@collect
            val target = offset.coerceIn(0, items.itemCount - 1)
            if (isGrid) gridState.scrollToItem(target) else listState.scrollToItem(target)
            if (queuedJump != offset || jumpSerial != serial) return@collect
            queuedJump = null
            if (hasGamepad) lastFocused = target
            // A long jump can land on a placeholder. The normal five layout frames
            // expire before the end of a held R1 and before Paging even starts the
            // request. Track the cursor now and focus the real card after loading.
            val unloaded = target >= items.itemCount || items.peek(target) == null
            pendingFocus = if (hasGamepad && unloaded) target else null
            recoveringFocus = pendingFocus != null
            if (!recoveringFocus) gridReturn = null
            if (hasGamepad && !unloaded) inputMode.requestInputMode(InputMode.Keyboard)
            if (isGrid) {
                gridFocus.itemCount = items.itemCount
                if (hasGamepad && !unloaded) gridFocus.focusAt(target) else gridFocus.moveCursor(target)
            } else {
                pendingFocusIndex = if (pendingFocus == null) target else -1
            }
            // Hand Paging the anchor right away, whatever the viewport already reported - unless
            // more jumps are on their way, in which case the hint effect reports on release.
            if (!holdHints && target < items.itemCount) items[target]
            jumpLabel = vm.currentLetter(letters, target)?.label
        }
    }
    LaunchedEffect(jumpLabel) { if (jumpLabel != null) { delay(600); jumpLabel = null } }
    // Every jump goes through here: the hold starts (or restarts) before the jump is emitted.
    fun jump(entry: LetterEntry) {
        if (entry.offset == null) return
        queuedJump = entry.offset
        failedJump = failedAt(entry.offset)?.let { entry.offset to it }
        gridReturn = if (hasGamepad && entry.offset in 0 until items.itemCount && items.peek(entry.offset) == null) {
            gridReturn ?: returnPoint()
        } else null
        recoveringFocus = false
        if (hasGamepad) initialFocusDone = true
        pendingFocus = null
        pendingFocusIndex = -1
        holdHints = true
        jumpSerial++
        vm.jumpTo(entry)
    }

    fun cancelRecoveryFocus() {
        queuedJump = null
        failedJump = null
        gridReturn = null
        if (!recoveringFocus) return
        recoveringFocus = false
        pendingFocus = null
        pendingFocusIndex = -1
    }

    fun onGameFocused(index: Int) {
        // After a touch the first key can enter the grid from outside, bypassing
        // its key preview. Keep that real selection over any pending letter.
        if (recoveringFocus && index != pendingFocus && owner.lifecycle.currentState == Lifecycle.State.RESUMED) {
            cancelRecoveryFocus()
        }
        lastFocused = index
    }

    fun horizontalMove() {
        val origin = gridReturn
        if (recoveringFocus && isGrid && origin != null && origin.index in 0 until items.itemCount &&
            origin.matches(origin.index, items.peek(origin.index)?.id, gridColumns)) {
            // Let Compose choose the adjacent card or leave at the edge. If it finds
            // neither, the next vertical move must start from the still-focused card.
            gridFocus.moveCursor(origin.index)
            lastFocused = origin.index
        }
        cancelRecoveryFocus()
    }

    fun retryPadMove(down: Boolean, repeated: Boolean) {
        val waitingForRelease = failedJump != null
        queuedJump = null
        failedJump = null
        val index = if (isGrid) gridFocus.verticalTarget(down) ?: (if (down) items.itemCount else -1)
            else lastFocused + if (down) 1 else -1
        val retry = !repeated && !waitingForRelease && failedAt(index, allowBoundary = true) != null
        val next = if (!hasGamepad || typing || state.offline || effectiveTerm(state.searchTerm) != appliedTerm) null
            else recoveryFocus(index, items.itemCount) { items.peek(it) != null }
        if (!retry && !recoveringFocus && (!isGrid || next == null)) return
        if (isGrid && next != null && !recoveringFocus) gridReturn = returnPoint()
        if (next == null) {
            val origin = gridReturn
            if (origin != null && isGrid && index in 0 until items.itemCount &&
                origin.restore(gridState, index, items.peek(index)?.id, gridColumns)) {
                lastFocused = index
            }
            gridReturn = null
        }
        pendingFocusIndex = -1
        pendingFocus = next
        recoveringFocus = pendingFocus != null
        if (retry) items.retry()
    }

    val refresh = items.loadState.refresh
    val focusReady = libraryFocusReady(
        state.searchTerm, appliedTerm, if (searchable) (if (searchOpen) text else "") else null, refresh,
    ) && (!globalSearch || appliedTerm.isNotEmpty())
    // A saved index may still be a placeholder when the first page arrives. Use the same
    // deferred handoff as a letter jump, never spend the grid's five layout frames on a skeleton.
    LaunchedEffect(items.itemCount, hasGamepad, isGrid, typing, focusReady) {
        if (typing || initialFocusDone || !hasGamepad || !focusReady || items.itemCount == 0) return@LaunchedEffect
        delay(80)
        if (initialFocusDone || pendingFocus != null) return@LaunchedEffect
        initialFocusDone = true
        pendingFocus = lastFocused
    }

    // Where the list goes next: the pad's cursor, or just the scroll position for fingers. Applied
    // at once when the typed term is already the one the pager shows; otherwise it waits for that
    // pager's first page, and then for the row itself, which deep in a long folder may still be a
    // placeholder. Never while the field has focus.
    fun requestListFocus(index: Int) { cancelRecoveryFocus(); pendingFocus = index }
    var wasTyping by remember { mutableStateOf(typing) }
    LaunchedEffect(typing) {
        if (typing) {
            initialFocusDone = true
            cancelRecoveryFocus()
            pendingFocus = null
            pendingFocusIndex = -1
        } else if (wasTyping) {
            requestListFocus(if (searchable && (!searchOpen || effectiveTerm(text).isEmpty())) preSearchFocus else 0)
        }
        wasTyping = typing
    }
    // Observe the actual slot too. Loading and NotLoading may arrive in the same frame,
    // leaving both the load state and the size unchanged while the slot becomes a real game.
    val expectedFocus = pendingFocus
    val target = if (typing || !focusReady) null
        else libraryFocusTarget(expectedFocus, items.itemCount) { items.peek(it) != null }
    LaunchedEffect(expectedFocus, target, focusReady, typing, isGrid) {
        if (expectedFocus == null || typing || !focusReady) return@LaunchedEffect
        if (recoveringFocus && owner.lifecycle.currentState != Lifecycle.State.RESUMED) {
            owner.lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
        }
        val liveCursor = if (recoveringFocus && isGrid && gridFocus.cursorValid) gridFocus.cursor else null
        if (!currentLibraryFocus(expectedFocus, pendingFocus, liveCursor)) {
            if (expectedFocus == pendingFocus) cancelRecoveryFocus()
            return@LaunchedEffect
        }
        if (target == null) {
            gridReturn = null
            recoveringFocus = false
            pendingFocus = null
            if (searchOpen && searchable && hasGamepad) {
                inputMode.requestInputMode(InputMode.Keyboard)
                fieldFr.requestFocus()
            }
            return@LaunchedEffect
        }
        val idx = target.index
        if (!target.loaded) {
            // Bring the placeholder into view so Paging fetches its page.
            if (isGrid) gridState.scrollToItem(idx) else listState.scrollToItem(idx)
            return@LaunchedEffect
        }
        gridReturn = null
        lastFocused = idx
        if (hasGamepad) inputMode.requestInputMode(InputMode.Keyboard)
        if (isGrid) {
            // The coordinator learns the new count from an effect inside the grid, which runs
            // after this one; left stale at the result count it would clamp the index to 0.
            gridFocus.itemCount = items.itemCount
            if (hasGamepad) gridFocus.focusAt(idx, keepColumn = recoveringFocus) else gridState.scrollToItem(idx)
        } else {
            listState.scrollToItem(idx)
            if (hasGamepad) pendingFocusIndex = idx
        }
        recoveringFocus = false
        pendingFocus = null
    }
    // Opening shows the keyboard, closing wipes the term so the folder
    // is whole again, and sends the cursor back to the card it left. Compared against the value
    // seen at first composition so a restored "open" (rotation, process death, back from a game)
    // does not throw the keyboard up on its own.
    var wasOpen by remember { mutableStateOf(searchOpen) }
    // Capture the old viewport during composition. By the time the effect runs the search
    // field may have changed the grid's column count and hidden the selected card.
    val openingAnchor = remember(searchOpen) {
        librarySearchAnchor(searchOpen, wasOpen, lastFocused) {
            if (isGrid) gridState.layoutInfo.visibleItemsInfo.map { it.index }
            else listState.layoutInfo.visibleItemsInfo.map { it.index }
        }
    }
    LaunchedEffect(searchOpen) {
        if (!searchable) return@LaunchedEffect
        if (searchOpen && !wasOpen) {
            if (openingAnchor != null) preSearchFocus = openingAnchor
            folderDeck = true
        } else if (!searchOpen && wasOpen) {
            if (text.isNotEmpty()) editFolder("")
            folderDeck = false
            requestListFocus(preSearchFocus)
        }
        wasOpen = searchOpen
    }
    // Saved state and ViewModel can disagree after process death or a pane switch: the text
    // survives and the term does not, or the other way round. The field is the truth while it is
    // shown, and no term may run without a field that shows it.
    LaunchedEffect(Unit) {
        if (!searchable) return@LaunchedEffect
        if (searchOpen) { if (text != state.searchTerm) vm.setSearchTerm(text) }
        else if (state.searchTerm.isNotEmpty()) { text = ""; vm.setSearchTerm("") }
    }
    // A changed result set starts at the top. Ignore the transient empty term while a saved
    // query is being restored after process death or navigation back to the two-pane library.
    var previousQuery by rememberSaveable { mutableStateOf(appliedTerm) }
    LaunchedEffect(appliedTerm) {
        if (previousQuery != appliedTerm && (typing || appliedTerm.isNotEmpty())) {
            val resetBoth = newGlobalResults(globalSearch, previousQuery, appliedTerm)
            previousQuery = appliedTerm
            if (appliedTerm.isNotEmpty()) lastFocused = 0
            if (resetBoth) {
                cancelRecoveryFocus()
                pendingFocusIndex = -1
                if (pendingFocus != null) pendingFocus = 0
                // The deck temporarily uses a list. A later view switch must not
                // resurrect an offset that belonged to a different result set.
                gridState.requestScrollToItem(0)
                listState.requestScrollToItem(0)
            } else if (typing) listState.scrollToItem(0)
            else if (resultsShown && pendingFocus == null) {
                if (isGrid) gridState.scrollToItem(0) else listState.scrollToItem(0)
            }
        }
    }

    // First page failed for connectivity reasons: fall back to the local cache when possible.
    LaunchedEffect(refresh) {
        val err = (refresh as? LoadState.Error)?.error?.let { ApiException.from(it) } ?: return@LaunchedEffect
        if (err.kind == ApiErrorKind.OFFLINE || err.kind == ApiErrorKind.TIMEOUT) vm.tryOffline()
    }

    var stroke by remember(typing) { mutableIntStateOf(0) }
    Column(modifier) {
        // The library's own offline mode swaps the pager to the Room cache, so it needs a way out
        // even more than the Platforms banner does.
        OfflineBanner(visible = state.offline, onRetry = { vm.retryOnline(); items.refresh() })
        NetrunnerPane(searchable && searchOpen && typing, stroke, minimum = 70.dp) { aside ->
            if (searchable && searchOpen) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = layout.padding, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    QueryLine(
                        text = text, open = typing, focus = fieldFr, small = layout.isShort,
                        openField = { folderDeck = true },
                        clear = {
                            editFolder("")
                            if (!typing) requestListFocus(preSearchFocus)
                        },
                        caption = searchPlaceholder,
                        modifier = Modifier.weight(1f),
                    )
                    if (typing && RommTheme.isPopo && !aside) {
                        PopoNetrunner(Modifier.size(if (layout.isShort) 36.dp else 64.dp), interactive = true, stroke = stroke)
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    // Keep the message legible on a short screen. Retry normally grabs gamepad
                    // focus, so only expose it when the keyboard has yielded the controls.
                    typing && items.itemCount == 0 && refresh !is LoadState.Loading -> {
                        val message = when {
                            refresh is LoadState.Error -> ApiException.from(refresh.error).userMessage(context)
                            resultsShown -> stringResource(R.string.search_no_results, appliedTerm)
                            else -> emptyMessage ?: stringResource(R.string.library_empty)
                        }
                        Text(
                            message, modifier = Modifier.align(Alignment.Center).padding(horizontal = layout.padding),
                            style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    refresh is LoadState.Error && items.itemCount == 0 -> {
                        val err = ApiException.from(refresh.error)
                        ErrorState(message = err.userMessage(context), onRetry = { vm.retryOnline(); items.retry() })
                    }
                    refresh is LoadState.NotLoading && items.itemCount == 0 -> {
                        EmptyState(
                            icon = Icons.Rounded.SearchOff,
                            title = if (resultsShown) stringResource(R.string.search_no_results, appliedTerm) else emptyMessage ?: stringResource(R.string.library_empty),
                            // Offline the search only sees the pages ever cached: say so rather than
                            // claim the game does not exist.
                            subtitle = if (resultsShown && state.offline) stringResource(R.string.search_no_results_offline) else null,
                        )
                    }
                    else -> Row(Modifier.fillMaxSize()) {
                        val failed = items.loadState.let { it.refresh is LoadState.Error ||
                            it.append is LoadState.Error || it.prepend is LoadState.Error }
                        val touch = if (failed && !typing && !state.offline) {
                            Modifier.libraryTouchRetry(isGrid, appliedTerm, ::failedTouchEdge) {
                                // The finger has chosen this viewport. A failed letter
                                // must not pull it back after the new page arrives.
                                cancelRecoveryFocus()
                                items.retry()
                            }
                        } else Modifier
                        BoxWithConstraints(Modifier.weight(1f).fillMaxSize().then(touch).onPreviewKeyEvent { key ->
                            val event = key.nativeKeyEvent
                            if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                                when (event.keyCode) {
                                    android.view.KeyEvent.KEYCODE_DPAD_UP -> retryPadMove(false, event.repeatCount != 0)
                                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> retryPadMove(true, event.repeatCount != 0)
                                    android.view.KeyEvent.KEYCODE_DPAD_LEFT,
                                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> horizontalMove()
                                }
                            }
                            false // Leave keyboard navigation entirely to the grid and list.
                        }) {
                            // This viewport is already net of the actor, toolbar, index and pad hints.
                            // Preserve the cover aspect ratio and allow two title lines at the user's text size.
                            val fitList = RommTheme.isPopo && !isGrid && layout.fontScale <= 1.05f
                            val fitRow = RommTheme.isPopo && isGrid
                            val verticalInset = if (fitRow && maxHeight < 195.dp) 4.dp else layout.padding
                            val maxArt = if (fitRow) {
                                val label = (34 * layout.fontScale.coerceAtLeast(1f)).dp
                                ((maxHeight - verticalInset*2 - label - 14.dp)*COVER_RATIO).coerceAtLeast(32.dp)
                            } else androidx.compose.ui.unit.Dp.Infinity
                            val defaultCount = (maxWidth / layout.coverMinCell).toInt().coerceIn(2, layout.maxColumns)
                            val columns = if (!fitRow) defaultCount else {
                                val usefulWidth = maxWidth - layout.padding*2 + layout.gap
                                val target = (maxArt + 16.dp).coerceAtLeast(84.dp) + layout.gap
                                kotlin.math.ceil(usefulWidth / target).toInt().coerceIn(defaultCount, layout.maxColumns)
                            }
                            // Cells wider than a thumbnail get the full-resolution cover.
                            val largeCovers = remember(maxWidth, columns) { maxWidth / columns >= 110.dp }
                            LaunchedEffect(columns, items.itemCount) {
                                gridColumns = columns
                                gridFocus.columns = columns
                                gridFocus.itemCount = items.itemCount
                            }
                            if (isGrid) {
                                CompositionLocalProvider(LocalBringIntoViewSpec provides GridBringIntoViewSpec) {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(columns),
                                    state = gridState,
                                    contentPadding = PaddingValues(horizontal = layout.padding, vertical = verticalInset),
                                    horizontalArrangement = Arrangement.spacedBy(layout.gap),
                                    verticalArrangement = Arrangement.spacedBy(layout.gap),
                                    modifier = Modifier.fillMaxSize().focusRequester(containerFr).focusGroup()
                                        .gridDpadNavigation(gridFocus).rightStickScroll(gridState),
                                ) {
                                    items(count = items.itemCount, key = items.itemKey { it.id }, contentType = { "rom" }) { index ->
                                        val rom = items.peek(index)
                                        if (rom == null) {
                                            GameCardSkeleton()
                                        } else {
                                            GameCard(
                                                rom = rom,
                                                status = statusOf(rom, presence, progress),
                                                showPlatform = showPlatform,
                                                platformIconUrl = if (showPlatform) vm.platformIconUrl(rom.platformSlug) else null,
                                                modifier = Modifier.gridFocusItem(index, gridFocus),
                                                largeCover = largeCovers,
                                                maxArtWidth = maxArt,
                                                onFocused = { onGameFocused(index) },
                                                selecting = selecting,
                                                selected = picked.containsKey(rom.id),
                                                onClick = {
                                                    if (selecting) {
                                                        if (picked.remove(rom.id) == null) picked[rom.id] = rom
                                                    } else {
                                                        if (globalSearch || searchOpen) lastFocused = index
                                                        onOpenGame(rom.id)
                                                    }
                                                },
                                                onLongClick = { if (installed) selecting = true },
                                            )
                                        }
                                    }
                                }
                                }
                            } else {
                                // Fit whole rows under the actor without changing the text size.
                                // The four dp top inset and rounding need a few spare pixels.
                                val room = (maxHeight - 7.dp).coerceAtLeast(48.dp)
                                val visibleRows = (room / 48.dp).toInt().coerceAtLeast(1)
                                val rowHeight = when {
                                    typing && layout.fontScale <= 1.1f -> 48.dp
                                    fitList -> (room / visibleRows).coerceIn(48.dp, layout.listRowHeight)
                                    else -> layout.listRowHeight
                                }
                                LazyColumn(
                                    state = listState,
                                    contentPadding = PaddingValues(vertical = 4.dp, horizontal = layout.padding / 2),
                                    modifier = Modifier.fillMaxSize().focusRequester(containerFr).focusGroup().focusRestorer().rightStickScroll(listState, enabled = !typing),
                                ) {
                                    items(count = items.itemCount, key = items.itemKey { it.id }, contentType = { "row" }) { index ->
                                        val rom = items.peek(index)
                                        if (rom == null) {
                                            GameRowSkeleton(rowHeight = rowHeight)
                                        } else {
                                            val fr = if (!typing && index == pendingFocusIndex) remember { FocusRequester() } else null
                                            GameRow(
                                                rom = rom,
                                                rowHeight = rowHeight,
                                                status = statusOf(rom, presence, progress),
                                                showPlatform = showPlatform,
                                                modifier = if (fr != null) Modifier.focusRequester(fr) else Modifier,
                                                selecting = selecting,
                                                selected = picked.containsKey(rom.id),
                                                onFocused = { onGameFocused(index) },
                                                onClick = {
                                                    if (selecting) {
                                                        if (picked.remove(rom.id) == null) picked[rom.id] = rom
                                                    } else {
                                                        if (globalSearch || searchOpen) lastFocused = index
                                                        onOpenGame(rom.id)
                                                    }
                                                },
                                                onLongClick = { if (installed) selecting = true },
                                            )
                                            if (fr != null) LaunchedEffect(index, fr) {
                                                repeat(5) {
                                                    if (pendingFocusIndex != index) return@LaunchedEffect
                                                    // A paging refresh can detach the old row during placement.
                                                    val focused = try { fr.requestFocus() } catch (_: IllegalStateException) { false }
                                                    if (focused) {
                                                        pendingFocusIndex = -1
                                                        return@LaunchedEffect
                                                    }
                                                    androidx.compose.runtime.withFrameNanos { }
                                                }
                                                if (pendingFocusIndex == index) pendingFocusIndex = -1
                                            }
                                        }
                                    }
                                }
                            }
                            JumpLabel(jumpLabel, Modifier.align(Alignment.Center))
                        }
                        if (railVisible) {
                            AlphabetRail(letters = letters, current = currentLetter, onJump = ::jump, onRelease = { holdHints = false })
                        }
                    }
                }
            }
        }
        if (searchable && searchOpen && folderDeck) {
            InlineDeck(text, ::editFolder, onClose = { folderDeck = false }, onStroke = { stroke = it })
        }
        if (!typing) PadBar(installed, isGrid, handleDownloadsShortcut, selecting, searchable, searchOpen, railVisible) {
            // Select opens the folder filter, or reopens its keyboard to refine the term.
            if (searchable && !selecting) {
                bind(GamepadAction.CONTEXT_MENU, R.string.hint_search) { if (searchOpen) folderDeck = true else onSearchOpen(true) }
            }
            // Installed shelf: the file is already on the card, so X could only offer to
            // overwrite it. Uninstall and download-again live in the ≡ menu, which is the one
            // place either of them belongs.
            // X has no job in a normal library: a download starts in one place only, the game's own
            // page. On the Installed shelf X opens the multi-select, and once open it IS the delete.
            if (installed) {
                if (selecting) {
                    bind(GamepadAction.DOWNLOAD, R.string.action_delete) {
                        if (picked.isEmpty()) vm.nothingSelected() else confirmBulk = true
                    }
                } else {
                    bind(GamepadAction.DOWNLOAD, R.string.action_select) { selecting = true }
                }
            }
            // A mode is a smaller world: while selecting, the bar is X and nothing else. Flipping
            // the view or re-sorting mid-selection only gave the picks somewhere to hide.
            if (!selecting) {
                bind(
                    GamepadAction.TOGGLE_VIEW,
                    if (isGrid) R.string.hint_view_list else R.string.hint_view_grid,
                ) { vm.toggleView() }
                bind(GamepadAction.FILTERS, R.string.sort_title) { onShowSort(true) }
            }
            // The queue bar sits right below and shows where R3 goes.
            if (handleDownloadsShortcut) silent(GamepadAction.OPEN_DOWNLOADS) { onOpenDownloads() }
            // L1/R1 step the alphabet, one letter with games at a time, from wherever the list
            // is; held, they keep stepping, and Paging hears about it once, on release (every
            // step goes through jump(), which keeps the hold up). Silent like the section
            // shortcuts: the rail lights the letter reached and the big label names it.
            if (railVisible && !selecting) {
                silent(GamepadAction.PREV_LETTER, repeat = true) { letters.step(anchorIndex, -1)?.let(::jump) }
                silent(GamepadAction.NEXT_LETTER, repeat = true) { letters.step(anchorIndex, +1)?.let(::jump) }
            }
        }
    }

    if (showSort) {
        SortFilterDialog(state = state, onSort = vm::setSort, onDismiss = { onShowSort(false) })
    }
    pending?.let { p ->
        FolderDialog(pending = p, onCreate = vm::confirmCreateFolder, onChoose = vm::chooseFolder, onDismiss = vm.enqueue::dismiss)
    }
    redownload?.let { request ->
        RedownloadDialog(target = request.target, onConfirm = { vm.confirmRedownload() }, onDismiss = vm.enqueue::dismissRedownload)
    }
    if (confirmBulk) {
        val count = picked.size
        RommDialog(
            onDismissRequest = { confirmBulk = false },
            title = stringResource(R.string.bulk_delete_title, count),
            confirmText = stringResource(R.string.action_delete),
            onConfirm = {
                confirmBulk = false
                val victims = picked.values.toList()
                leaveSelection()
                vm.uninstallAll(victims)
                onLeaveAfterDelete()
            },
            destructive = true,
        ) {
            Text(stringResource(R.string.bulk_delete_body), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun statusOf(rom: Rom, presence: Map<String, Set<String>>, progress: Map<Int, com.rommmobile.app.feature.downloads.engine.DownloadProgress>): ItemStatus {
    val present = presence[rom.platformSlug]?.contains(rom.nameKey) == true
    val p = progress[rom.id]
    return if (!present && p == null) ItemStatus.NONE else ItemStatus(present, p)
}
