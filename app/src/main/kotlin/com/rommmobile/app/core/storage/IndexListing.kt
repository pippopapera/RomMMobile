package com.rommmobile.app.core.storage

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption

/** One freshly published file. Ordinary scans already have this metadata in their listing. */
internal fun FileGateway.infoForIndex(dir: String, name: String): FileInfo? {
    if (!validIndexedPath(dir, name)) return null
    val direct = root as? StorageRoot.Direct
        ?: return listForIndex(dir).singleOrNull { it.name == name }
    val file = File(File(direct.path, dir), name)
    if (Files.isSymbolicLink(file.toPath())) return null
    val isDir = file.isDirectory
    if (!isDir && !file.isFile) return null
    return FileInfo(name, isDir, if (isDir) 0 else file.length(), file.lastModified())
}

/** Reading a missing subfolder is conclusive only while the configured volume is available. */
internal fun FileGateway.listForIndex(relDir: String): List<FileInfo> {
    val direct = root as? StorageRoot.Direct
    val entries = try {
        list(relDir)
    } catch (failure: IOException) {
        // A regular file can replace the mapped folder. An unreadable folder must keep its index.
        if (direct == null || relDir.isEmpty() ||
            !Files.isRegularFile(File(direct.path, relDir).toPath(), LinkOption.NOFOLLOW_LINKS)
        ) throw failure
        emptyList()
    }
    if (entries.isEmpty() && direct != null && !File(direct.path).isDirectory) {
        throw IOException("ROM root unavailable")
    }
    return entries
}
