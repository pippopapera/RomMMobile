package com.rommmobile.app

import androidx.paging.LoadState
import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.network.ApiErrorKind
import com.rommmobile.app.core.network.ApiException
import com.rommmobile.app.data.api.RomDto
import com.rommmobile.app.data.api.RomPageDto
import com.rommmobile.app.data.repo.RomPageDecision.ACCEPT
import com.rommmobile.app.data.repo.RomPageDecision.ERROR
import com.rommmobile.app.data.repo.RomPageDecision.RELOAD
import com.rommmobile.app.data.repo.RomPagingMemo
import com.rommmobile.app.data.repo.fetchRomPage
import com.rommmobile.app.feature.library.retryLibraryOnReturn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.net.SocketTimeoutException

@OptIn(ExperimentalCoroutinesApi::class)
class RomPagingTest {
    private val memo = RomPagingMemo()
    private val initial = memo.beginGeneration()
    private val idle = LoadState.NotLoading(false)
    private val unavailable = ApiException(ApiErrorKind.SERVER, 503)

    private fun page(ids: Iterable<Int>) = RomPageDto(items = ids.map { RomDto(id = it) })

    @Test fun insertBeforeTheFirstPageRestartsWithFreshCountAndNoDuplicateKeys() {
        memo.total = 240
        memo.metaSent = true
        assertThat(memo.register(initial, 0, page(1..80))).isEqualTo(ACCEPT)
        // A title was inserted before id 1. Offset 80 now points to the last visible id.
        assertThat(memo.register(initial, 80, page(80..119))).isEqualTo(RELOAD)
        assertThat(memo.total).isNull()
        assertThat(memo.metaSent).isFalse()
        val refreshed = memo.beginGeneration()
        // Refresh around the viewport rather than forcing a jump to position zero.
        assertThat(memo.register(refreshed, 40, page(40..119))).isEqualTo(ACCEPT)
        assertThat(memo.register(refreshed, 0, page(0..39))).isEqualTo(ACCEPT)
        assertThat(memo.register(refreshed, 120, page(120..159))).isEqualTo(ACCEPT)
    }

    @Test fun aPrependOverlappingTheVisibleWindowAlsoRestarts() {
        assertThat(memo.register(initial, 80, page(81..160))).isEqualTo(ACCEPT)
        assertThat(memo.register(initial, 40, page(42..81))).isEqualTo(RELOAD)
    }

    @Test fun permanentDuplicateOnRefreshCanInvalidateOnlyOnce() {
        val duplicate = page(listOf(10, 11, 12, 11))
        assertThat(memo.register(initial, 0, duplicate)).isEqualTo(RELOAD)
        repeat(5) {
            val generation = memo.beginGeneration()
            assertThat(memo.register(generation, 0, duplicate)).isEqualTo(ERROR)
            // A rejected page must not reserve positions or ids against a corrected retry.
            assertThat(memo.register(generation, 0, page(listOf(12, 10, 11, 13)))).isEqualTo(ACCEPT)
        }
    }

    @Test fun persistentOverlapCannotAlternateBetweenAppendAndPrependForever() {
        assertThat(memo.register(initial, 0, page(1..80))).isEqualTo(ACCEPT)
        assertThat(memo.register(initial, 80, page(80..119))).isEqualTo(RELOAD)
        val generation = memo.beginGeneration()
        assertThat(memo.register(generation, 80, page(80..119))).isEqualTo(ACCEPT)
        assertThat(memo.register(generation, 40, page(41..80))).isEqualTo(ERROR)
        assertThat(memo.register(generation, 40, page(40..79))).isEqualTo(ACCEPT)
    }

    @Test fun repeatedOffsetsAndJumpGenerationsDoNotAccumulateStaleIds() {
        memo.total = 5000
        memo.metaSent = true
        val first = page(1..80)
        repeat(3) { assertThat(memo.register(initial, 0, first)).isEqualTo(ACCEPT) }
        val jump = memo.beginGeneration()
        assertThat(memo.register(jump, 3600, first)).isEqualTo(ACCEPT)
        assertThat(memo.register(initial, 0, page(90..169))).isEqualTo(RELOAD)
        assertThat(memo.register(jump, 3680, page(90..169))).isEqualTo(ACCEPT)
        assertThat(memo.total).isEqualTo(5000)
        assertThat(memo.metaSent).isTrue()
        assertThat(memo.register(jump, 3600, page(200..279))).isEqualTo(RELOAD)
    }

