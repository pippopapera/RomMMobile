package com.rommmobile.app.core.storage

import android.os.StatFs
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.BasicFileAttributes

class DirectFileGateway(override val root: StorageRoot.Direct) : FileGateway {

    private val rootFile = File(root.path)

    private fun dir(relDir: String): File = if (relDir.isEmpty()) rootFile else File(rootFile, relDir)

    override fun exists(relDir: String, name: String): Boolean = File(dir(relDir), name).exists()

    override fun list(relDir: String): List<FileInfo> = entries(relDir, staging = false)

    override fun listExisting(relDir: String): List<FileInfo>? {
        val result = list(relDir)
        if (result.isEmpty() && !dir(relDir).isDirectory) {
            if (rootFile.isDirectory && Files.notExists(dir(relDir).toPath())) return null
            throw IOException("Cannot verify directory: $relDir")
        }
        return result
    }

    override fun ownedFolderContents(relDir: String): List<FileInfo>? {
        val folder = dir(relDir)
        if (folder.canonicalFile.toPath() != rootFile.canonicalFile.toPath().resolve(relDir)) return null
        val children = folder.listFiles() ?: return null
        return children.map { file ->
            val attrs = Files.readAttributes(
                file.toPath(), BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS,
            )
            if (!attrs.isRegularFile) return null
            FileInfo(file.name, false, attrs.size(), attrs.lastModifiedTime().toMillis())
        }
    }

    override fun stagingEntries(relDir: String): List<FileInfo> = entries(relDir, staging = true)

    private fun entries(relDir: String, staging: Boolean): List<FileInfo> {
        val d = dir(relDir)
        if (staging && !d.canonicalFile.toPath().startsWith(rootFile.canonicalFile.toPath())) return emptyList()
        val children = d.listFiles() ?: run {
            // A failed SD-card read must not look like the user emptied the folder.
            if (Files.notExists(d.toPath())) return emptyList()
            throw IOException("Cannot list directory: $relDir")
        }
        return children.mapNotNull { f ->
            if (staging) {
                if (!f.name.startsWith(".romm-") || Files.isSymbolicLink(f.toPath())) return@mapNotNull null
            } else if (f.name.startsWith(".")) return@mapNotNull null
            FileInfo(f.name, f.isDirectory, if (f.isDirectory) 0 else f.length(), f.lastModified())
        }
    }

    override fun ensureDir(relDir: String): Boolean {
        val d = dir(relDir)
        return d.isDirectory || d.mkdirs()
    }

    override fun createStaging(parent: String, name: String): StagingDirectory? {
        if (!validIndexedPath(parent, name)) return null
        val directory = dir(parent).canonicalFile.toPath()
        if (directory != rootFile.canonicalFile.toPath().resolve(parent)) return null
        val child = directory.resolve(name)
        try {
            Files.createDirectory(child)
        } catch (_: FileAlreadyExistsException) { return null }
        fun identity(): Any? = Files.readAttributes(
            child, BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS,
        ).takeIf { it.isDirectory }?.fileKey()
        val token = identity()
        // Providers without inode keys need a private marker, never a path-only cleanup.
        val marker = if (token == null) Files.createFile(child.resolve(".romm-${java.util.UUID.randomUUID()}")) else null
        return StagingDirectory(
            isCurrent = {
                dir(parent).canonicalFile.toPath() == directory &&
                    Files.isDirectory(child, java.nio.file.LinkOption.NOFOLLOW_LINKS) &&
                    if (marker == null) identity() == token else Files.isRegularFile(marker, java.nio.file.LinkOption.NOFOLLOW_LINKS)
            },
            discard = { delete(parent, name) },
        )
    }

    override fun openOutput(relDir: String, name: String): OutputStream {
        ensureDir(relDir)
        return FileOutputStream(File(dir(relDir), name))
    }

