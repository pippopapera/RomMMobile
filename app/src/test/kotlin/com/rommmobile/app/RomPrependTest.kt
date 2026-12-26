package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.data.api.RomDto
import com.rommmobile.app.data.api.RomPageDto
import com.rommmobile.app.data.api.SiblingDto
import com.rommmobile.app.data.repo.RomPageDecision
import com.rommmobile.app.data.repo.RomPagingMemo
import com.rommmobile.app.data.repo.fetchRomWindow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.net.SocketTimeoutException

class RomPrependTest {
    private fun page(offset: Int, size: Int, firstId: Int = offset + 1) = RomPageDto(
        items = List(size) { RomDto(id = firstId + it) }, offset = offset, limit = size,
    )

    @Test fun ordinaryRefreshAppendAndFullPrependUseOnlyOneCall() = runTest {
        for ((prepend, size) in listOf(false to 0, false to 20, false to 40, true to 40)) {
            val response = page(600, size)
            var calls = 0
            val actual = fetchRomWindow(600, 40, prepend, false, false) { _, _, _ ->
                calls++
                response
            }
            assertThat(actual).isSameInstanceAs(response)
            assertThat(calls).isEqualTo(1)
        }
    }

    @Test fun shortenedFirstPrependKeepsItsOwnCountAndLetterIndexAndCountsGroupsOnce() = runTest {
        val calls = mutableListOf<Triple<Int, Int, Boolean>>()
        val grouped = RomDto(id = 1, siblingRoms = listOf(SiblingDto(78), SiblingDto(95)))
        val letters = mapOf("A" to 0, "X" to 690)
        val first = RomPageDto(listOf(grouped), total = 780, offset = 0, limit = 7, charIndex = letters)
        val merged = fetchRomWindow(0, 7, true, true, true) { offset, limit, meta ->
            calls += Triple(offset, limit, meta)
            if (offset == 0) first else page(offset, limit)
        }!!
        assertThat(calls).containsExactly(Triple(0, 7, true), Triple(1, 6, false)).inOrder()
        assertThat(merged.items.map { it.id }).containsExactlyElementsIn(1..7).inOrder()
        assertThat(merged.items.first()).isSameInstanceAs(grouped)
        assertThat(merged.total).isEqualTo(780)
        assertThat(merged.charIndex).isEqualTo(letters)
    }

    @Test fun overfullOrMisalignedPrependIsRejectedButAnAbsentOffsetOnAFullPageIsCompatible() = runTest {
        val legacy = page(600, 40).copy(offset = 0)
        assertThat(fetchRomWindow(600, 40, true, false, true) { _, _, _ -> legacy }).isSameInstanceAs(legacy)
        for (invalid in listOf(page(600, 41), page(599, 40), page(601, 40), page(600, 20).copy(offset = 0))) {
            var calls = 0
            assertThat(fetchRomWindow(600, 40, true, false, true) { _, _, _ -> calls++; invalid }).isNull()
            assertThat(calls).isEqualTo(1)
        }
    }

    @Test fun emptyResponseOrInconsistentTailCannotBecomeAPage() = runTest {
        for (tail in listOf(page(620, 0), page(621, 20), page(620, 21), page(620, 20).copy(offset = 0), page(620, 20).copy(total = 779))) {
            var calls = 0
            val merged = fetchRomWindow(600, 40, true, false, true) { offset, _, _ ->
                calls++
                if (offset == 600) page(600, 20).copy(total = 780) else tail
            }
            assertThat(merged).isNull()
            assertThat(calls).isEqualTo(2)
        }
        for (badFirst in listOf(page(600, 0), page(601, 20))) {
            var calls = 0
            val merged = fetchRomWindow(600, 40, true, false, true) { _, _, _ -> calls++; badFirst }
            assertThat(merged).isNull()
            assertThat(calls).isEqualTo(1)
        }
    }

    @Test fun repeatedIdAfterHydrationDroppedAMiddleRecordFailsBeforeCacheAdmission() = runTest {
        val memo = RomPagingMemo()
        val token = memo.beginGeneration()
        assertThat(memo.register(token, 640, page(640, 80))).isEqualTo(RomPageDecision.ACCEPT)
        val first = page(600, 40).let { it.copy(items = it.items.filterNot { rom -> rom.id == 607 }) }
        val merged = fetchRomWindow(600, 40, true, false, true) { offset, limit, _ ->
            if (offset == 600) first else page(offset, limit)
        }!!
        // The last hydrated ID (640) is also the first ID of the requested tail.
        assertThat(memo.register(token, 600, merged)).isEqualTo(RomPageDecision.RELOAD)
        val next = memo.beginGeneration()
        assertThat(memo.register(next, 600, merged)).isEqualTo(RomPageDecision.ERROR)
        assertThat(memo.register(next, 600, page(600, 40))).isEqualTo(RomPageDecision.ACCEPT)
    }

