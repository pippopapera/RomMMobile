package com.rommmobile.app

import androidx.paging.LoadState
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.cachedIn
import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.network.ApiErrorKind
import com.rommmobile.app.core.network.ApiException
import com.rommmobile.app.data.api.RomDto
import com.rommmobile.app.data.api.RomPageDto
import com.rommmobile.app.data.repo.RomPageDecision
import com.rommmobile.app.data.repo.RomPagingMemo
import com.rommmobile.app.data.repo.RomRepository.Companion.PAGE
import com.rommmobile.app.data.repo.fetchRomWindow
import com.rommmobile.app.data.repo.itemsBeforeOffset
import com.rommmobile.app.data.repo.removesLoadedRows
import com.rommmobile.app.feature.library.retryLibraryOnReturn
import com.rommmobile.app.feature.library.failedLibrarySelection
import com.rommmobile.app.feature.library.recoveryFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Test
import java.net.SocketTimeoutException

class RomAppendObservationTest {
    // Real AndroidX presenter, cached generations and retries. The synthetic PagingSource
    // mirrors the repository's keys, metadata policy and ordinary error-free HTTP 200 path.
    private class Fixture(
        val scope: TestScope,
        val initialTotal: Int? = 780,
        val rows: Int = initialTotal ?: 80,
        val reportedOnEmpty: Int? = null,
        val firstAppendSize: Int = 0,
        val forcedOffset: Int = 80,
        var persistent: Boolean = false,
        val unavailable: MutableSet<Int> = mutableSetOf(),
        val forbidden: Set<Int> = emptySet(),
        val placeholders: Boolean = true,
    ) {
        private val config = PagingConfig(PAGE, initialLoadSize = PAGE * 2, jumpThreshold = PAGE * 3, enablePlaceholders = placeholders)
        private val memo = RomPagingMemo()
        val calls = mutableListOf<String>()
        lateinit var source: PagingSource<Int, Int>
        var served = false

        private fun fetch(offset: Int, limit: Int, meta: Boolean): RomPageDto {
            if (offset in forbidden) {
                calls += "$offset/$limit HTTP 403"
                throw ApiException(ApiErrorKind.FORBIDDEN, 403)
            }
            if (offset in unavailable) {
                calls += "$offset/$limit HTTP 503"
                throw ApiException(ApiErrorKind.SERVER, 503)
            }
            val first = calls.isEmpty()
            val initialAppend = (!served || persistent) && offset == forcedOffset
            if (initialAppend) served = true
            val size = when {
                initialAppend -> firstAppendSize
                first -> minOf(limit, initialTotal ?: rows)
                else -> (rows - offset).coerceIn(0, limit)
            }
            val total = when {
                initialAppend -> reportedOnEmpty
                first -> initialTotal
                meta && initialTotal != null -> rows
                else -> null
            }
            calls += "$offset/$limit meta=$meta count=$size total=$total"
            return RomPageDto(List(size) { RomDto(id = offset + it + 1) }, total, limit, offset)
        }

        private val flow = Pager(config) {
            object : PagingSource<Int, Int>() {
                private val generation = memo.beginGeneration()
                override val jumpingSupported = true
                override fun getRefreshKey(state: PagingState<Int, Int>): Int? {
                    val anchor = state.anchorPosition ?: return null
                    val start = (anchor - state.config.initialLoadSize / 2).coerceAtLeast(0)
                    return start - start % PAGE
                }
                override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Int> {
                    val raw = params.key ?: 0
                    val offset = raw.coerceAtLeast(0)
                    val limit = (params.loadSize + minOf(raw, 0)).coerceAtLeast(1)
                    val page = try {
                        fetchRomWindow(
                            offset, limit, prepend = params is LoadParams.Prepend<*>, knownTotal = memo.total,
                            withMeta = offset == 0 || memo.total == null, canRetry = params.key != null,
                        ) { start, size, meta ->
                            yield()
                            fetch(start, size, meta)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        return LoadResult.Error(memo.pageError(generation, e, populated = params.key != null))
                    }
                    if (page == null || page.removesLoadedRows(offset, params is LoadParams.Append<*>)) {
                        return if (memo.reject(generation) == RomPageDecision.RELOAD) LoadResult.Invalid()
                        else LoadResult.Error(ApiException(ApiErrorKind.PARSE))
                    }
                    check(memo.register(generation, offset, page) == RomPageDecision.ACCEPT)
                    page.total?.let { memo.total = it }
                    val total = memo.total
                    val items = page.items.map { it.id }
                    val before = page.itemsBeforeOffset(offset)
                    return LoadResult.Page(
                        data = items,
                        prevKey = if (before == 0) null else before - PAGE,
                        nextKey = if (items.isEmpty() || (total != null && offset + items.size >= total)) null else offset + items.size,
                        itemsBefore = before,
                        itemsAfter = if (total != null) (total - offset - items.size).coerceAtLeast(0) else LoadResult.Page.COUNT_UNDEFINED,
                    )
                }
            }.also { source = it }
        }.flow.cachedIn(scope.backgroundScope)

        private val dispatcher = StandardTestDispatcher(scope.testScheduler)
        private var collection: Job? = null
        lateinit var presenter: PagingDataPresenter<Int>
        fun attach() {
            collection?.cancel()
            scope.runCurrent()
            val next = object : PagingDataPresenter<Int>(mainContext = dispatcher) {
                override suspend fun presentPagingDataEvent(event: PagingDataEvent<Int>) = Unit
            }
            presenter = next
            collection = scope.backgroundScope.launch(dispatcher) {
                flow.collectLatest { next.collectFrom(it) }
            }
            scope.runCurrent()
        }
        fun hint(position: Int) {
            presenter[position]
            scope.runCurrent()
        }
        fun select(index: Int, allowBoundary: Boolean = false): Boolean {
            val load = presenter.loadStateFlow.value!!
            if (failedLibrarySelection(load, presenter.snapshot(), index, allowBoundary) == null) return false
            presenter.retry()
            scope.runCurrent()
            return true
        }
        fun show(label: String) {
            val slot = if (presenter.size > 90) presenter.peek(90) else "-"
            val load = presenter.loadStateFlow.value!!
            println("$label size=${presenter.size} @90=$slot append=${load.append} returnRetry=${onReturn()} calls=$calls")
        }
        fun onReturn(): Boolean {
            val load = presenter.loadStateFlow.value!!
            return retryLibraryOnReturn(load.refresh, load.prepend, load.append, presenter.size > 0)
        }
        fun resume() {
            if (onReturn()) presenter.retry()
            scope.runCurrent()
        }
        init {
            attach()
            if (forcedOffset == 80) hint(75)
        }
    }

    @Test fun noNewCountAndRealRowsBeyondTheEdge() = runTest {
        val bank = Fixture(this)
        bank.show("just empty")
        assertThat(bank.presenter.size).isEqualTo(780)
        assertThat(bank.presenter.peek(90)).isEqualTo(91)
        assertThat(bank.presenter.loadStateFlow.value!!.append).isEqualTo(LoadState.NotLoading(false))
        assertThat(bank.onReturn()).isFalse()
        assertThat(bank.calls).hasSize(3)
        assertThat(bank.calls.last()).isEqualTo("80/40 meta=true count=40 total=780")
        val old = bank.calls.toList()
        bank.presenter.retry()
        runCurrent()
        bank.show("near hints + forced retry")
        assertThat(bank.calls).isEqualTo(old)
        bank.attach()
        bank.hint(90)
        bank.show("after cached re-entry")
        assertThat(bank.onReturn()).isFalse()
        assertThat(bank.presenter.peek(90)).isEqualTo(91)
    }

    @Test fun freshContradictoryCount() = runTest {
        val bank = Fixture(this, reportedOnEmpty = 780)
        bank.hint(90)
        bank.show("same total again")
        assertThat(bank.presenter.size).isEqualTo(780)
        assertThat(bank.presenter.peek(90)).isEqualTo(91)
        assertThat(bank.onReturn()).isFalse()
    }

    @Test fun wholeShortTailIsAccessible() = runTest {
        val bank = Fixture(this, initialTotal = 145)
        for (index in 80 until 145) bank.hint(index)
        bank.show("every remaining slot")
        assertThat(bank.calls).hasSize(4)
        for (index in 80 until 145) assertThat(bank.presenter.peek(index)).isEqualTo(index + 1)
    }

    @Test fun distantJumpAndBack() = runTest {
        val bank = Fixture(this)
        bank.hint(690)
        bank.show("after jump +610")
        assertThat(bank.presenter.peek(690)).isEqualTo(691)
        bank.hint(90)
        bank.show("jump back")
        assertThat(bank.presenter.peek(90)).isEqualTo(91)
    }

    @Test fun replacingTheSourceAtTheSamePosition() = runTest {
        val bank = Fixture(this)
        bank.hint(90)
        bank.source.invalidate()
        runCurrent()
        bank.show("explicit source invalidation")
        assertThat(bank.presenter.peek(90)).isEqualTo(91)
    }

    @Test fun actualEndWithoutAnyCount() = runTest {
        val bank = Fixture(this, initialTotal = null)
        bank.show("unknown count at end")
        assertThat(bank.presenter.size).isEqualTo(80)
        assertThat(bank.calls).hasSize(2)
    }

    @Test fun catalogShrankAndTheServerReportedIt() = runTest {
        val bank = Fixture(this, rows = 80, reportedOnEmpty = 80)
        bank.show("shrink with count")
        assertThat(bank.presenter.size).isEqualTo(80)
        assertThat(bank.calls).hasSize(2)
    }

    @Test fun catalogShrankButTheServerOmittedTheCount() = runTest {
        val bank = Fixture(this, rows = 80)
        bank.show("shrink without count")
        assertThat(bank.presenter.size).isEqualTo(80)
        assertThat(bank.calls).hasSize(3)
    }

    @Test fun aNonEmptyShortPageKeepsTheNextKey() = runTest {
        val bank = Fixture(this, firstAppendSize = 20)
        bank.hint(100)
        bank.show("twenty rows returned instead of forty")
        assertThat(bank.presenter.peek(100)).isEqualTo(101)
        assertThat(bank.presenter.size).isEqualTo(780)
    }

    @Test fun emptyInitialPageWithCount() = runTest {
        val bank = Fixture(this, reportedOnEmpty = 145, initialTotal = 145, forcedOffset = 0)
        bank.show("first page empty")
        bank.hint(0)
        bank.hint(75)
        bank.presenter.retry()
        runCurrent()
        bank.show("first page retry")
        assertThat(bank.presenter.peek(0)).isEqualTo(1)
    }

    @Test fun emptyJumpRefresh() = runTest {
        val bank = Fixture(this, forcedOffset = 640)
        bank.hint(690)
        bank.show("jump to empty refresh")
        bank.hint(690)
        bank.presenter.retry()
        runCurrent()
        bank.show("jump to empty refresh retry")
        assertThat(bank.presenter.peek(690)).isEqualTo(691)
    }

    @Test fun jumpAfterRealShrink() = runTest {
        val bank = Fixture(this, forcedOffset = 640, reportedOnEmpty = 100, rows = 100)
        bank.hint(690)
        bank.show("jump after shrink to 100")
        assertThat(bank.presenter.size).isEqualTo(100)
        bank.hint(99)
        bank.show("load final game after shrink")
        assertThat(bank.presenter.peek(99)).isEqualTo(100)
    }

    @Test fun totallyEmptyCatalog() = runTest {
        val bank = Fixture(this, forcedOffset = 0, initialTotal = 0, reportedOnEmpty = 0)
        bank.show("true zero")
        assertThat(bank.presenter.size).isEqualTo(0)
    }

    @Test fun evenThePreviousPageIsNoLongerValidAfterALargeShrink() = runTest {
        val bank = Fixture(this, rows = 45)
        bank.show("append after shrink to 45")
        assertThat(bank.presenter.size).isEqualTo(45)
        assertThat(bank.presenter.peek(44)).isEqualTo(45)
    }

    @Test fun persistentEmptyGetsAnErrorAndNoLoop() = runTest {
        val bank = Fixture(this, persistent = true)
        bank.show("persistent response")
        for (index in 80..110) bank.hint(index)
        assertThat(bank.calls).hasSize(3)
        assertThat(bank.presenter.loadStateFlow.value!!.append).isInstanceOf(LoadState.Error::class.java)
        assertThat(bank.onReturn()).isTrue()
        bank.persistent = false
        bank.resume()
        assertThat(bank.presenter.peek(90)).isEqualTo(91)
    }

    @Test fun persistentEmptyInitialPageOffersExplicitRetry() = runTest {
        val bank = Fixture(this, forcedOffset = 0, persistent = true, reportedOnEmpty = 780)
        bank.show("persistent initial response")
        assertThat(bank.calls).hasSize(2)
        assertThat(bank.presenter.loadStateFlow.value!!.refresh).isInstanceOf(LoadState.Error::class.java)
        assertThat(bank.onReturn()).isFalse()
        bank.persistent = false
        bank.presenter.retry()
        runCurrent()
        assertThat(bank.presenter.peek(0)).isEqualTo(1)
    }

    @Test fun anOrdinaryTransportRetryAndAnEmptyRecheckCannotAccumulate() = runTest {
        var calls = 0
        val error = runCatching {
            fetchRomWindow(80, 40, false, false, true, knownTotal = 780) { _, _, _ ->
                if (++calls == 1) throw SocketTimeoutException()
                RomPageDto()
            }
        }.exceptionOrNull()
        assertThat(calls).isEqualTo(2)
        val memo = RomPagingMemo()
        assertThat(memo.pageError(memo.beginGeneration(), error!!, true).kind).isEqualTo(ApiErrorKind.PARSE)
    }

    @Test fun cancellationOfACountCheckNeverAdmitsTheEmptyPage() = runTest {
        var calls = 0
        val error = runCatching {
            fetchRomWindow(80, 40, false, false, true, knownTotal = 780) { _, _, meta ->
                calls++
                if (meta) throw CancellationException()
                RomPageDto()
            }
        }.exceptionOrNull()
        assertThat(calls).isEqualTo(2)
        assertThat(error).isInstanceOf(CancellationException::class.java)
    }

    @Test fun aRecheckCannotSubstituteTheWrongOffset() = runTest {
        var calls = 0
        val error = runCatching {
            fetchRomWindow(80, 40, false, false, true, knownTotal = 780) { _, _, meta ->
                calls++
                if (meta) RomPageDto(items = listOf(RomDto(id = 100)), offset = 99) else RomPageDto()
            }
        }.exceptionOrNull()
        assertThat(calls).isEqualTo(2)
        assertThat(error).isInstanceOf(ApiException::class.java)
    }

    @Test fun repeatedResumesDoNotRepeatAnUnrecoverableEmptyEdgeForever() = runTest {
        val bank = Fixture(this, persistent = true)
        assertThat(bank.onReturn()).isTrue()
        bank.resume()
        bank.show("persistent after one return")
        assertThat(bank.calls).hasSize(5)
        assertThat(bank.onReturn()).isFalse()
        repeat(5) {
            bank.attach()
            bank.resume()
        }
        bank.show("persistent after five more returns")
        assertThat(bank.calls).hasSize(5)
    }

    @Test fun emptyJumpCanRecoverOnReturnWithoutEnteringOfflineMode() = runTest {
        val bank = Fixture(this, forcedOffset = 640, persistent = true)
        bank.hint(690)
        val failure = bank.presenter.loadStateFlow.value!!.refresh as LoadState.Error
        assertThat(ApiException.from(failure.error).kind).isEqualTo(ApiErrorKind.PARSE)
        assertThat(bank.onReturn()).isTrue()
        bank.persistent = false
        bank.resume()
        assertThat(bank.presenter.peek(690)).isEqualTo(691)
    }

    @Test fun jumpToTheNewEndOfTheCatalogStartsWithTheLastRealPage() = runTest {
        val bank = Fixture(this, forcedOffset = 640, rows = 640, reportedOnEmpty = 640)
        bank.hint(690)
        assertThat(bank.presenter.size).isEqualTo(640)
        bank.hint(639)
        assertThat(bank.presenter.peek(639)).isEqualTo(640)
    }

    @Test fun jumpAfterAllRowsHaveBeenRemovedClearsTheOldPlaceholders() = runTest {
        val bank = Fixture(this, forcedOffset = 640, rows = 0, reportedOnEmpty = 0)
        bank.hint(690)
        bank.show("jump to an emptied catalog")
        assertThat(bank.presenter.size).isEqualTo(0)
    }

    @Test fun anEmptyAppendAfterFullRemovalInvalidatesOnce() = runTest {
        val bank = Fixture(this, rows = 0)
        bank.show("append after full removal")
        assertThat(bank.presenter.size).isEqualTo(0)
        assertThat(bank.calls).hasSize(4)
    }

    @Test fun repeatedHintAtAnErroredAppendAfterEmptyResponses() = runTest {
        val bank = Fixture(this, initialTotal = 145, persistent = true)
        bank.persistent = false
        repeat(3) { bank.hint(80); bank.hint(85) }
        bank.show("same letter after 2 empty responses")
        assertThat(bank.presenter.peek(80)).isNull()
        assertThat(bank.select(80)).isTrue()
        bank.show("explicit append retry")
        assertThat(bank.presenter.peek(80)).isEqualTo(81)
    }

    @Test fun repeatedHintAtAnErroredJumpAfterEmptyResponses() = runTest {
        val bank = Fixture(this, forcedOffset = 640, persistent = true)
        bank.hint(690)
        bank.persistent = false
        repeat(3) { bank.hint(690) }
        bank.show("same X after 2 empty responses")
        assertThat(bank.presenter.peek(690)).isNull()
        assertThat(bank.select(690)).isTrue()
        assertThat(bank.presenter.peek(690)).isEqualTo(691)
    }

    @Test fun repeatedHintAtAnErroredPageAfter503() = runTest {
        for ((offset, target) in listOf(80 to 80, 640 to 690, 600 to 630)) {
            val bank = Fixture(this, initialTotal = if (offset == 80) 145 else 780,
                forcedOffset = -1, unavailable = mutableSetOf(offset))
            if (offset != 80) bank.hint(690)
            bank.hint(target)
            advanceTimeBy(1100)
            runCurrent()
            bank.unavailable.clear()
            repeat(3) { bank.hint(target) }
            bank.show("target $target after 2 HTTP 503")
            assertThat(bank.presenter.peek(target)).isNull()
            assertThat(bank.select(target)).isTrue()
            bank.show("explicit retry target $target")
            assertThat(bank.presenter.peek(target)).isEqualTo(target + 1)
        }
    }

    @Test fun androidXRetriesBothFailedDirectionsWithOneCall() = runTest {
        val bank = Fixture(this, forcedOffset = -1, unavailable = mutableSetOf(600, 720))
        bank.hint(690)
        bank.hint(719)
        bank.hint(640)
        advanceTimeBy(1100)
        runCurrent()
        bank.show("both sides in error")
        assertThat(bank.presenter.loadStateFlow.value!!.prepend).isInstanceOf(LoadState.Error::class.java)
        assertThat(bank.presenter.loadStateFlow.value!!.append).isInstanceOf(LoadState.Error::class.java)
        bank.unavailable.clear()
        assertThat(bank.select(639)).isTrue()
        bank.show("after retrying both edges")
        assertThat(bank.presenter.peek(639)).isEqualTo(640)
        assertThat(bank.presenter.peek(720)).isEqualTo(721)
    }

    @Test fun aPermanentFailureOnTheOtherSideMustNeverBeRetried() = runTest {
        val bank = Fixture(this, forcedOffset = -1, unavailable = mutableSetOf(600), forbidden = setOf(720))
        bank.hint(690)
        bank.hint(719)
        bank.hint(640)
        advanceTimeBy(1100)
        runCurrent()
        val old = bank.calls.toList()
        assertThat(bank.presenter.loadStateFlow.value!!.prepend).isInstanceOf(LoadState.Error::class.java)
        assertThat(bank.presenter.loadStateFlow.value!!.append).isInstanceOf(LoadState.Error::class.java)
        assertThat(bank.select(639)).isFalse()
        assertThat(bank.select(720)).isFalse()
        assertThat(bank.calls).isEqualTo(old)
    }

    @Test fun loadedRowsTheOppositeSideAndRepeatedHintsAreNotRetries() = runTest {
        val bank = Fixture(this, forcedOffset = -1, unavailable = mutableSetOf(600))
        bank.hint(690)
        bank.hint(640)
        advanceTimeBy(1100)
        runCurrent()
        val old = bank.calls.toList()
        for (index in listOf(640, 690, 720, -1, 780)) assertThat(bank.select(index)).isFalse()
        repeat(5) { bank.hint(630) }
        assertThat(bank.calls).isEqualTo(old)
    }

    @Test fun explicitRetryAfterResumeExhaustionDoesNotRestartAutomaticRetries() = runTest {
        val bank = Fixture(this, persistent = true)
        bank.resume()
        assertThat(bank.onReturn()).isFalse()
        assertThat(bank.select(80)).isTrue()
        assertThat(bank.onReturn()).isFalse()
        assertThat(bank.calls).hasSize(7)
        repeat(5) { bank.resume(); bank.hint(81) }
        assertThat(bank.calls).hasSize(7)
        bank.persistent = false
        assertThat(bank.select(80)).isTrue()
        assertThat(bank.presenter.peek(80)).isEqualTo(81)
        assertThat(bank.select(80)).isFalse()
    }

    @Test fun aFilterWithoutPlaceholdersCanRetryOnlyByMovingAcrossTheBoundary() = runTest {
        val bank = Fixture(this, initialTotal = 145, placeholders = false, persistent = true)
        assertThat(bank.presenter.size).isEqualTo(80)
        assertThat(bank.select(79, allowBoundary = true)).isFalse()
        assertThat(bank.select(80)).isFalse()
        assertThat(bank.select(81, allowBoundary = true)).isFalse()
        bank.persistent = false
        assertThat(bank.select(80, allowBoundary = true)).isTrue()
        assertThat(bank.presenter.peek(80)).isEqualTo(81)
    }

    @Test fun aLoadingOrInitiallyEmptyScreenDoesNotRetryOnAnIndex() = runTest {
        val initial = Fixture(this, forcedOffset = 0, persistent = true, reportedOnEmpty = 780)
        assertThat(initial.presenter.size).isEqualTo(0)
        assertThat(initial.select(0, allowBoundary = true)).isFalse()
        val loading = Fixture(this, forcedOffset = -1, unavailable = mutableSetOf(640))
        loading.hint(690)
        assertThat(loading.presenter.loadStateFlow.value!!.refresh).isEqualTo(LoadState.Loading)
        assertThat(loading.select(690)).isFalse()
    }

    @Test fun anEmptyPrependGetsOneRebuildBeforeAnySelectionRetry() = runTest {
        val bank = Fixture(this, forcedOffset = 600, persistent = true, reportedOnEmpty = 780)
        bank.hint(690)
        bank.hint(640)
        bank.show("empty prepend around 640")
        bank.persistent = false
        if (bank.presenter.peek(630) == null) {
            assertThat(bank.select(630)).isTrue()
        }
        assertThat(bank.presenter.peek(630)).isEqualTo(631)
    }

    @Test fun movingOutOfTheGridNeverRetriesAFailedRefreshOrASideWithPlaceholders() = runTest {
        val bank = Fixture(this, forcedOffset = 640, persistent = true)
        bank.hint(690)
        val old = bank.calls.toList()
        assertThat(bank.select(-1, allowBoundary = true)).isFalse()
        assertThat(bank.select(780, allowBoundary = true)).isFalse()
        assertThat(bank.calls).isEqualTo(old)
        val append = Fixture(this, initialTotal = 145, persistent = true)
        assertThat(append.select(-1, allowBoundary = true)).isFalse()
        assertThat(append.select(145, allowBoundary = true)).isFalse()
        assertThat(append.select(144, allowBoundary = true)).isTrue()
    }

    @Test fun movingBackBeforeTheRetryLandsCancelsTheDeferredTarget() = runTest {
        val bank = Fixture(this, initialTotal = 145, persistent = true)
        val rows = bank.presenter.snapshot()
        fun pending(index: Int) = recoveryFocus(index, rows.size) { rows[it] != null }
        assertThat(pending(80)).isEqualTo(80)
        assertThat(pending(76)).isNull()
        assertThat(pending(77)).isNull()
        assertThat(pending(-1)).isNull()
        assertThat(pending(145)).isNull()
    }

    @Test fun aHeldDirectionChangesTheTargetWithoutIssuingAdditionalRequests() = runTest {
        val bank = Fixture(this, initialTotal = 145, persistent = true)
        val old = bank.calls.toList()
        val rows = bank.presenter.snapshot()
        for (next in listOf(83, 87, 91, 95, 99)) {
            assertThat(recoveryFocus(next, rows.size) { rows[it] != null }).isEqualTo(next)
        }
        assertThat(bank.calls).isEqualTo(old)
    }
}
