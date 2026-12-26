package com.rommmobile.app.data.repo

import androidx.collection.MutableIntIntMap
import androidx.collection.MutableIntSet
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.map
import com.rommmobile.app.core.network.ApiErrorKind
import com.rommmobile.app.core.network.ApiException
import com.rommmobile.app.core.network.ServerStore
import com.rommmobile.app.core.network.apiCall
import com.rommmobile.app.core.util.FileLogger
import com.rommmobile.app.data.api.RomDto
import com.rommmobile.app.data.api.RommApi
import com.rommmobile.app.data.api.RomPageDto
import com.rommmobile.app.data.db.RomDao
import com.rommmobile.app.data.db.RomEntity
import com.rommmobile.app.di.ApplicationScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RomRepository @Inject constructor(
    private val api: RommApi,
    private val dao: RomDao,
    private val serverStore: ServerStore,
    private val json: Json,
    private val log: FileLogger,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val cache = RomCache(dao, json) { serverStore.config.value.baseUrl }

    val pagingConfig = PagingConfig(
        pageSize = PAGE,
        initialLoadSize = PAGE * 2,
        prefetchDistance = PAGE,
        enablePlaceholders = true,
        jumpThreshold = PAGE * 3,
        // Unbounded on purpose. A platform is a few thousand light records, and a bounded window
        // made Paging drop pages behind the viewport: any cell still composed back there (the
        // focused one is pinned) then asked for its index again, the distance read as a jump,
        // Paging refreshed around it, the viewport turned to placeholders and asked back - and
        // the two ends refetched each other until the screen was left.
        maxSize = PagingConfig.MAX_SIZE_UNBOUNDED,
    )

    /**
     * Lists filtered on the client (the Installed shelf): no placeholders, and three times the
     * page, so a platform where only part of the set is on the card still fills a screen in one
     * or two round trips instead of six.
     */
    private val filteredConfig = PagingConfig(
        pageSize = PAGE * 3,
        initialLoadSize = PAGE * 6,
        prefetchDistance = PAGE * 2,
        enablePlaceholders = false,
        maxSize = PagingConfig.MAX_SIZE_UNBOUNDED,
    )

    /**
     * Server-backed pager. [onMeta] receives `total` and `char_index` from the first page so the
     * alphabet rail can be built from the whole result set, not from the loaded window.
     */
    fun pager(query: LibraryQuery, placeholders: Boolean = true, onMeta: (LibraryMeta) -> Unit): Flow<PagingData<Rom>> {
        val config = if (placeholders) pagingConfig else filteredConfig
        // One memo for every generation of this pager: a letter jump invalidates the source and
        // the next one would otherwise ask the server for the count and the char_index again,
        // on top of the page - the heavy part of a query the user has just asked ten times.
        val memo = RomPagingMemo()
        return Pager(config) { RomPagingSource(query, config.pageSize, memo, onMeta) }.flow
    }

    /** Offline fallback: whatever we cached for that platform, sorted by name. */
    fun offlinePager(platformId: Int, placeholders: Boolean = true, term: String? = null): Flow<PagingData<Rom>> =
        Pager(PagingConfig(pageSize = PAGE, enablePlaceholders = placeholders)) {
            val t = term?.trim().orEmpty()
            if (t.isEmpty()) dao.pagingByPlatform(platformId) else dao.pagingByPlatformLike(platformId, "%" + likeEscape(t) + "%")
        }.flow.map { data ->
            val config = serverStore.config
            val server = config.value.baseUrl
            val source = libraryKey(server)
            data.map { row ->
                val cfg = config.value
                row.toModel(cfg.activeUrl, json, source.takeIf { cfg.baseUrl == server })
            }
        }

    /** A search term is text, not a pattern: its wildcards are quoted for LIKE ... ESCAPE '\\'. */
    private fun likeEscape(s: String): String = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    suspend fun cachedCount(platformId: Int): Int = dao.countByPlatform(platformId)

    /** Detail: network first (fresh siblings/files), Room when offline. */
    suspend fun detail(id: Int): Result<Rom> {
        val request = cache.begin(id)
        try {
            val net = apiCall {
                val dto = api.rom(id)
                val now = System.currentTimeMillis()
                withContext(Dispatchers.Default) {
                    require(dto.id == id)
                    val prepared = dto.prepare(json, now, request.source)
                    val saved = cache.detail(request, prepared)
                    val cfg = serverStore.config.value
                    if (cfg.baseUrl != request.server) throw ApiException(ApiErrorKind.CANCELLED)
                    if (saved === prepared.entity) prepared.toModel(cfg.activeUrl)
                    else saved.toModel(cfg.activeUrl, json, request.source)
                }
            }
            if (!cache.isCurrent(request)) return Result.failure(ApiException(ApiErrorKind.CANCELLED))
            if (net.isSuccess) return net
            if ((net.exceptionOrNull() as? ApiException)?.kind == ApiErrorKind.NOT_FOUND) {
                cache.notFound(request)
            }
            val cached = cached(id)
            return if (cached != null && cache.isCurrent(request)) Result.success(cached) else net
        } finally {
            cache.end(request)
        }
    }

    suspend fun cached(id: Int): Rom? = withContext(Dispatchers.Default) {
        val row = dao.byId(id)
        val cfg = serverStore.config.value
        row?.toModel(cfg.activeUrl, json, libraryKey(cfg.baseUrl))
    }

    private inner class RomPagingSource(
        private val query: LibraryQuery,
        private val pageSize: Int,
        private val memo: RomPagingMemo,
        private val onMeta: (LibraryMeta) -> Unit,
    ) : PagingSource<Int, Rom>() {

        private val generation = memo.beginGeneration()

        private var total: Int?
            get() = memo.total
            set(value) { memo.total = value }
        private var metaSent: Boolean
            get() = memo.metaSent
            set(value) { memo.metaSent = value }

        override val jumpingSupported: Boolean get() = true

        override fun getRefreshKey(state: PagingState<Int, Rom>): Int? {
            val anchor = state.anchorPosition ?: return null
            val start = (anchor - state.config.initialLoadSize / 2).coerceAtLeast(0)
            return start - (start % PAGE)
        }

        override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Rom> {
            // A prepend key may be negative (see prevKey): the page then starts at 0 and is
            // shortened by the same amount, so it ends exactly where the loaded window begins
            // instead of overlapping it and tripping the grid on a duplicate key.
            val raw = params.key ?: 0
            val offset = raw.coerceAtLeast(0)
            val limit = (params.loadSize + minOf(raw, 0)).coerceAtLeast(1)
            val request = cache.begin()
            var write: Job? = null
            return try {
                val firstPage = offset == 0 || total == null
                // A refresh after a letter jump is anchored in a populated view. Unlike
                // initial entry, it has no empty-screen error action if the request fails.
                val canRetry = params !is LoadParams.Refresh<*> || params.key != null
                var recounted = false
                val page = fetchRomWindow(
                    offset, limit, prepend = params is LoadParams.Prepend<*>, withMeta = firstPage, canRetry = canRetry,
                    knownTotal = total,
                ) { start, size, meta ->
                    if (invalid || !cache.isCurrent(request)) return LoadResult.Invalid()
                    if (meta && !firstPage) recounted = true
                    fetch(start, size, withMeta = meta)
                }
                if (page == null || page.removesLoadedRows(offset, params is LoadParams.Append<*>)) {
                    if (invalid || !cache.isCurrent(request)) return LoadResult.Invalid()
                    return if (memo.reject(generation) == RomPageDecision.RELOAD) LoadResult.Invalid()
                    else LoadResult.Error(ApiException(ApiErrorKind.PARSE))
                }
                val now = System.currentTimeMillis()
                // Keep memo and onMeta on the caller. Move the entire page's conversions together.
                val entities = ArrayList<RomEntity>(page.items.size)
                val versions = HashMap<Int, String>()
                val items = withContext(Dispatchers.Default) {
                    val config = serverStore.config
                    page.items.map { dto ->
                        ensureActive()
                        val prepared = dto.prepare(json, now, if (dto.hasNestedSingleFile) request.source else null)
                        entities.add(prepared.entity)
                        if (prepared.nestedVersion != null) versions[dto.id] = prepared.nestedVersion
                        else if (versions.isNotEmpty()) versions.remove(dto.id)
                        prepared.toModel(config.value.activeUrl)
                    }
                }
                currentCoroutineContext().ensureActive()
                if (invalid || !cache.isCurrent(request)) return LoadResult.Invalid()
                // Offset-based pages may intersect after a server-side insert or reorder.
                // Reject the whole response before either Room or Compose sees it.
                when (memo.register(generation, offset, page)) {
                    RomPageDecision.RELOAD -> return LoadResult.Invalid()
                    RomPageDecision.ERROR -> return LoadResult.Error(ApiException(ApiErrorKind.PARSE))
                    RomPageDecision.ACCEPT -> Unit
                }
                // Cache asynchronously: never make scrolling wait for SQLite.
                if (entities.isNotEmpty()) write = scope.launch(Dispatchers.IO) {
                    try {
                        cache.page(request, entities, versions)
                    } catch (c: kotlinx.coroutines.CancellationException) {
                        throw c
                    } catch (e: Exception) {
                        log.w("Roms", "page cache failed: ${e.javaClass.simpleName}")
                    }
                }
                // No suspension between publishing the new query's metadata and its page.
                val changedCount = page.total != null && page.total != total && (recounted || items.isEmpty())
                if (page.total != null) total = page.total
                if ((!metaSent || changedCount) && (page.charIndex.isNotEmpty() || page.total != null)) {
                    metaSent = true
                    onMeta(LibraryMeta(total = page.total, charIndex = page.charIndex))
                }
                val t = total
                val nextKey = if (items.isEmpty() || (t != null && offset + items.size >= t)) null else offset + items.size
                // A jump can land beyond a newly shortened catalogue. Its previous page ends
                // at the real end, not at the obsolete anchor.
                val before = page.itemsBeforeOffset(offset)
                val prevKey = if (before == 0) null else before - pageSize
                LoadResult.Page(
                    data = items,
                    prevKey = prevKey,
                    nextKey = nextKey,
                    itemsBefore = before,
                    itemsAfter = if (t != null) (t - offset - items.size).coerceAtLeast(0) else LoadResult.Page.COUNT_UNDEFINED,
                )
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                val e = memo.pageError(generation, t, populated = params.key != null)
                log.w("Roms", "page load failed offset=$offset: ${e.message}")
                LoadResult.Error(e)
            } finally {
                write?.invokeOnCompletion { cache.end(request) } ?: cache.end(request)
            }
        }

        private suspend fun fetch(offset: Int, limit: Int, withMeta: Boolean): RomPageDto {
            val src = query.source
            val orderBy = query.sort.apiValue
            return api.roms(
                platformIds = (src as? LibrarySource.ByPlatform)?.let { listOf(it.platformId) },
                collectionId = (src as? LibrarySource.ByCollection)?.id,
                virtualCollectionId = (src as? LibrarySource.ByVirtualCollection)?.id,
                smartCollectionId = (src as? LibrarySource.BySmartCollection)?.id,
                searchTerm = query.searchTerm?.takeIf { it.isNotBlank() },
                regions = query.regions.takeIf { it.isNotEmpty() },
                orderBy = orderBy,
                orderDir = if (query.descending) "desc" else "asc",
                limit = limit,
                offset = offset,
                groupByMetaId = true,
                withCharIndex = withMeta,
                withTotal = withMeta,
            )
        }
    }

    companion object { const val PAGE = 40 }
}

