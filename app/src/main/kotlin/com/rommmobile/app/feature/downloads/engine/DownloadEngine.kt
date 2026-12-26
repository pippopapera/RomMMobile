package com.rommmobile.app.feature.downloads.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import com.rommmobile.app.core.util.FileLogger
import com.rommmobile.app.data.db.DownloadDao
import com.rommmobile.app.data.db.DownloadEntity
import com.rommmobile.app.data.db.DownloadState
import com.rommmobile.app.data.db.ReplacementTicket
import com.rommmobile.app.data.mapping.MappingRepository
import com.rommmobile.app.data.prefs.SettingsStore
import com.rommmobile.app.data.repo.AuthRepository
import com.rommmobile.app.data.repo.LocalLibraryRepository
import com.rommmobile.app.di.ApplicationScope
import com.rommmobile.app.di.DownloadClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.UUID
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * Scheduler for the persistent queue. The queue itself lives in Room; this class only decides
 * what runs now. Execution happens inside [DownloadWorker] (a foreground WorkManager job) so
 * downloads survive the app being swiped away and restart on their own after a reboot or
 * when the network comes back.
 */
@Singleton
class DownloadEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: DownloadDao,
    private val settings: SettingsStore,
    private val mapping: MappingRepository,
    private val localLibrary: LocalLibraryRepository,
    @DownloadClient private val client: OkHttpClient,
    private val serverStore: com.rommmobile.app.core.network.ServerStore,
    private val auth: Provider<AuthRepository>,
    private val log: FileLogger,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _progress = MutableStateFlow<Map<Long, DownloadProgress>>(emptyMap())
    val progress: StateFlow<Map<Long, DownloadProgress>> = _progress.asStateFlow()

    private val _finishedEvents = MutableStateFlow<Pair<Long, TaskOutcome>?>(null)
    /** Last finished task; observed by the UI to toast "saved to ROMs/snes". */
    val finishedEvents: StateFlow<Pair<Long, TaskOutcome>?> = _finishedEvents.asStateFlow()

    private val control = DownloadControl(scope)
    private val requestLock = Mutex()
    // Manual retries and new enqueues share one check-and-insert critical section.
    internal val queueLock = Mutex()
    private var recovered = false
    private val parts get() = File(context.cacheDir, "downloads")

    // WorkManager and the boot receiver can both race Application.onCreate.
    // Never reset a task already started by this process.
    private suspend fun recoverOnce() {
        if (recovered) return
        dao.requeueInterrupted()
        recovered = true
    }

    /** Called at process start: anything that was mid-flight is queued again from its byte offset. */
    fun resumeAfterProcessStart() {
        scope.launch(Dispatchers.IO) {
            control.locked {
                recoverOnce()
                pruneDownloadParts(parts, control::contains) { id -> dao.byId(id)?.state?.isTerminal == false }
            }
            pruneStagingLeftovers()
            pruneProofs()
            if (dao.countOpen() > 0) kick()
        }
    }

    private suspend fun pruneProofs() {
        try {
            queueLock.withLock { localLibrary.proofs.prune(dao::replacementTickets) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            log.w("Download", "Could not clean up replacement records")
        }
    }

    /**
     * A process death mid-move can leave `.name.rommpart` or `.romm-<id>.tmp` behind in the
     * frontend folders. They are hidden, but they still waste space and confuse a rescan.
     */
    private suspend fun pruneStagingLeftovers() {
        val gw = runCatching { mapping.gateway() }.getOrNull() ?: return
        val open = dao.observeOpen().first().map { ".romm-" + it.id + ".tmp" }.toSet()
        val now = System.currentTimeMillis()
        for (m in mapping.observeAll().first()) {
            val entries = runCatching { gw.stagingEntries(m.relDir) }.getOrNull() ?: continue
            for (e in entries) {
                if (e.isAbandonedStaging(open, now) && runCatching { gw.delete(m.relDir, e.name) }.getOrDefault(false)) {
                    log.i("Download", "removed leftover ${m.relDir}/${e.name}")
                }
            }
        }
    }

    /** Persist the preference even if Settings leaves the composition mid-write. */
    fun setWifiOnly(enabled: Boolean) = control.command {
        settings.setWifiOnly(enabled)
        if (!networkUsable(enabled)) control.stopAndWait(control.activeIds(), DownloadState.PENDING)
        if (dao.countOpen() > 0) kick()
    }

    /** KEEP alone can't relax the constraints of an existing offline request. */
    fun kick() {
        scope.launch(Dispatchers.IO) {
            try {
                requestLock.withLock { scheduleWorker() }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                log.w("Download", "worker scheduling failed: ${e.javaClass.simpleName}")
            }
        }
    }

    private suspend fun scheduleWorker() {
        val type = downloadNetwork(settings.snapshot().wifiOnly)
        val manager = WorkManager.getInstance(context)
        val active = manager.getWorkInfosForUniqueWorkFlow(WORK_NAME).first().firstOrNull { !it.state.isFinished }
        fun request(existingId: UUID? = null) = OneTimeWorkRequestBuilder<DownloadWorker>()
            .apply { if (existingId != null) setId(existingId) }
            .setConstraints(Constraints.Builder().setRequiredNetworkType(type).build())
            .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .addTag(WORK_TAG)
            .build()
        if (active != null) {
            if (active.constraints.requiredNetworkType == type) return
            // Await persistence before a subsequent preference change reads it.
            try {
                if (manager.updateWork(request(active.id)).get() != WorkManager.UpdateResult.NOT_APPLIED) return
            } catch (e: java.util.concurrent.ExecutionException) {
                // The old request can finish and be pruned between the query and update.
                log.w("Download", "constraint update failed: ${e.javaClass.simpleName}")
            }
        }
        manager.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request()).await()
    }

    // KEEP can ignore a kick between the last Room count and WorkManager
    // recording success. Watch this one worker until it leaves RUNNING.
    internal fun recheckAfterDrain(id: UUID) {
        scope.launch(Dispatchers.IO) {
            try {
                val states = WorkManager.getInstance(context).getWorkInfoByIdFlow(id).map { it?.state }
                if (needsNewWorker(states) { dao.countOpen() > 0 }) kick()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                log.w("Download", "queue recheck failed: ${e.javaClass.simpleName}")
            }
        }
    }

    // A worker can be stopped after a file commits. Carry that completion into
    // its replacement and consume it once, only when the queue drains.
    private val completionPending = AtomicBoolean()
    internal fun takeCompletion() = completionPending.getAndSet(false)

    /**
     * Runs tasks until the queue has nothing runnable. Returns true when drained, false when
     * items remain PENDING because the network went away (the worker then retries later).
     */
    suspend fun runUntilIdle(onSummary: suspend (QueueSummary) -> Unit): Boolean = control.worker {
        control.locked { recoverOnce() }
        var firstBatch = true
        while (true) {
            currentCoroutineContext().ensureActive()
            val launched = fillSlots(firstBatch) ?: break
            if (launched > 0) firstBatch = false
            val open = dao.countOpen()
            if (open == 0 && control.size == 0) break
            onSummary(summary())
            delay(1_000)
        }
        dao.countOpen() == 0
    }

    /** Starts as many pending tasks as concurrency allows. Null = network not usable now. */
    private suspend fun fillSlots(firstBatch: Boolean): Int? {
        val s = settings.snapshot()
        if (!networkUsable(s.wifiOnly)) {
            control.interruptTransfers()
            return null
        }
        val free = s.concurrency - control.size
        if (free <= 0) return 0
        // A worker can wake up without an Activity, or lose its LAN mid-transfer.
        // Reuse the foreground LAN-first policy once per batch, including retries
        // after abrupt EOF (an IOException, not necessarily a SocketException).
        if (!serverStore.config.value.remoteUrl.isNullOrBlank()) {
            val next = dao.nextPending(free).filterNot { control.contains(it.id) }
            if (next.isEmpty()) return 0
            if (firstBatch || next.any { it.error != null }) {
                auth.get().selectEndpoint()
                if (!networkUsable(settings.snapshot().wifiOnly)) return if (control.size == 0) null else 0
            }
        }
        // The probe and the first Room query can suspend. Select and register
        // the actual jobs together, after any commands that arrived meanwhile.
        return control.locked {
            if (!networkUsable(settings.snapshot().wifiOnly)) return@locked 0
            // A finishing job may disappear from running during the query.
            val busy = control.activeIds()
            val ready = dao.nextPending(free).filterNot { it.id in busy }
            currentCoroutineContext().ensureActive()
            for (e in ready) launchTask(e)
            ready.size
        }
    }

    private fun launchTask(entity: DownloadEntity) {
        val task = DownloadTask(context, client, serverStore, dao, mapping, localLibrary, log) { p -> _progress.update { it + (p.id to p) } }
        control.start(entity.id, task::requestStop) {
            val outcome = task.run(entity)
            handleOutcome(entity, outcome)
        }
    }

    private suspend fun handleOutcome(entity: DownloadEntity, outcome: TaskOutcome) {
        when (outcome) {
            TaskOutcome.Completed -> {
                if (entity.replacementJson != null) localLibrary.proofs.discard(ReplacementTicket(entity.romId, entity.createdAt))
                completionPending.set(true)
                _progress.update { it - entity.id }
            }
            TaskOutcome.Interrupted -> {
                dao.scheduleRetry(entity.id, 0, null)
                _progress.update { it - entity.id }
            }
            TaskOutcome.Paused -> { dao.setState(entity.id, DownloadState.PAUSED); _progress.update { it - entity.id } }
            TaskOutcome.Cancelled -> { dao.setState(entity.id, DownloadState.CANCELLED); _progress.update { it - entity.id } }
            TaskOutcome.Deferred -> {
                // Connection lost. With the network still up this is the server refusing or
                // dropping us, so it needs a back-off: without one the scheduler would relaunch
                // the same task every second forever and the queue would never end.
                val fresh = dao.byId(entity.id)
                val netUp = networkUsable(settings.snapshot().wifiOnly)
                when {
                    !netUp -> dao.scheduleRetry(entity.id, System.currentTimeMillis() + 30_000, "offline")
                    (fresh?.attempt ?: 0) < MAX_NETWORK_ATTEMPTS -> {
                        dao.bumpAttempt(entity.id)
                        val backoff = BACKOFF_MS.getOrElse(fresh?.attempt ?: 0) { BACKOFF_MS.last() }
                        dao.scheduleRetry(entity.id, System.currentTimeMillis() + backoff, "network")
                    }
                    else -> dao.setState(entity.id, DownloadState.FAILED, "network")
                }
                _progress.update { it - entity.id }
            }
            is TaskOutcome.Failed -> {
                val fresh = dao.byId(entity.id) ?: return
                if (outcome.retryable && fresh.attempt < MAX_ATTEMPTS) {
                    dao.bumpAttempt(entity.id)
                    val backoff = BACKOFF_MS.getOrElse(fresh.attempt) { BACKOFF_MS.last() }
                    // Stays PENDING but invisible to nextPending() until the back-off elapses.
                    dao.scheduleRetry(entity.id, System.currentTimeMillis() + backoff, outcome.message)
                    log.w("Download", "retry ${entity.fileName} in ${backoff}ms (${outcome.message})")
                    _progress.update { it - entity.id }
                } else {
                    dao.setState(entity.id, DownloadState.FAILED, outcome.message)
                    _progress.update { it + (entity.id to DownloadProgress(entity.id, fresh.downloadedBytes, fresh.totalBytes, 0, DownloadState.FAILED)) }
                }
            }
        }
        _finishedEvents.value = entity.id to outcome
    }

    private suspend fun summary(): QueueSummary {
        val open = dao.observeOpen().first()
        val active = open.filter { it.state.isActive }
        val pending = open.count { it.state == DownloadState.PENDING }
        val current = active.firstOrNull()
        val p = current?.let { _progress.value[it.id] }
        return QueueSummary(
            activeCount = active.size,
            pendingCount = pending,
            currentTitle = current?.title,
            currentPercent = p?.percent ?: 0,
            totalBytesPerSecond = _progress.value.values.sumOf { it.bytesPerSecond },
        )
    }

    /* ---------------- user actions ---------------- */

    // A running task is never job-cancelled: requestStop() aborts its HTTP call and lets it
    // unwind on a live coroutine, so the resulting state actually reaches the database.

    private suspend fun stop(ids: List<Long>, reason: DownloadState) {
        control.stopAndWait(ids, reason)
        // A task can finish installing or enter retry back-off while the
        // command is arriving. Respect the final state, not the menu snapshot.
        for (id in ids) {
            val state = dao.byId(id)?.state ?: continue
            if (!state.isTerminal && state != reason) dao.setState(id, reason)
            if (reason == DownloadState.CANCELLED && (!state.isTerminal || state == DownloadState.CANCELLED)) {
                discardDownloadPart(parts, id)
            }
        }
    }

    fun pause(id: Long) = control.command { stop(listOf(id), DownloadState.PAUSED) }

    fun resume(id: Long) = control.command {
        if (dao.byId(id)?.state != DownloadState.PAUSED) return@command
        dao.scheduleRetry(id, 0, null)
        kick()
    }

    fun cancel(id: Long) = control.command { stop(listOf(id), DownloadState.CANCELLED) }

    fun retry(id: Long) = control.command {
        queueLock.withLock {
            val e = dao.byId(id) ?: return@command
            if (e.state != DownloadState.FAILED && e.state != DownloadState.CANCELLED) return@command
            // A terminal row may be visible just before the old progress update.
            control.awaitCompletion(id)
            if (dao.hasOpenForRom(e.romId) || dao.hasOpenTarget(e.targetRelDir, e.fileName)) {
                dao.setState(id, DownloadState.FAILED, "duplicate_rom")
                return@command
            }
            dao.upsert(e.copy(state = DownloadState.PENDING, error = null, attempt = 0, notBefore = 0, updatedAt = System.currentTimeMillis()))
        }
        _progress.update { it - id }
        kick()
    }

    fun remove(id: Long) = control.command {
        control.stopAndWait(listOf(id), DownloadState.CANCELLED)
        dao.delete(id)
        discardDownloadPart(parts, id)
        _progress.update { it - id }
    }

    fun pauseAll() = control.command {
        control.stopAndWait(control.activeIds(), DownloadState.PAUSED)
        dao.pauseAllOpen()
    }

    fun resumeAll() = control.command {
        dao.resumeAllPaused()
        kick()
    }

    fun cancelAll() = control.command {
        stop(dao.observeOpen().first().map { it.id }, DownloadState.CANCELLED)
    }

    fun clearFinished() = control.command {
        dao.clearFinished()
        pruneProofs()
        pruneDownloadParts(parts, control::contains) { id -> dao.byId(id) != null }
        _progress.update { m -> m.filterValues { !it.state.isTerminal } }
    }

    fun clearFailedFromProgress(id: Long) { _progress.update { it - id } }

    /** True when the current default network satisfies the user's Wi-Fi-only choice. */
    fun networkUsable(wifiOnly: Boolean): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            // LAN-only networks (no internet validation) are still fine for a local server.
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return false
        }
        if (!wifiOnly) return true
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    companion object {
        const val WORK_NAME = "romm-downloads"
        const val WORK_TAG = "downloads"
        const val MAX_ATTEMPTS = 3
        /** Connection drops get more patience than hard errors: the server may be rebooting. */
        const val MAX_NETWORK_ATTEMPTS = 8
        private val BACKOFF_MS = longArrayOf(2_000, 8_000, 30_000)
    }
}

