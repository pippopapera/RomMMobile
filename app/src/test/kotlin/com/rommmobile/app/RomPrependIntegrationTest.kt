package com.rommmobile.app

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.data.api.RomDto
import com.rommmobile.app.data.api.RomPageDto
import com.rommmobile.app.data.repo.RomPageDecision
import com.rommmobile.app.data.repo.RomPagingMemo
import com.rommmobile.app.data.repo.RomRepository.Companion.PAGE
import com.rommmobile.app.data.repo.fetchRomWindow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Test

class RomPrependIntegrationTest {
    // Keep AndroidX's real insertion, placeholder and jump handling. Only the data source
    // is synthetic, mirroring the production offset, load size and key arithmetic.
    @Test fun shorterPrependPreservesThePositionsOfLoadedGames() = runTest {
        val total = 780
        val config = PagingConfig(PAGE, initialLoadSize = PAGE * 2, jumpThreshold = PAGE * 3)
        val calls = mutableListOf<Pair<Int, Int>>()
        val memo = RomPagingMemo()
        fun fetch(offset: Int, limit: Int): RomPageDto {
            calls += offset to limit
            val n = when (offset) {
                600 -> 20
                in 560..599 -> minOf(10, limit)
                else -> limit
            }
            val items = (offset until minOf(offset + n, total)).map { RomDto(id = it + 1) }
            return RomPageDto(items = items, total = total, offset = offset, limit = limit)
        }
        val pager = Pager(config) {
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
                    val page = checkNotNull(fetchRomWindow(
                        offset, limit, prepend = params is LoadParams.Prepend<*>,
                        withMeta = offset == 0, canRetry = params.key != null,
                    ) { start, size, _ ->
                        yield()
                        fetch(start, size)
                    })
                    check(memo.register(generation, offset, page) == RomPageDecision.ACCEPT)
                    val items = page.items.map { it.id }
                    return LoadResult.Page(
                        data = items,
                        prevKey = if (offset == 0) null else offset - PAGE,
                        nextKey = if (items.isEmpty() || offset + items.size >= total) null else offset + items.size,
                        itemsBefore = offset,
                        itemsAfter = (total - offset - items.size).coerceAtLeast(0),
                    )
                }
            }
        }
        val dispatcher = StandardTestDispatcher(testScheduler)
        val presenter = object : PagingDataPresenter<Int>(mainContext = dispatcher) {
            override suspend fun presentPagingDataEvent(event: PagingDataEvent<Int>) = Unit
        }
        backgroundScope.launch(dispatcher) {
            pager.flow.collectLatest { presenter.collectFrom(it) }
        }
        runCurrent()
        assertThat(presenter.size).isEqualTo(total)
        assertThat(presenter[690]).isNull()
        runCurrent()
        assertThat(presenter[640]).isEqualTo(641)
        runCurrent()
        println("calls=$calls size=${presenter.size} @620=${presenter.peek(620)} @690=${presenter.peek(690)}")
        assertThat(calls).contains(600 to 40)
        assertThat(calls).contains(620 to 20)
        assertThat(presenter.size).isEqualTo(total)
        assertThat(presenter.peek(620)).isEqualTo(621)
        assertThat(presenter.peek(690)).isEqualTo(691)
        assertThat(presenter[600]).isEqualTo(601)
        runCurrent()
        println("two shortened windows: calls=$calls size=${presenter.size}")
        assertThat(calls).containsAtLeast(560 to 40, 570 to 30, 580 to 20, 590 to 10).inOrder()
        assertThat(presenter.size).isEqualTo(total)
        for (index in 560..719) assertThat(presenter.peek(index)).isEqualTo(index + 1)
    }
}