    @Test fun sparseOffsetsAndIdsDoNotRequireAllocatingTheServerReportedTotal() {
        memo.total = Int.MAX_VALUE
        val items = page(listOf(1, Int.MAX_VALUE, 3))
        assertThat(memo.register(initial, Int.MAX_VALUE - 4, items)).isEqualTo(ACCEPT)
        assertThat(memo.register(initial, 0, page(emptyList()))).isEqualTo(ACCEPT)
        assertThat(memo.register(initial, 0, page(listOf(Int.MAX_VALUE)))).isEqualTo(RELOAD)
    }

    @Test fun transient503RetriesTheSameOffsetOnceAfterOneSecond() = runTest {
        var calls = 0
        val response = fetchRomPage(canRetry = true) {
            if (++calls == 1) throw unavailable
            page(81..120)
        }
        assertThat(response.items.first().id).isEqualTo(81)
        assertThat(calls).isEqualTo(2)
        assertThat(currentTime).isEqualTo(1000L)
    }

    @Test fun repeatedOfflineOr503CannotSpin() = runTest {
        for (error in listOf(unavailable, ApiException(ApiErrorKind.OFFLINE), SocketTimeoutException())) {
            var calls = 0
            val result = runCatching { fetchRomPage<Unit>(true) { calls++; throw error } }
            assertThat(result.exceptionOrNull()).isSameInstanceAs(error)
            assertThat(calls).isEqualTo(2)
        }
    }

    @Test fun refreshAuthMalformedAndCancelledRequestsNeverRetry() = runTest {
        for (error in listOf(
            unavailable, ApiException(ApiErrorKind.UNAUTHORIZED, 401), ApiException(ApiErrorKind.SERVER, 400),
            ApiException(ApiErrorKind.PARSE), ApiException(ApiErrorKind.TLS), CancellationException(),
        )) {
            var calls = 0
            val result = runCatching { fetchRomPage<Unit>(canRetry = error !== unavailable) { calls++; throw error } }
            assertThat(result.exceptionOrNull()).isSameInstanceAs(error)
            assertThat(calls).isEqualTo(1)
        }
        assertThat(currentTime).isEqualTo(0L)
    }

    @Test fun cancellationDuringBackoffNeverSendsASecondRequest() = runTest {
        var calls = 0
        val job = launch { fetchRomPage<Unit>(true) { calls++; throw unavailable } }
        runCurrent()
        job.cancelAndJoin()
        assertThat(calls).isEqualTo(1)
    }

    @Test fun returningToAVisibleListOrGridOnlyRetriesFailedTransientEdges() {
        val transient = LoadState.Error(unavailable)
        val permanent = LoadState.Error(ApiException(ApiErrorKind.FORBIDDEN, 403))
        assertThat(retryLibraryOnReturn(idle, transient, idle)).isTrue()
        assertThat(retryLibraryOnReturn(idle, idle, transient)).isTrue()
        assertThat(retryLibraryOnReturn(idle, idle, idle)).isFalse()
        assertThat(retryLibraryOnReturn(idle, permanent, transient)).isFalse()
        assertThat(retryLibraryOnReturn(LoadState.Loading, idle, transient)).isFalse()
        assertThat(retryLibraryOnReturn(transient, idle, idle)).isFalse()
    }

    @Test fun failedLetterRefreshCanRecoverWithoutRetryingTheEmptyErrorScreen() {
        val transient = LoadState.Error(unavailable)
        val permanent = LoadState.Error(ApiException(ApiErrorKind.UNAUTHORIZED, 401))
        assertThat(retryLibraryOnReturn(transient, idle, idle, populated = true)).isTrue()
        assertThat(retryLibraryOnReturn(transient, idle, idle, populated = false)).isFalse()
        assertThat(retryLibraryOnReturn(permanent, idle, idle, populated = true)).isFalse()
        assertThat(retryLibraryOnReturn(transient, permanent, idle, populated = true)).isFalse()
    }
}
