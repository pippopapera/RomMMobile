package com.rommmobile.app.feature.downloads.engine

import com.rommmobile.app.data.db.DownloadKind
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** Repeating a Range request against this payload would just hit EOF again. */
internal class InvalidDownload(val code: String) : IOException(code)

private fun expectsHtml(kind: DownloadKind, name: String): Boolean =
    kind == DownloadKind.ROM && name.substringAfterLast('.', "").lowercase() in setOf("htm", "html", "xhtml")

internal fun checkContentType(status: Int, type: String?, kind: DownloadKind, name: String) {
    // A valid 416 can complete an earlier transfer. Its HTML error body isn't file data.
    if (status != 200 && status != 206) return
    val mime = type?.substringBefore(';')?.trim()?.lowercase()
    if ((mime == "text/html" || mime == "application/xhtml+xml") && !expectsHtml(kind, name))
        throw InvalidDownload("html_response")
}

private val htmlStart = Regex("""^\uFEFF?\s*(?:<!doctype\s+html\b|<html(?:\s|>))""", RegexOption.IGNORE_CASE)

/** Also covers resumed files and proxies serving sign-in pages as application/octet-stream. */
internal fun checkDownloadedFile(file: File, kind: DownloadKind, name: String) {
    if (!expectsHtml(kind, name)) {
        val prefix = ByteArray(512)
        val count = file.inputStream().use { it.read(prefix) }
        if (count > 0 && htmlStart.containsMatchIn(String(prefix, 0, count, Charsets.UTF_8)))
            throw InvalidDownload("html_response")
    }
    if (!Extractor.isZip(name)) return

    // ZipInputStream silently returns no entries on arbitrary bytes and accepts a missing
    // central directory. Validate the structure even when keeping an arcade or BIOS ZIP.
    // Only read a byte of the first useful member here. Don't decompress every disc twice.
    val readable = try {
        ZipFile(file, Charsets.ISO_8859_1).use { archive ->
            archive.entries().asSequence().any { entry ->
                !entry.isDirectory && entry.size > 0 && archiveMemberName(entry.name) != null &&
                    archive.getInputStream(entry).use { it.read() >= 0 }
            }
        }
    } catch (_: IOException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }
    if (!readable) throw InvalidDownload("invalid_archive")
}

internal fun archiveMemberName(raw: String): String? {
    val n = raw.replace('\\', '/').trimStart('/')
    if (n.isEmpty() || n.startsWith("__MACOSX/") || n.split('/').any { it == ".." || it == "." }) return null
    if (n.substringAfterLast('/') == ".DS_Store" || n.substringAfterLast('/').startsWith("._")) return null
    return n
}
