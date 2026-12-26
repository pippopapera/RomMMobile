package com.rommmobile.app.core.design

import android.graphics.ImageDecoder
import android.os.Build
import android.os.SystemClock
import coil3.Extras
import coil3.intercept.Interceptor
import coil3.network.HttpException
import coil3.request.CachePolicy
import coil3.request.ImageResult
import java.io.EOFException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class CoverAttempt {
    INITIAL, RETRY, LAST_RETRY, REPAIR;

    fun next(failure: Throwable): CoverAttempt? {
        if (this == LAST_RETRY || this == REPAIR || failure is CancellationException || failure is Error) return null
        val cachedFailure = when (failure) {
            is HttpException -> failure.response.code == 404
            // BitmapFactory returns null on corrupt bytes, which Coil reports as
            // IllegalStateException. The platform decoder can throw DecodeException.
            is IllegalStateException, is IllegalArgumentException, is EOFException -> true
            else -> Build.VERSION.SDK_INT >= 28 && failure is ImageDecoder.DecodeException
        }
        return when {
            cachedFailure -> REPAIR
            this == INITIAL -> RETRY
            else -> LAST_RETRY
        }
    }
}

internal val repairCover = Extras.Key(false)

/** Only explicit repairs enter this gate. A cell leaving during its delay never
 * claims a slot. Cancellation during a request releases it for the next visible cell.
 */
internal class CoverRepairGate(
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val ttl: Long = 60_000L,
    private val capacity: Int = 256,
) {
    private val active = HashMap<String, CompletableDeferred<Boolean>>()
    private val finished = LinkedHashMap<String, Long>(16, 0.75f, true)

    suspend fun <T> run(url: String, load: suspend (bypass: Boolean) -> T): T {
        while (true) {
            currentCoroutineContext().ensureActive()
            var owner = false
            val ticket = synchronized(this) {
                val last = finished[url]
                when {
                    last != null && now() - last in 0L until ttl -> null
                    url in active -> active.getValue(url)
                    active.size >= capacity -> null
                    else -> CompletableDeferred<Boolean>().also {
                        active[url] = it
                        owner = true
                    }
                }
            }
            if (ticket == null) return load(false)
            if (!owner) {
                if (ticket.await()) return load(false)
                // Only a cancelled owner makes its slot available again.
                continue
            }
            var cancelled = false
            try {
                return load(true)
            } catch (c: CancellationException) {
                cancelled = true
                throw c
            } finally {
                synchronized(this) {
                    active.remove(url)
                    if (!cancelled) {
                        finished[url] = now()
                        if (finished.size > capacity) finished.remove(finished.keys.first())
                    }
                }
                ticket.complete(!cancelled)
            }
        }
    }
}

/** Keep the same disk key. One request replaces the bad response, and peers
 * waiting for the same URL can then decode it at their own requested sizes.
 */
internal class CoverRepairInterceptor : Interceptor {
    private val gate = CoverRepairGate()

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        if (request.extras[repairCover] != true) return chain.proceed()
        val url = request.data as? String ?: return chain.proceed()
        return gate.run(url) { bypass ->
            val builder = request.newBuilder()
            if (bypass) builder.diskCachePolicy(CachePolicy.WRITE_ONLY)
            else builder.diskCachePolicy(CachePolicy.READ_ONLY).networkCachePolicy(CachePolicy.DISABLED)
            chain.withRequest(builder.build()).proceed()
        }
    }
}