internal enum class RomPageDecision { ACCEPT, RELOAD, ERROR }

internal class UnexpectedEmptyPage(val retryOnReturn: Boolean = true) : Exception()

/** Counts survive a letter jump. Membership only belongs to the current PagingSource.
 * The two primitive maps retain no models and grow with loaded rows, not server total.
 */
internal class RomPagingMemo {
    var total: Int? = null
    var metaSent = false
    private var generation = 0L
    private var recovered = false
    private var emptyRetryOffered = false
    private var positions = MutableIntIntMap()
    private var ids = MutableIntIntMap()

    @Synchronized fun beginGeneration(): Long {
        positions = MutableIntIntMap()
        ids = MutableIntIntMap()
        return ++generation
    }

    @Synchronized fun register(token: Long, offset: Int, page: RomPageDto): RomPageDecision {
        if (token != generation) return RomPageDecision.RELOAD
        val seen = MutableIntSet(page.items.size)
        // A retry at the same offset is harmless. Neither a repeated id at another
        // position nor a different id at an occupied position is safe to append.
        for ((i, rom) in page.items.withIndex()) {
            val position = offset + i
            if (!seen.add(rom.id) || positions.getOrDefault(rom.id, position) != position ||
                ids.getOrDefault(position, rom.id) != rom.id) {
                return reject(token)
            }
        }
        for ((i, rom) in page.items.withIndex()) {
            positions[rom.id] = offset + i
            ids[offset + i] = rom.id
        }
        return RomPageDecision.ACCEPT
    }

