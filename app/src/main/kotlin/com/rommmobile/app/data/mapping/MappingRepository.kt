package com.rommmobile.app.data.mapping

import android.content.Context
import androidx.compose.runtime.Immutable
import com.rommmobile.app.core.storage.FileGateway
import com.rommmobile.app.core.storage.FileInfo
import com.rommmobile.app.core.storage.FileGatewayFactory
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.core.storage.listForIndex
import com.rommmobile.app.core.storage.normalizeFolderName
import com.rommmobile.app.core.util.FileLogger
import com.rommmobile.app.data.db.FolderMappingDao
import com.rommmobile.app.data.db.FolderMappingEntity
import com.rommmobile.app.data.db.MappingSource
import com.rommmobile.app.data.prefs.Launcher
import com.rommmobile.app.data.prefs.SettingsStore
import com.rommmobile.app.data.repo.Platform
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Immutable
data class FolderMapping(
    val platformSlug: String,
    val relDir: String,
    val source: MappingSource,
    val fileCount: Int,
)

@Immutable
data class FolderCandidate(val relDir: String, val fileCount: Int)

/** Outcome of the resolution cascade for one platform. */
sealed interface Resolution {
    @Immutable data class Resolved(val mapping: FolderMapping) : Resolution
    @Immutable data class Ambiguous(val candidates: List<FolderCandidate>, val preselected: String) : Resolution
    /** Nothing exists yet: propose creating [proposedName]; [supportedByLauncher] false = ES-DE has no such system. */
    @Immutable data class NeedsCreate(val proposedName: String, val supportedByLauncher: Boolean) : Resolution
    @Immutable data object NoRoot : Resolution
}

/**
 * The reason the app exists: turn "platform on the server" into "folder the frontend watches"
 * without asking. Order: user override > existing folder > launcher preset > create.
 */
