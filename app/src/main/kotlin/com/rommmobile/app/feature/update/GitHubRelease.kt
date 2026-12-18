package com.rommmobile.app.feature.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

internal const val REPOSITORY = "pippopapera/RomMMobile"
private const val APK = "RomMMobile.apk"
private const val MAX_APK_BYTES = 100L * 1024 * 1024
private val json = Json { ignoreUnknownKeys = true }

@Serializable
private data class Release(
    @SerialName("tag_name") val tag: String,
    val draft: Boolean,
    val prerelease: Boolean,
    val assets: List<Asset>,
)

@Serializable
private data class Asset(val name: String, val state: String, val size: Long, val digest: String? = null)

internal data class AppUpdate(val version: String, val url: String, val size: Long, val sha256: String)

internal class InvalidUpdate : Exception()

/** The project publishes stable vMAJOR.MINOR.PATCH tags. Never follow URLs supplied in release notes. */
internal fun parseUpdate(body: String, installed: String): AppUpdate? {
    val release = json.decodeFromString<Release>(body)
    if (release.draft || release.prerelease) return null
    val version = release.tag.removePrefix("v")
    fun components(value: String): List<Int> {
        val parts = value.split('.')
        require(parts.size == 3 && parts.all { it.matches(Regex("0|[1-9][0-9]*")) })
        return parts.map { it.toInt() }
    }
    val comparison = components(version).zip(components(installed)) { a, b -> a.compareTo(b) }
    if ((comparison.firstOrNull { it != 0 } ?: 0) <= 0) return null
    val asset = release.assets.singleOrNull { it.name == APK && it.state == "uploaded" } ?: throw InvalidUpdate()
    val digest = asset.digest ?: throw InvalidUpdate()
    if (asset.size !in 1..MAX_APK_BYTES || !digest.matches(Regex("sha256:[0-9a-f]{64}"))) throw InvalidUpdate()
    return AppUpdate(version, "https://github.com/$REPOSITORY/releases/download/${release.tag}/$APK",
        asset.size, digest.substringAfter(':'))
}

/** Limit bytes while streaming, including for chunked responses. */
internal fun AppUpdate.copyVerified(input: InputStream, output: OutputStream, progress: (Int) -> Unit) {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(32 * 1024)
    var total = 0L
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        total += count
        if (total > size) throw InvalidUpdate()
        digest.update(buffer, 0, count)
        output.write(buffer, 0, count)
        progress((total * 100 / size).toInt())
    }
    if (total != size || digest.digest().toHexString() != sha256) throw InvalidUpdate()
}