    // At most one rebuild for the entire pager, shared by collisions and incomplete windows.
    @Synchronized fun reject(token: Long): RomPageDecision {
        if (token != generation) return RomPageDecision.RELOAD
        if (recovered) return RomPageDecision.ERROR
        recovered = true
        generation++
        total = null
        metaSent = false
        return RomPageDecision.RELOAD
    }

    // A real resume can retry a contradictory empty result once per pager. Keep the error
    // distinct from connectivity failures, which also activate the offline fallback.
    @Synchronized fun pageError(token: Long, failure: Throwable, populated: Boolean): ApiException {
        if (failure !is UnexpectedEmptyPage) return ApiException.from(failure)
        if (token != generation || !populated) return ApiException(ApiErrorKind.PARSE)
        // Keep this distinguishable from a malformed payload for an explicit new selection.
        if (emptyRetryOffered) return ApiException(ApiErrorKind.PARSE, cause = UnexpectedEmptyPage(false))
        emptyRetryOffered = true
        return ApiException(ApiErrorKind.PARSE, cause = failure)
    }
}

// Unlike append, a prepend must end exactly at the start of the loaded window. AndroidX
// inserts the received rows immediately before it, collapsing any gap into a shift of the
// already visible games. RomM counts one position per grouped game, regardless of siblings.
internal suspend inline fun fetchRomWindow(
    offset: Int, limit: Int, prepend: Boolean, withMeta: Boolean, canRetry: Boolean,
    knownTotal: Int? = null,
    fetch: (Int, Int, Boolean) -> RomPageDto,
): RomPageDto? {
    var retry = canRetry
    val page = fetchRomPage(retry, onRetry = { retry = false }) { fetch(offset, limit, withMeta) }
    if (!prepend) {
        if (page.items.isNotEmpty()) return page
        val total = page.total ?: knownTotal ?: return page
        if (total <= offset) return page
        // An empty page with a known tail would mark the edge as complete forever. The
        // old count may be stale, so verify once at this offset and ask for a fresh count.
        // A transport retry already used the same allowance.
        if (canRetry && !retry) throw UnexpectedEmptyPage()
        currentCoroutineContext().ensureActive()
        val checked = fetch(offset, limit, true)
        currentCoroutineContext().ensureActive()
        if ((checked.offset != 0 && checked.offset != offset) || checked.items.size > limit) throw ApiException(ApiErrorKind.PARSE)
        if (checked.items.isEmpty() && (checked.total ?: total) > offset) throw UnexpectedEmptyPage()
        return checked
    }
    currentCoroutineContext().ensureActive()
    // Older servers can omit the offset (decoded as zero). Keep accepting a complete
    // window in that case, but require exact offsets when piecing together fragments.
    if (page.items.size > limit || (page.offset != 0 && page.offset != offset)) return null
    if (page.items.size == limit) return page
    if (page.items.isEmpty() || page.offset != offset) return null
    val items = ArrayList<RomDto>(limit)
    items.addAll(page.items)
    // Allow a server cap of ten for a normal 40-row prepend. The whole operation still
    // shares one network retry. Nothing reaches the cache before normal duplicate checks.
    repeat(3) {
        currentCoroutineContext().ensureActive()
        val start = offset + items.size
        val remaining = limit - items.size
        val tail = fetchRomPage(retry, onRetry = { retry = false }) { fetch(start, remaining, false) }
        currentCoroutineContext().ensureActive()
        if (tail.offset != start || tail.items.size !in 1..remaining ||
            (tail.total != null && page.total != null && tail.total != page.total)) return null
        items.addAll(tail.items)
        if (items.size == limit) return page.copy(items = items)
    }
    return null
}

