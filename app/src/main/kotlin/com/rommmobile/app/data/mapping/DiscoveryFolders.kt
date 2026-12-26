package com.rommmobile.app.data.mapping

import com.rommmobile.app.core.storage.FileInfo
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.core.storage.normalizeFolderName
import kotlinx.coroutines.CancellationException

/**
 * One sequential discovery only. Keep names in provider order, including ties,
 * not file metadata, SAF document IDs or a gateway that could outlive a mount.
 */
internal class DiscoveryFolders {
    private var current: DirectoryNames? = null

    fun at(root: StorageRoot, list: () -> List<FileInfo>): DirectoryNames {
        current?.takeIf { it.root == root }?.let { return it }
        current = null
        // A failed or partial listing must never become an empty snapshot.
        val names = list().mapNotNull { if (it.isDirectory) it.name else null }
        return DirectoryNames(root, names).also { current = it }
    }

    class DirectoryNames(val root: StorageRoot, private val names: List<String>) {
        private val exact by lazy(LazyThreadSafetyMode.NONE) { names.toHashSet() }
        private val normalized by lazy(LazyThreadSafetyMode.NONE) { names.map(::normalizeFolderName) }

        operator fun contains(name: String): Boolean = name in exact

        /** Shared storage and document lookups ignore case: another spelling is the same folder. */
        fun hasAnySpelling(name: String): Boolean = name in exact || names.any { it.equals(name, ignoreCase = true) }

        fun matching(aliases: Set<String>): List<String> =
            names.filterIndexed { index, _ -> normalized[index] in aliases }
    }
}

/** The snapshot can predate a folder created during the same discovery: confirm an absence. */
internal inline fun stillListed(name: String, snapshot: DiscoveryFolders.DirectoryNames, list: () -> List<FileInfo>): Boolean =
    snapshot.hasAnySpelling(name) || list().any { it.isDirectory && it.name.equals(name, ignoreCase = true) }

private fun List<FileInfo>.fileCount(): Int =
    count { !it.name.equals("systeminfo.txt", ignoreCase = true) }

/** Skip confirmed disappearances. Propagate read errors so a partial scan cannot pick a winner. */
internal fun discoveryCandidates(hits: List<String>, list: (String) -> List<FileInfo>?): List<FolderCandidate> =
    hits.mapNotNull { name -> list(name)?.let { FolderCandidate(name, it.fileCount()) } }

/** An unavailable directory has no reliable count. Zero is a valid result of a successful listing. */
internal fun readFolderCount(list: () -> List<FileInfo>): Int? = try {
    list().fileCount()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}