/** Serialize queue commands and the final task selection. Neither transfer IO
 * nor its outcome takes this lock, so a stop can safely await the job here. */
internal class DownloadControl(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private class Running(val job: Job, val stop: (DownloadState) -> Unit)
    private val running = ConcurrentHashMap<Long, Running>()
    private val lock = Mutex()
    private val owner = Mutex()
    val size get() = running.size
    fun contains(id: Long) = running.containsKey(id)
    fun activeIds() = HashSet(running.keys)
    suspend fun awaitCompletion(id: Long) { running[id]?.job?.join() }

    suspend fun <T> locked(block: suspend () -> T): T = lock.withLock { block() }

    // Tasks have their own scope so that their final DB writes can complete.
    // Keep a replacement worker out until the previous owner has settled them.
    suspend fun <T> worker(block: suspend () -> T): T = owner.withLock {
        try {
            currentCoroutineContext().ensureActive()
            block()
        } finally {
            if (size > 0) withContext(NonCancellable) { interruptTransfers() }
        }
    }

    suspend fun interruptTransfers() = locked { stopAndWait(activeIds(), DownloadState.PENDING) }

    // Take a place in line before dispatching. Two consecutive taps must not
    // be reordered by the IO pool.
    fun command(block: suspend () -> Unit) = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        locked { withContext(dispatcher) { block() } }
    }

    fun start(id: Long, stop: (DownloadState) -> Unit, run: suspend () -> Unit) {
        val job = scope.launch(dispatcher, start = CoroutineStart.LAZY) { run() }
        val active = Running(job, stop)
        running[id] = active
        job.invokeOnCompletion { running.remove(id, active) }
        job.start()
    }

    suspend fun stopAndWait(ids: Collection<Long>, reason: DownloadState) {
        val targets = ids.mapNotNull { running[it] }
        targets.forEach { it.stop(reason) }
        targets.forEach { it.job.join() }
    }
}

internal fun downloadNetwork(wifiOnly: Boolean) = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED

internal suspend fun needsNewWorker(
    states: kotlinx.coroutines.flow.Flow<WorkInfo.State?>,
    pending: suspend () -> Boolean,
): Boolean = states.first { it != WorkInfo.State.RUNNING } == WorkInfo.State.SUCCEEDED && pending()

internal fun discardDownloadPart(dir: File, id: Long) {
    val part = File(dir, "$id.part")
    part.delete()
    part.resumeTag.delete()
}

internal suspend fun pruneDownloadParts(dir: File, running: (Long) -> Boolean, keep: suspend (Long) -> Boolean) {
    val ids = dir.list()?.mapNotNull { name ->
        val part = name.removeSuffix(".etag")
        if (part.endsWith(".part")) part.removeSuffix(".part").toLongOrNull() else null
    }?.toSet() ?: return
    for (id in ids) {
        if (!running(id) && (!File(dir, "$id.part").exists() || !keep(id))) discardDownloadPart(dir, id)
    }
}