// An append cannot remove already loaded games. Rebuild once if the server now reports
// fewer positions than we have already shown.
internal fun RomPageDto.removesLoadedRows(offset: Int, append: Boolean): Boolean =
    append && items.isEmpty() && total != null && total < offset

internal fun RomPageDto.itemsBeforeOffset(offset: Int): Int =
    if (items.isEmpty() && total != null) offset.coerceAtMost(total.coerceAtLeast(0)) else offset

internal fun Throwable.isTransientLibraryError(): Boolean {
    val failure = ApiException.from(this)
    return when (failure.kind) {
        ApiErrorKind.OFFLINE, ApiErrorKind.TIMEOUT -> true
        ApiErrorKind.PARSE -> (failure.cause as? UnexpectedEmptyPage)?.retryOnReturn == true
        ApiErrorKind.SERVER -> when (failure.httpCode) {
            408, 500, 502, 503, 504 -> true
            else -> false
        }
        else -> false
    }
}

/** A failed edge or jump stops Paging from responding to viewport hints.
 * Keep the first load and its offline fallback immediate.
 */
internal suspend inline fun <T> fetchRomPage(canRetry: Boolean, onRetry: () -> Unit = {}, fetch: () -> T): T {
    try {
        return fetch()
    } catch (failure: IOException) {
        if (!canRetry || !failure.isTransientLibraryError()) throw failure
    }
    delay(1_000)
    onRetry()
    return fetch()
}

