package com.rommmobile.app.data.repo

import com.rommmobile.app.core.storage.FileInfo
import com.rommmobile.app.data.db.ReplacementTicket
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest

/** Reuse the live checks, including the provider's single listing. Do not read ROM contents. */
internal class ReplacementEvidence {
    private val files = ArrayList<String>()

    fun include(relative: String, info: FileInfo, owned: Boolean) {
        files += "${relative.length}:$relative:$owned:${info.isDirectory}:${info.sizeBytes}:${info.lastModified}"
    }

    fun digest(): ByteArray {
        val ordered = files.sorted().joinToString("\n")
        return MessageDigest.getInstance("SHA-256").digest(ordered.toByteArray())
    }
}

/**
 * One private digest per confirmed replacement. The immutable queue coordinates survive
 * retries and a downgrade to a reader that only understands the original replacement JSON.
 * The queue lock serializes saving before insert with cleanup. Failed and cancelled rows are
 * still eligible for manual retry. A missing file means a legacy approval, a damaged one fails.
 */
internal class ReplacementProofs(private val directory: File) {
    private fun path(ticket: ReplacementTicket) = File(directory, "${ticket.romId}-${ticket.createdAt}")

    fun save(ticket: ReplacementTicket, evidence: ReplacementEvidence) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot save replacement details")
        val target = path(ticket)
        val pending = File(directory, target.name + ".new")
        try {
            pending.outputStream().use { out ->
                out.write(evidence.digest())
                out.fd.sync()
            }
            Files.move(pending.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally { pending.delete() }
    }

    fun check(ticket: ReplacementTicket, inspect: (ReplacementEvidence?) -> Installation): Installation {
        val file = path(ticket)
        val expected = try {
            if (Files.notExists(file.toPath())) null else {
                if (file.length() != 32L) return Installation.Ambiguous
                file.readBytes()
            }
        } catch (_: IOException) {
            return Installation.Ambiguous
        } catch (_: SecurityException) {
            return Installation.Ambiguous
        }
        if (expected == null) return inspect(null)
        val current = ReplacementEvidence()
        val result = inspect(current)
        return if (expected.contentEquals(current.digest())) result else Installation.Ambiguous
    }

    fun discard(ticket: ReplacementTicket) {
        runCatching { path(ticket).delete() }
    }

    suspend fun prune(remaining: suspend () -> List<ReplacementTicket>) {
        val files = directory.listFiles() ?: return
        if (files.isEmpty()) return
        val live = remaining().mapTo(HashSet(), ::path)
        val record = Regex("""[0-9]+-[0-9]+(?:\.new)?""")
        for (file in files) if (file !in live && record.matches(file.name) && file.isFile) file.delete()
    }
}