    @Test fun aTailOverlappingTheVisibleWindowAlsoFailsBeforeAdmission() = runTest {
        val memo = RomPagingMemo()
        val token = memo.beginGeneration()
        assertThat(memo.register(token, 640, page(640, 80))).isEqualTo(RomPageDecision.ACCEPT)
        val merged = fetchRomWindow(600, 40, true, false, true) { offset, _, _ ->
            if (offset == 600) page(offset, 20) else page(offset, 20, firstId = 622)
        }!!
        assertThat(memo.register(token, 600, merged)).isEqualTo(RomPageDecision.RELOAD)
    }

    @Test fun repeatedShortOrEmptyWindowsHaveOneSharedRebuildBudget() = runTest {
        val memo = RomPagingMemo()
        var calls = 0
        val result = fetchRomWindow(600, 40, true, false, true) { offset, _, _ ->
            calls++
            page(offset, 1)
        }
        assertThat(result).isNull()
        assertThat(calls).isEqualTo(4)
        val stale = memo.beginGeneration()
        val current = memo.beginGeneration()
        assertThat(memo.reject(stale)).isEqualTo(RomPageDecision.RELOAD)
        assertThat(memo.reject(current)).isEqualTo(RomPageDecision.RELOAD)
        val next = memo.beginGeneration()
        assertThat(memo.reject(next)).isEqualTo(RomPageDecision.ERROR)
        assertThat(memo.register(next, 640, page(640, 80))).isEqualTo(RomPageDecision.ACCEPT)
        assertThat(memo.register(next, 600, page(600, 40, firstId = 602))).isEqualTo(RomPageDecision.ERROR)
    }

    @Test fun repeatedTimeoutWhileFillingUsesOneBackoffForTheWholeWindow() = runTest {
        var calls = 0
        val failure = runCatching {
            fetchRomWindow(600, 40, true, false, true) { offset, _, _ ->
                calls++
                if (offset == 630) throw SocketTimeoutException()
                page(offset, 10)
            }
        }.exceptionOrNull()
        assertThat(failure).isInstanceOf(SocketTimeoutException::class.java)
        assertThat(calls).isEqualTo(5)
        assertThat(currentTime).isEqualTo(1000L)
    }

    @Test fun onlyTheFailedOffsetIsRetriedAndTheNextTimeoutStops() = runTest {
        val calls = mutableListOf<Int>()
        val failure = runCatching {
            fetchRomWindow(600, 40, true, false, true) { offset, _, _ ->
                calls += offset
                if (calls.size == 2 || offset == 620) throw SocketTimeoutException()
                page(offset, 10)
            }
        }.exceptionOrNull()
        assertThat(failure).isInstanceOf(SocketTimeoutException::class.java)
        assertThat(calls).containsExactly(600, 610, 610, 620).inOrder()
        assertThat(currentTime).isEqualTo(1000L)
    }

    @Test fun retryingTheFirstFragmentUsesTheSameBudgetAsTheTail() = runTest {
        val calls = mutableListOf<Int>()
        val failure = runCatching {
            fetchRomWindow(600, 40, true, false, true) { offset, _, _ ->
                calls += offset
                if (calls.size == 1 || offset == 620) throw SocketTimeoutException()
                page(offset, 20)
            }
        }.exceptionOrNull()
        assertThat(failure).isInstanceOf(SocketTimeoutException::class.java)
        assertThat(calls).containsExactly(600, 600, 620).inOrder()
        assertThat(currentTime).isEqualTo(1000L)
    }

    @Test fun cancellationDuringTailNeverReturnsAPartialWindow() = runTest {
        var calls = 0
        var returned = false
        val job = launch {
            fetchRomWindow(600, 40, true, false, true) { offset, _, _ ->
                calls++
                if (offset == 620) awaitCancellation()
                page(offset, 20)
            }
            returned = true
        }
        runCurrent()
        job.cancelAndJoin()
        assertThat(calls).isEqualTo(2)
        assertThat(returned).isFalse()
        val cancelled = runCatching {
            fetchRomWindow(600, 40, true, false, true) { _, _, _ -> throw CancellationException() }
        }.exceptionOrNull()
        assertThat(cancelled).isInstanceOf(CancellationException::class.java)
    }
}