@Singleton
class MappingRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: FolderMappingDao,
    private val settings: SettingsStore,
    private val loader: PlatformMapLoader,
    private val log: FileLogger,
) {
    val map: PlatformMap get() = loader.load()
    private val rootWrite = Mutex()

    fun observeAll(): Flow<List<FolderMapping>> = dao.observeAll().map { list -> list.map { it.toModel() } }
    fun observe(slug: String): Flow<FolderMapping?> = dao.observeBySlug(slug).map { it?.toModel() }
    suspend fun get(slug: String): FolderMapping? = dao.bySlug(slug)?.toModel()
    internal suspend fun snapshot(slug: String): FolderMappingEntity? = dao.bySlug(slug)

    suspend fun gateway(): FileGateway? {
        val root = settings.storageRoot.first() ?: return null
        return FileGatewayFactory.create(context, root)
    }

    fun gatewayFor(root: StorageRoot): FileGateway = FileGatewayFactory.create(context, root)

    internal suspend fun stillUses(root: StorageRoot): Boolean = settings.storageRoot.first() == root

    internal suspend fun setStorageRoot(root: StorageRoot) {
        rootWrite.withLock { settings.setStorageRoot(root) }
    }

    suspend fun resolve(platform: Platform, gatewayOverride: FileGateway? = null, launcherOverride: Launcher? = null): Resolution =
        resolve(platform, gatewayOverride, launcherOverride, DiscoveryFolders())

    private suspend fun resolve(
        platform: Platform, gatewayOverride: FileGateway?, launcherOverride: Launcher?, folders: DiscoveryFolders,
    ): Resolution = withContext(Dispatchers.IO) {
        val gateway = gatewayOverride ?: gateway() ?: return@withContext Resolution.NoRoot
        val launcher = launcherOverride ?: settings.launcher.first()
        fun directoryNames() = folders.at(gateway.root) { gateway.listForIndex("") }
        val existing = dao.bySlug(platform.slug)
        if (existing != null) {
            // A stored mapping stays valid only while its folder exists.
            val stillThere = existing.source == MappingSource.USER || try {
                val parent = existing.relDir.substringBeforeLast('/', "")
                val child = existing.relDir.substringAfterLast('/')
                if (parent.isEmpty()) stillListed(child, directoryNames()) { gateway.listForIndex("") }
                else gateway.listForIndex(parent).any { it.isDirectory && it.name.equals(child, ignoreCase = true) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                true
            }
            if (stillThere) {
                return@withContext Resolution.Resolved(existing.toModel())
            }
        }
        val aliases = map.aliasKeys(platform.slug) + normalizeFolderName(platform.fsSlug)
        val hits = try {
            directoryNames().matching(aliases)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            log.w("Mapping", "cannot list root", e)
            emptyList()
        }
        val found = try {
            discoveryCandidates(hits, gateway::listExisting)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            log.w("Mapping", "cannot verify candidates", failure)
            return@withContext Resolution.NoRoot
        }
        when {
            found.size == 1 -> {
                val (name, count) = found.first()
                val proposed = FolderMappingEntity(platform.slug, name, MappingSource.DISCOVERED, count, System.currentTimeMillis())
                // Do no directory IO under this lock. The onboarding preview can precede the root write.
                val result = rootWrite.withLock {
                    if (stillUses(gateway.root)) dao.publishDiscovery(existing, proposed)
                    else if (gatewayOverride != null) proposed else null
                } ?: return@withContext Resolution.NoRoot
                if (result === proposed) log.i("Mapping", "${platform.slug} -> $name (DISCOVERED, $count files)")
                return@withContext Resolution.Resolved(result.toModel())
            }
            found.size > 1 -> {
                val ranked = map.rankCandidates(platform.slug, launcher, found)
                return@withContext Resolution.Ambiguous(ranked, ranked.first().relDir)
            }
        }
        val preset = map.presetFolder(platform.slug, launcher)
        Resolution.NeedsCreate(preset.name, preset.supported)
    }

    /**
     * Every root folder whose name matches one of a platform's aliases, whether or not the platform
     * has a saved mapping. One listing of the root serves all of them.
     *
     * The presence index needs this: a platform whose folder was ambiguous at setup has no mapping
     * at all, so its games would stay invisible under "Installed" until the user downloaded
     * something for it. Choosing a download target stays a separate, explicit decision.
     */
    suspend fun candidateDirs(platforms: List<Platform>, gateway: FileGateway): Map<String, List<String>> =
        withContext(Dispatchers.IO) { map.candidateDirs(platforms, gateway) }

    /** Runs the cascade for every platform; used by the onboarding summary and the settings table. */
    suspend fun discoverAll(platforms: List<Platform>, gateway: FileGateway? = null, launcher: Launcher? = null): List<Pair<Platform, Resolution>> {
        val folders = DiscoveryFolders()
        return withContext(Dispatchers.IO) {
            platforms.map { it to resolve(it, gateway, launcher, folders) }
        }
    }

    suspend fun setUserMapping(slug: String, relDir: String): Unit = withContext(Dispatchers.IO) {
        val gw = gateway()
        val count = gw?.let { countFiles(it, relDir) } ?: 0
        rootWrite.withLock {
            if (settings.storageRoot.first() == gw?.root) save(slug, relDir, MappingSource.USER, count)
        }
    }

    suspend fun createFolder(slug: String, name: String): FolderMapping? = withContext(Dispatchers.IO) {
        if (!isFolderPath(name)) return@withContext null
        val gw = gateway() ?: return@withContext null
        val created = ensureMappingFolder { gw.ensureDir(name) }
        currentCoroutineContext().ensureActive()
        if (!created) return@withContext null
        rootWrite.withLock {
            if (stillUses(gw.root)) save(slug, name, MappingSource.CREATED, 0) else null
        }
    }

    suspend fun chooseCandidate(slug: String, relDir: String): FolderMapping = withContext(Dispatchers.IO) {
        val gw = gateway()
        save(slug, relDir, MappingSource.DISCOVERED, gw?.let { countFiles(it, relDir) } ?: 0)
    }

    suspend fun clear(slug: String) = dao.delete(slug)

    /** Launcher or root changed: user overrides survive, everything automatic is recomputed. */
    suspend fun resetAutomatic() = dao.deleteAutomatic()

    internal suspend fun missingAutomatic(gateway: FileGateway): List<FolderMappingEntity> = withContext(Dispatchers.IO) {
        missingFolders(dao.all().filter { it.source != MappingSource.USER }, gateway::listExisting)
    }

    suspend fun refreshCounts() = withContext(Dispatchers.IO) {
        val gw = gateway() ?: return@withContext
        for (m in dao.all()) {
            val count = readFolderCount { gw.listForIndex(m.relDir) } ?: continue
            if (m.fileCount == count) continue
            rootWrite.withLock {
                if (stillUses(gw.root)) dao.setFileCount(m.platformSlug, m.relDir, m.updatedAt, m.fileCount, count)
            }
        }
    }

    private suspend fun save(slug: String, relDir: String, source: MappingSource, count: Int): FolderMapping {
        val e = FolderMappingEntity(slug, relDir, source, count, System.currentTimeMillis())
        dao.upsert(e)
        log.i("Mapping", "$slug -> $relDir ($source, $count files)")
        return e.toModel()
    }

    /** ES-DE drops a `systeminfo.txt` in every folder it creates: a folder holding only that is empty. */
    private fun countFiles(gw: FileGateway, relDir: String): Int =
        readFolderCount { gw.list(relDir) } ?: 0

    private fun FolderMappingEntity.toModel() = FolderMapping(platformSlug, relDir, source, fileCount)
}

/** Propagate discovery failures: an empty result is authoritative only after a successful listing. */
internal fun PlatformMap.candidateDirs(platforms: List<Platform>, gateway: FileGateway): Map<String, List<String>> {
    val byName = gateway.listForIndex("").filter { it.isDirectory }
        .groupBy({ normalizeFolderName(it.name) }, { it.name })
    return platforms.associate { p ->
        val aliases = aliasKeys(p.slug) + normalizeFolderName(p.fsSlug)
        p.slug to aliases.flatMap { byName[it].orEmpty() }.distinct()
    }.filterValues { it.isNotEmpty() }
}

/** Only a complete listing proves an absence. One listing serves every folder with the same parent. */
internal fun missingFolders(mappings: List<FolderMappingEntity>, list: (String) -> List<FileInfo>?): List<FolderMappingEntity> =
    mappings.groupBy { it.relDir.substringBeforeLast('/', "") }.flatMap { (parent, group) ->
        val names = try {
            list(parent).orEmpty().filter { it.isDirectory }.map { it.name }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@flatMap emptyList()
        }
        group.filter { m -> names.none { it.equals(m.relDir.substringAfterLast('/'), ignoreCase = true) } }
    }

/** An empty name would assign the ROM root itself, and dots could leave it. */
internal fun isFolderPath(name: String): Boolean =
    name.split('/').none { it.isBlank() || it == "." || it == ".." }

/** A revoked grant or an incomplete directory read is a failed creation. */
internal inline fun ensureMappingFolder(ensure: () -> Boolean): Boolean = try {
    ensure()
} catch (_: SecurityException) {
    false
} catch (_: IOException) {
    false
}