/**
 * The ROM cache has one writer. Order overlapping requests by start, independent of
 * the wall clock and the order in which the network, mapping and Room complete.
 * Forget the bookkeeping as soon as the last overlapping operation finishes.
 */
internal class RomCache(
    private val dao: RomDao,
    private val json: Json,
    private val server: () -> String?,
) {
    class Request(val server: String?, val detailId: Int?) {
        val source by lazy { libraryKey(server) }
        var supersededByDetail = false
        var newerPage: RomEntity? = null
        var newerVersion: String? = null
        var skippedIds: MutableSet<Int>? = null
            private set

        fun skip(id: Int) {
            (skippedIds ?: HashSet<Int>().also { skippedIds = it }).add(id)
        }
    }

    private val active = LinkedHashSet<Request>()
    private val writes = Mutex()

    fun begin(detailId: Int? = null): Request = synchronized(active) {
        Request(server(), detailId).also { active.add(it) }
    }

    fun end(request: Request) { synchronized(active) { active.remove(request) } }

    fun isCurrent(request: Request): Boolean = request.server == server()

    private inline fun forOlder(request: Request, mark: (Request) -> Unit) {
        synchronized(active) {
            for (older in active) {
                if (older === request) break
                if (older.server == request.server) mark(older)
            }
        }
    }

    private fun committedDetail(request: Request, id: Int) = forOlder(request) { older ->
        if (older.detailId == null) older.skip(id)
        else if (older.detailId == id) older.supersededByDetail = true
    }

    suspend fun detail(request: Request, result: PreparedRom): RomEntity = writes.withLock {
        val id = requireNotNull(request.detailId)
        if (!isCurrent(request)) throw ApiException(ApiErrorKind.CANCELLED)
        if (request.supersededByDetail) return dao.byId(id) ?: throw ApiException(ApiErrorKind.NOT_FOUND)
        val newer = request.newerPage
        val row = when {
            newer == null -> result.entity
            newer.missingFromFs -> return newer
            // Ordinary and multi-file details remain authoritative, as before.
            !newer.hasNestedSingleFile && !result.entity.hasNestedSingleFile -> result.entity
            // A newer summary won the race. Fill only its missing member for the same version.
            result.nestedVersion != null && result.nestedVersion == request.newerVersion ->
                newer.copy(filesJson = result.entity.filesJson)
            else -> return newer
        }
        currentCoroutineContext().ensureActive()
        if (!isCurrent(request)) throw ApiException(ApiErrorKind.CANCELLED)
        dao.upsert(row)
        committedDetail(request, id)
        row
    }

    suspend fun notFound(request: Request) = writes.withLock {
        val id = requireNotNull(request.detailId)
        if (isCurrent(request) && !request.supersededByDetail && request.newerPage == null) {
            dao.forgetNestedFile(id)
            committedDetail(request, id)
        }
    }

    suspend fun page(request: Request, items: List<RomEntity>, versions: Map<Int, String>): Unit = writes.withLock {
        if (!isCurrent(request)) return
        val rows = request.skippedIds?.let { skip -> items.filterNot { it.id in skip } } ?: items
        if (rows.isEmpty()) return
        val merged = if (versions.isEmpty()) rows else {
            // Never scan the library. Only read nested members omitted by this response.
            val candidates = rows.mapNotNull { if (it.filesJson == null && it.id in versions) it.id else null }
            val details = candidates.chunked(400).flatMap { dao.nestedDetails(it) }.associateBy { it.id }
            rows.map { row ->
                val member = details[row.id]
                if (row.filesJson == null && member != null && member.matchesNestedVersion(json, versions.getValue(row.id)))
                    row.copy(filesJson = member.filesJson)
                else row
            }
        }
        currentCoroutineContext().ensureActive()
        if (!isCurrent(request)) return
        dao.upsertAll(merged)
        forOlder(request) { older ->
            if (older.detailId == null) {
                // Only overlapping pages need the set. A newer flat ROM may replace a
                // nested one (or vice versa), so the shape of the newer row is immaterial.
                for (row in rows) older.skip(row.id)
            } else {
                val index = rows.indexOfLast { it.id == older.detailId }
                if (index >= 0) {
                    older.newerPage = merged[index]
                    older.newerVersion = if (rows[index].filesJson == null) versions[older.detailId] else null
                }
            }
        }
    }
}
