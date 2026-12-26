package com.rommmobile.app.data.repo

import com.rommmobile.app.data.db.CollectionDao
import com.rommmobile.app.data.db.CollectionEntity
import com.rommmobile.app.data.db.CollectionKind
import com.rommmobile.app.data.db.changedCollections
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Automatic refresh and a manual tab refresh can finish in the opposite order.
 * A failed HTTP call never enters publish, so an earlier success can still populate Room. */
internal class CollectionWriteOrder {
    private val clock = AtomicLong()
    private val writes = Mutex()
    private var newest = 0L

    fun begin(): Long = clock.incrementAndGet()

    suspend fun publish(ticket: Long, write: suspend () -> Unit) = prepareAndPublish(ticket) { write }

    suspend fun prepareAndPublish(ticket: Long, prepare: suspend () -> (suspend () -> Unit)) = writes.withLock {
        if (ticket <= newest) return@withLock
        val write = prepare()
        currentCoroutineContext().ensureActive()
        // A cancellation can surface after the database commit. Do not allow a late
        // response to restore obsolete rows, even if the caller did not see completion.
        newest = ticket
        write()
    }
}

/**
 * The singleton CollectionRepository is the sole writer of the virtual: key space. Serialize
 * those writers, but let Room serve reads between batches instead of holding a transaction for
 * the entire catalogue. Other kinds use disjoint keys. A partial response must not prune rows.
 */
internal class VirtualRefresh(private val dao: CollectionDao) {
    private val order = CollectionWriteOrder()

    fun begin(): Long = order.begin()

    suspend fun publish(rows: List<CollectionEntity>, complete: Boolean, ticket: Long = begin()) = order.prepareAndPublish(ticket) {
        // Match ordered upserts even if a key repeats across batch boundaries. Retain the
        // first insertion order and the last value (including the server sort position).
        val latest = LinkedHashMap<String, CollectionEntity>(rows.size)
        for (row in rows) {
            require(row.kind == CollectionKind.VIRTUAL && row.key.startsWith("virtual:"))
            latest[row.key] = row
        }
        val added = ArrayList<CollectionEntity>()
        val updates = ArrayList<CollectionEntity>()
        val batch = ArrayList<CollectionEntity>(400)
        val iterator = latest.values.iterator()
        while (iterator.hasNext()) {
            batch.clear()
            while (batch.size < 400 && iterator.hasNext()) batch.add(iterator.next())
            val stored = dao.byKeys(batch.map { it.key })
            val known = stored.mapTo(HashSet()) { it.key }
            for (row in changedCollections(batch, stored)) {
                if (row.key in known) updates.add(row) else added.add(row)
            }
        }
        val stale = if (complete) dao.keysOf(CollectionKind.VIRTUAL).filterNot { it in latest } else emptyList()
        val commit: suspend () -> Unit = {
            if (added.isNotEmpty() || updates.isNotEmpty() || stale.isNotEmpty()) {
                dao.commitVirtual(added, updates, stale)
            }
        }
        commit
    }
}
