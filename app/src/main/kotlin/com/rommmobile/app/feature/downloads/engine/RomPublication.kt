package com.rommmobile.app.feature.downloads.engine

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext

// At most five simultaneous tasks. Claim the whole set together so archives with reversed
// member order never deadlock. No monitor is held across I/O or a coroutine suspension.
private val publishing = HashMap<String, CompletableDeferred<Unit>>()

internal suspend inline fun <T> withRomPublication(
    dir: String, names: List<String>, whileWaiting: () -> Unit, publish: () -> T,
): T {
    val parent = dir.trim('/').lowercase()
    val paths = names.mapTo(HashSet()) { "$parent/${it.lowercase()}" }
    val done = CompletableDeferred<Unit>()
    while (true) {
        val busy = synchronized(publishing) {
            val owner = paths.firstNotNullOfOrNull { publishing[it] }
            if (owner == null) for (path in paths) publishing[path] = done
            owner
        } ?: break
        // A queue pause sets a flag, not Job.cancel(). Observe it even during a long SAF copy.
        while (!busy.isCompleted) {
            whileWaiting()
            withTimeoutOrNull(250L) { busy.await() }
        }
    }
    try {
        coroutineContext.ensureActive()
        return publish()
    } finally {
        synchronized(publishing) { for (path in paths) publishing.remove(path) }
        done.complete(Unit)
    }
}
