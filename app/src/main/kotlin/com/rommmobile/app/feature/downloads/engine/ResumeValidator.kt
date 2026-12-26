package com.rommmobile.app.feature.downloads.engine

import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64

internal val File.resumeTag: File get() = File(parentFile, "$name.etag")

// Only strong, header-safe entity tags can be sent in If-Range (RFC 9110 §13.1.5).
private fun strongTag(tag: String?): String? = tag?.takeIf {
    it.length in 2..1024 && it.first() == '"' && it.last() == '"' &&
        (1 until it.lastIndex).all { i -> it[i] in '!'..'~' && it[i] != '"' }
}

/**
 * An archive's server hash usually describes its contents, not its HTTP bytes.
 * Bind the partial file to the representation, not just the offset or file size.
 * The marker lives in the same private cache and never contains the URL itself.
 */
internal class ResumeValidator(private val part: File, url: String, private val checksFile: Boolean) {
    private val marker = part.resumeTag
    private val key by lazy {
        Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        ) + "\n"
    }
    private var sent: String? = null

    fun configure(builder: Request.Builder, bytes: Long): Long {
        if (bytes <= 0L) return 0L
        if (!checksFile) {
            val stored = try {
                if (marker.length() !in 1..1100) return 0L
                marker.readText()
            } catch (_: IOException) {
                return 0L
            }
            if (!stored.startsWith(key)) return 0L
            val tag = strongTag(stored.substring(key.length)) ?: return 0L
            builder.header("If-Range", tag)
            sent = tag
        }
        builder.header("Range", "bytes=$bytes-").header("Accept-Encoding", "identity")
        return bytes
    }

    // OkHttp removes Content-Encoding on transparent decompression. Any other
    // coding still visible on a successful response would be written as is.
    fun matches(status: Int, tag: String?, encoding: String? = null): Boolean {
        if ((status == 200 || status == 206) && encoding != null && !encoding.equals("identity", true)) return false
        return sent == null || (status != 206 && status != 416) || tag == sent
    }

    // Called after truncating the old part, before writing the first new byte.
    // Never let an interrupted full response inherit the previous validator.
    fun replace(tag: String?) {
        if (marker.exists() && !marker.delete()) throw IOException("range_reset")
        if (!checksFile) strongTag(tag)?.let { marker.writeText(key + it) }
    }
}
