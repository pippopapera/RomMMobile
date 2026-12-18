package com.rommmobile.app.feature.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.rommmobile.app.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject

internal class AppUpdater @Inject constructor(@param:ApplicationContext private val context: Context) {
    // Separate from the server clients: no RomM tokens, host rewriting, cookies or Cloudflare headers.
    private val http by lazy {
        OkHttpClient.Builder()
            .followSslRedirects(false)
            .callTimeout(90, TimeUnit.SECONDS)
            .addNetworkInterceptor { chain ->
                val url = chain.request().url
                if (!url.isHttps || url.port != 443 || url.host !in setOf(
                        "api.github.com", "github.com", "release-assets.githubusercontent.com",
                        "objects.githubusercontent.com",
                    )
                ) throw IOException("Unexpected release host")
                chain.proceed(chain.request())
            }.build()
    }

    // Both callers run on Dispatchers.IO. Cancel the socket even during a blocking read.
    private suspend fun <T> get(url: String, read: (ResponseBody) -> T): T {
        val request = Request.Builder().url(url)
            .header("User-Agent", "RomMMobile/" + BuildConfig.VERSION_NAME)
            .build()
        val call = http.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            continuation.resumeWith(runCatching {
                call.execute().use { response ->
                    if (!response.isSuccessful) throw IOException("GitHub HTTP " + response.code)
                    read(response.body)
                }
            })
        }
    }

    suspend fun check(): AppUpdate? = withContext(Dispatchers.IO) {
        // Keep a handed-off file alive while Android reads it. Reclaim stale downloads later.
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        File(context.cacheDir, "updates").listFiles()?.forEach {
            if (it.lastModified() < cutoff) it.delete()
        }
        get("https://api.github.com/repos/$REPOSITORY/releases/latest") {
            parseUpdate(it.string(), BuildConfig.VERSION_NAME)
        }
    }

    suspend fun download(update: AppUpdate, progress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        directory.listFiles()?.forEach { it.delete() }
        val file = File.createTempFile("update-", ".apk", directory)
        try {
            get(update.url) { body ->
                file.outputStream().use { output ->
                    update.copyVerified(body.byteStream(), output) { percent ->
                        ensureActive()
                        progress(percent)
                    }
                }
            }
            ensureActive()
            verifyPackage(file, update.version)
            file
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    // PackageManager reads the signing certificates from the archive. Android verifies them again
    // when the user confirms the update. Never offer a different app or a downgrade.
    @Suppress("DEPRECATION")
    private fun verifyPackage(file: File, version: String) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val installed = pm.getPackageInfo(context.packageName, flags)
        val candidate = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: throw InvalidUpdate()
        fun PackageInfo.signers() = if (Build.VERSION.SDK_INT >= 28) {
            signingInfo?.apkContentsSigners.orEmpty().toSet()
        } else {
            signatures.orEmpty().toSet()
        }
        val signers = installed.signers()
        if (candidate.packageName != context.packageName || candidate.versionName != version ||
            PackageInfoCompat.getLongVersionCode(candidate) <= PackageInfoCompat.getLongVersionCode(installed) ||
            signers.isEmpty() || candidate.signers() != signers
        ) throw InvalidUpdate()
    }
}
