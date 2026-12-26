package com.rommmobile.app.data.repo

import com.rommmobile.app.core.network.apiCall
import com.rommmobile.app.data.api.RommApi
import com.rommmobile.app.data.db.CollectionDao
import com.rommmobile.app.data.db.CollectionKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Virtual collection kinds exposed by RomM 5.x; their ids are strings, not integers. */
val VIRTUAL_TYPES = listOf("collection", "franchise", "genre", "company", "mode")

@Singleton
class CollectionRepository @Inject constructor(
    private val api: RommApi,
    private val dao: CollectionDao,
) {
    private val virtualRefresh = VirtualRefresh(dao)
    private val userUpdates = CollectionWriteOrder()
    private val smartUpdates = CollectionWriteOrder()

    fun observe(kind: CollectionKind, virtualType: String? = null): Flow<List<Collection>> =
        dao.observeByKind(kind, virtualType).map { rows ->
            withContext(Dispatchers.Default) { rows.map { it.toModel() } }
        }

    suspend fun byKey(key: String): Collection? = dao.byKey(key)?.toModel()

    suspend fun refreshUser(): Result<Unit> = apiCall {
        val ticket = userUpdates.begin()
        val items = withContext(Dispatchers.Default) {
            api.collections().mapIndexed { i, c ->
                Collection(CollectionKind.USER, c.id.toString(), c.name, c.description, c.romCount,
                    covers(c.pathCoverSmall, c.pathCoversSmall), null, c.isFavorite).toEntity(if (c.isFavorite) -1 else i)
            }
        }
        userUpdates.publish(ticket) { dao.replaceKind(CollectionKind.USER, items) }
    }

    suspend fun refreshSmart(): Result<Unit> = apiCall {
        val ticket = smartUpdates.begin()
        val items = withContext(Dispatchers.Default) {
            api.smartCollections().mapIndexed { i, c ->
                Collection(CollectionKind.SMART, c.id.toString(), c.name, c.description ?: c.filterSummary, c.romCount,
                    covers(c.pathCoverSmall, c.pathCoversSmall), null, false).toEntity(i)
            }
        }
        smartUpdates.publish(ticket) { dao.replaceKind(CollectionKind.SMART, items) }
    }

    /** Reserve capacity for interactive requests on resume; a failure in one kind does not hide the others. */
    suspend fun refreshVirtual(background: Boolean = false): Result<Unit> = apiCall {
        val ticket = virtualRefresh.begin()
        withContext(Dispatchers.Default) {
            val slots = Semaphore(if (background) 2 else VIRTUAL_TYPES.size)
            // Convert each response as it arrives so a slow request can't retain all five DTO lists.
            // Await in type order to preserve the same ordering and partial refresh semantics.
            val results = VIRTUAL_TYPES.mapIndexed { ti, type ->
                async {
                    runCatching { slots.withPermit { api.virtualCollections(type) } }.map { rows ->
                        rows.mapIndexed { i, c ->
                            Collection(CollectionKind.VIRTUAL, c.id, c.name, c.description, c.romCount,
                                covers(c.pathCoverSmall, c.pathCoversSmall), c.type.ifEmpty { type }, false)
                                .toEntity(ti * 10_000 + i)
                        }
                    }
                }
            }.map { it.await() }
            if (results.none { it.isSuccess }) results.first().getOrThrow()
            val items = results.flatMap { it.getOrNull().orEmpty() }
            val complete = results.all { it.isSuccess }
            virtualRefresh.publish(items, complete, ticket)
        }
    }

    private fun covers(single: String?, many: List<String>): List<String> =
        (many.take(4).ifEmpty { listOfNotNull(single) }).filter { it.isNotBlank() }
}