    private fun publish(src: File, dst: File): Boolean {
        // File.renameTo cannot replace an existing file on all filesystems.
        if (src.renameTo(dst)) return true
        if (!dst.isFile) return false
        return try {
            Files.move(src.toPath(), dst.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            true
        } catch (_: java.io.IOException) { false }
    }

    /** Firmware has no replace flow. Stage on the destination volume before claiming its name. */
    internal fun moveFirmwareIn(src: File, name: String): Boolean {
        val dst = File(rootFile, name)
        val expected = src.length()
        val tmp = File.createTempFile(".romm-", ".rommpart", rootFile)
        try {
            copyAndSync(src, tmp)
            if (tmp.length() != expected) return false
            publishFirmware(tmp.toPath(), dst.toPath())
            if (dst.length() != expected) return false
            src.delete()
            return true
        } finally {
            tmp.delete()
        }
    }

    private fun copyAndSync(src: File, tmp: File) {
        src.inputStream().use { input ->
            FileOutputStream(tmp).use { out ->
                input.copyTo(out, 1 shl 18)
                out.fd.sync()
            }
        }
    }

    override fun moveIn(src: File, relDir: String, name: String): Boolean {
        if (!ensureDir(relDir)) return false
        val dst = File(dir(relDir), name)
        val expected = src.length()
        // Android rename replaces a file atomically. Keep the existing copy intact until
        // the replacement is ready, including when a cross-volume copy runs out of space.
        if (dst.isDirectory) return false
        if (publish(src, dst)) return dst.length() == expected
        // Different volume (cache on internal, ROMs on SD): stream copy, fsync, verify, delete.
        // Hidden temp name: a frontend scanning mid-copy must not pick the partial file up.
        val tmp = File.createTempFile(".romm-", ".rommpart", dir(relDir))
        try {
            copyAndSync(src, tmp)
            if (tmp.length() != expected) { tmp.delete(); return false }
            if (!publish(tmp, dst)) { tmp.delete(); return false }
            if (dst.length() != expected) return false
            src.delete()
            return true
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    override fun deleteIndexed(relDir: String, name: String, isDirectory: Boolean, sizeBytes: Long, modified: Long?): Boolean {
        if (!validIndexedPath(relDir, name)) return false
        val parent = dir(relDir)
        val expected = rootFile.canonicalFile.toPath().resolve(relDir)
        if (parent.canonicalFile.toPath() != expected) return false
        val path = File(parent, name).toPath()
        val attrs = try {
            Files.readAttributes(path, BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS)
        } catch (_: IOException) { return false }
        if (modified != null && path.toFile().lastModified() != modified) return false
        if (isDirectory) return attrs.isDirectory && delete(relDir, name)
        // Never allow a scanned file to turn into a recursive directory removal.
        if (!attrs.isRegularFile || attrs.size() != sizeBytes) return false
        return try { Files.deleteIfExists(path) } catch (_: IOException) { false }
    }

    override fun delete(relDir: String, name: String): Boolean {
        val f = File(dir(relDir), name)
        if (!f.isDirectory) return f.delete()
        // Never follow a link inside a discarded staging directory.
        return try {
            Files.walkFileTree(f.toPath(), object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    Files.delete(file)
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    if (exc != null) throw exc
                    Files.delete(dir)
                    return FileVisitResult.CONTINUE
                }
            })
            true
        } catch (_: IOException) { false }
    }

    override fun moveWithin(fromRelDir: String, name: String, toRelDir: String): Boolean {
        if (!ensureDir(toRelDir)) return false
        val src = File(dir(fromRelDir), name)
        val dst = File(dir(toRelDir), name)
        if (src.isFile) return moveIn(src, toRelDir, name)
        if (!src.isDirectory || dst.exists()) return false
        if (src.renameTo(dst)) return true
        val ok = src.copyRecursively(dst, overwrite = false)
        if (ok) src.deleteRecursively()
        return ok
    }

    override fun sizeOf(relDir: String, name: String): Long = File(dir(relDir), name).let { if (it.exists()) it.length() else -1L }

    override fun freeSpaceBytes(): Long = runCatching {
        val probe = generateSequence(rootFile) { it.parentFile }.firstOrNull { it.exists() } ?: return -1L
        StatFs(probe.absolutePath).availableBytes
    }.getOrDefault(-1L)

    override fun displayPath(relDir: String): String = dir(relDir).absolutePath

    override fun isWritable(): Boolean {
        if (!rootFile.isDirectory && !rootFile.mkdirs()) return false
        val probe = File(rootFile, ".romm_write_test")
        return try {
            probe.writeText("ok"); probe.delete()
        } catch (_: Throwable) { false }
    }
}

private val firmwarePublishLock = Any()

/** A hard link claims the name atomically. FAT and emulated storage may reject links.
 * Serialize the fallback across app tasks and request a move without replacement.
 * ATOMIC_MOVE would allow the provider to replace an existing destination.
 */
internal fun publishFirmware(tmp: Path, dst: Path, link: (Path, Path) -> Path = Files::createLink) {
    synchronized(firmwarePublishLock) {
        try {
            link(dst, tmp)
            return
        } catch (exists: FileAlreadyExistsException) {
            throw exists
        } catch (_: UnsupportedOperationException) {
            // The provider does not implement links.
        } catch (_: IOException) {
            // Android can report EPERM even when the directory is writable.
        } catch (_: SecurityException) {
            // Link permissions are separate from regular file access.
        }
        Files.move(tmp, dst)
    }
}
