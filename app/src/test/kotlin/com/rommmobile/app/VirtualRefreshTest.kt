package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.data.db.CollectionDao
import com.rommmobile.app.data.db.CollectionEntity
import com.rommmobile.app.data.db.CollectionKind
import com.rommmobile.app.data.repo.VirtualRefresh
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Test

class VirtualRefreshTest {
    private val a = CollectionEntity("virtual:42", CollectionKind.VIRTUAL, "42", "title", null, 2, "path", "genre", false, 1)
    private val b = a.copy(key = "virtual:43", remoteId = "43")

    private class Storage : CollectionDao {
        val records = linkedMapOf<String, CollectionEntity>()
        val batches = mutableListOf<Int>()
        val deletes = mutableListOf<Int>()
        var updates = 0
        var commits = 0
        var beforeRead: suspend () -> Unit = {}
        var beforeWrite: suspend () -> Unit = {}
        override fun observeByKind(kind: CollectionKind, virtualType: String?): Flow<List<CollectionEntity>> = error("unused")
        override suspend fun byKey(key: String) = records[key]
        override suspend fun byKeys(keys: List<String>): List<CollectionEntity> {
            batches += keys.size
            beforeRead()
            return keys.mapNotNull(records::get)
        }
        override suspend fun keysOf(kind: CollectionKind) = records.values.filter { it.kind == kind }.map { it.key }
        override suspend fun deleteKeys(keys: List<String>) {
            deletes += keys.size
            keys.forEach { records.remove(it) }
        }
        override suspend fun upsertAll(items: List<CollectionEntity>) {
            updates += items.size
            items.forEach { records[it.key] = it }
        }
        override suspend fun insertVirtual(items: List<CollectionEntity>) {
            check(items.none { it.key in records })
            upsertAll(items)
        }
        override suspend fun updateVirtual(items: List<CollectionEntity>): Int {
            check(items.all { it.key in records })
            upsertAll(items)
            return items.size
        }
        override suspend fun commitVirtual(added: List<CollectionEntity>, changed: List<CollectionEntity>, stale: List<String>) {
            beforeWrite()
            commits++
            super.commitVirtual(added, changed, stale)
        }
    }

    @Test fun batchesKeepLastOccurrenceAndAvoidUnnecessaryTransactions() = runBlocking<Unit> {
        val dao = Storage()
        val gate = VirtualRefresh(dao)
        val rows = List(1201) { a.copy(key = "virtual:$it", name = "$it") } + b + a
        gate.publish(rows, true)
        gate.publish(rows.map { it.copy() }, true)
        assertThat(dao.records.entries.toList()).containsExactlyElementsIn(rows.associateBy { it.key }.entries).inOrder()
        assertThat(dao.updates).isEqualTo(1201)
        assertThat(dao.commits).isEqualTo(1)
        assertThat(dao.batches).containsExactly(400, 400, 400, 1, 400, 400, 400, 1).inOrder()
        gate.publish(emptyList(), true)
        assertThat(dao.records).isEmpty()
        assertThat(dao.deletes).containsExactly(500, 500, 201).inOrder()
    }

    @Test fun partialResponseCannotPruneMissingRowsOrOtherKinds() = runBlocking<Unit> {
        val dao = Storage()
        val gate = VirtualRefresh(dao)
        val other = a.copy(key = "user:42", kind = CollectionKind.USER)
        dao.upsertAll(listOf(other))
        gate.publish(listOf(a, b), true)
        val changed = b.copy(virtualType = null, sortOrder = 8, coverPaths = "updated")
        gate.publish(listOf(changed), false)
        gate.publish(emptyList(), false)
        assertThat(dao.records.values).containsExactly(other, a, changed)
        gate.publish(listOf(changed), true)
        assertThat(dao.records.values).containsExactly(other, changed)
        assertThat(dao.updates).isEqualTo(4)
    }

    @Test fun failedOrCancelledComparisonLeavesOldRowsAndReleasesWriter() = runBlocking<Unit> {
        val dao = Storage()
        val gate = VirtualRefresh(dao)
        gate.publish(listOf(a), true)
        for (error in listOf(IOException(), CancellationException())) {
            dao.beforeRead = { throw error }
            assertThat(runCatching { gate.publish(listOf(b), true) }.exceptionOrNull()).isSameInstanceAs(error)
            assertThat(dao.records.values).containsExactly(a)
        }
        dao.beforeRead = {}
        gate.publish(listOf(b), true)
        assertThat(dao.records.values).containsExactly(b)
    }

    @Test fun lateFullResponseCannotPruneNewerPartialData() = runBlocking<Unit> {
        val dao = Storage()
        val gate = VirtualRefresh(dao)
        val old = gate.begin()
        val fresh = gate.begin()
        gate.publish(listOf(b), false, fresh)
        gate.publish(listOf(a), true, old)
        assertThat(dao.records.values).containsExactly(b)
        assertThat(dao.commits).isEqualTo(1)
        assertThat(dao.batches).containsExactly(1)
    }

    @Test fun failedNewerRequestDoesNotBlockAnEarlierSuccess() = runBlocking<Unit> {
        val dao = Storage()
        val gate = VirtualRefresh(dao)
        val old = gate.begin()
        gate.begin() // The newer request fails before it has anything to publish.
        gate.publish(listOf(a), true, old)
        assertThat(dao.records.values).containsExactly(a)
    }

    @Test fun cancelledReadDoesNotInvalidateAnOlderValidResult() = runBlocking<Unit> {
        val dao = Storage()
        val gate = VirtualRefresh(dao)
        val old = gate.begin()
        dao.beforeRead = { throw CancellationException() }
        val result = runCatching { gate.publish(listOf(b), true) }
        assertThat(result.exceptionOrNull()).isInstanceOf(CancellationException::class.java)
        dao.beforeRead = {}
        gate.publish(listOf(a), true, old)
        assertThat(dao.records.values).containsExactly(a)
    }

    @Test fun newerUnchangedRowsAlsoBlockStaleOverwrites() = runBlocking<Unit> {
        val dao = Storage()
        val gate = VirtualRefresh(dao)
        gate.publish(listOf(b), true)
        val old = gate.begin()
        gate.publish(listOf(b), true)
        gate.publish(listOf(a), true, old)
        assertThat(dao.commits).isEqualTo(1)
        assertThat(dao.records.values).containsExactly(b)
    }

    @Test fun secondWriterReadsOnlyAfterFirstCommit() = runBlocking<Unit> {
        val dao = Storage()
        val gate = VirtualRefresh(dao)
        val writing = CompletableDeferred<Unit>()
        val allowCommit = CompletableDeferred<Unit>()
        dao.beforeWrite = { writing.complete(Unit); allowCommit.await() }
        val first = launch { gate.publish(listOf(a), true) }
        writing.await()
        val second = launch { gate.publish(listOf(b), true) }
        yield()
        assertThat(dao.batches).containsExactly(1)
        assertThat(dao.records).isEmpty()
        allowCommit.complete(Unit)
        first.join()
        second.join()
        assertThat(dao.records.values).containsExactly(b)
    }
}
