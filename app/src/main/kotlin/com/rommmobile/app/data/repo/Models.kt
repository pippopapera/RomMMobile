package com.rommmobile.app.data.repo

import androidx.compose.runtime.Immutable
import com.rommmobile.app.core.network.UrlNormalizer
import com.rommmobile.app.data.api.PlatformDto
import com.rommmobile.app.data.api.RomDto
import com.rommmobile.app.data.db.CollectionEntity
import com.rommmobile.app.data.db.CollectionKind
import com.rommmobile.app.data.db.PlatformEntity
import com.rommmobile.app.data.db.RomEntity
import com.rommmobile.app.data.prefs.SortField
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.security.MessageDigest
import java.util.Base64

@Immutable
data class Platform(
    val id: Int,
    val slug: String,
    val fsSlug: String,
    val name: String,
    val romCount: Int,
    val firmwareCount: Int,
    val sizeBytes: Long,
) {
    fun iconUrl(base: String?): String? = base?.let { UrlNormalizer.join(it, "assets/platforms/$slug.ico") }
}

@Immutable
@Serializable
data class RomFile(
    val id: Int,
    val fileName: String,
    val filePath: String? = null,
    val sizeBytes: Long = 0,
    val md5: String? = null,
    val sha1: String? = null,
    val crc: String? = null,
    val category: String? = null,
    val isTopLevel: Boolean = true,
)

@Immutable
@Serializable
data class Sibling(
    val id: Int,
    val name: String?,
    val fsNameNoTags: String?,
    val isMain: Boolean = false,
)

@Immutable
data class Rom(
    val id: Int,
    val platformId: Int,
    val platformSlug: String,
    val platformName: String,
    val name: String,
    val fsName: String,
    val fsNameNoExt: String,
    val fsExtension: String,
    val sizeBytes: Long,
    val coverSmall: String?,
    val coverLarge: String?,
    val regions: List<String>,
    val languages: List<String>,
    val revision: String?,
    val siblingCount: Int,
    val hasMultipleFiles: Boolean,
    val hasNestedSingleFile: Boolean,
    val md5: String?,
    val sha1: String?,
    val crc: String?,
    val summary: String?,
    val firstReleaseDate: Long?,
    val rating: Double?,
    val genres: List<String>,
    val companies: List<String>,
    val files: List<RomFile>,
    val siblings: List<Sibling>,
    val missingFromFs: Boolean,
) {
    /** Region badge like the web app: first region, upper-cased, max 3 chars. */
    val regionBadge: String? get() = regions.firstOrNull()?.uppercase()?.take(3)?.takeIf { it.isNotBlank() }

    /** A directory suffix such as "v1.2" is a revision, not a file extension. */
    val nameKey: String get() =
        if (hasNestedSingleFile || hasMultipleFiles) fsName.lowercase().trim() else nameKeyOf(fsName)

    companion object {
        fun nameKeyOf(fileName: String): String {
            var s = fileName.lowercase().trim()
            // Strip one archive extension and one inner extension: "game.bin.zip" -> "game".
            val archive = ARCHIVE_EXTS.firstOrNull { s.endsWith(it) }
            if (archive != null) {
                s = s.removeSuffix(archive)
                // "Game v1.1.zip" and "Game v1.2.zip" are different releases.
                // Only discard a second suffix we know to be a file extension.
                if (s.substringAfterLast('.', "") !in INNER_EXTS) return s
            }
            val dot = s.lastIndexOf('.')
            if (dot > 0 && s.length - dot <= 6) s = s.substring(0, dot)
            return s
        }
        private val ARCHIVE_EXTS = listOf(".zip", ".7z", ".rar")
        private val INNER_EXTS = setOf(
            "bin", "rom", "iso", "cue", "chd", "img", "pbp", "cso", "gdi", "cdi", "rvz", "wbfs",
            "gba", "gb", "gbc", "nds", "3ds", "nes", "fds", "smc", "sfc", "n64", "v64", "z64",
            "md", "gen", "32x", "gg", "sms", "pce", "ngp", "ngc", "ws", "wsc", "a26", "a78", "lnx",
        )
    }
}

sealed interface LibrarySource {
    @Immutable data class ByPlatform(val platformId: Int, val platformSlug: String) : LibrarySource
    @Immutable data class ByCollection(val id: Int) : LibrarySource
    @Immutable data class ByVirtualCollection(val id: String) : LibrarySource
    @Immutable data class BySmartCollection(val id: Int) : LibrarySource
    @Immutable data object Search : LibrarySource
}

@Immutable
data class LibraryQuery(
    val source: LibrarySource,
    val searchTerm: String? = null,
    val sort: SortField = SortField.NAME,
    val descending: Boolean = false,
    val regions: List<String> = emptyList(),
)

@Immutable
data class LibraryMeta(
    val total: Int? = null,
    /** Letter (`#`, `A`..`Z`, other) to absolute offset, from the server. */
    val charIndex: Map<String, Int> = emptyMap(),
)

@Immutable
data class Collection(
    val kind: CollectionKind,
    val remoteId: String,
    val name: String,
    val description: String?,
    val romCount: Int,
    val coverPaths: List<String>,
    val virtualType: String?,
    val isFavorite: Boolean,
) {
    val key: String get() = "${kind.name.lowercase()}:$remoteId"
    fun coverUrls(base: String?): List<String> = if (base == null) emptyList() else coverPaths.map { UrlNormalizer.join(base, it) }
    fun toSource(): LibrarySource = when (kind) {
        CollectionKind.USER -> LibrarySource.ByCollection(remoteId.toInt())
        CollectionKind.VIRTUAL -> LibrarySource.ByVirtualCollection(remoteId)
        CollectionKind.SMART -> LibrarySource.BySmartCollection(remoteId.toInt())
    }
}

/* ---------------- mappers ---------------- */

fun PlatformDto.toEntity(now: Long) = PlatformEntity(
    id = id,
    slug = slug,
    fsSlug = fsSlug ?: slug,
    name = customName?.takeIf { it.isNotBlank() } ?: displayName?.takeIf { it.isNotBlank() } ?: name ?: slug,
    romCount = romCount,
    firmwareCount = firmwareCount,
    sizeBytes = fsSizeBytes,
    updatedAt = now,
)

fun PlatformEntity.toModel() = Platform(id, slug, fsSlug, name, romCount, firmwareCount, sizeBytes)

private const val SEP = "\u001F" // ASCII unit separator: never appears in names
private fun List<String>.pack() = joinToString(SEP)
private fun String.unpack(): List<String> = if (isEmpty()) emptyList() else split(SEP)

fun RomDto.toEntity(json: Json, now: Long): RomEntity = prepare(json, now).entity

// Keep the already converted lists until the network result is handed to the UI.
// The persisted representation and the offline reader stay independent.
internal class PreparedRom(
    val entity: RomEntity,
    private val files: List<RomFile>,
    private val siblings: List<Sibling>,
    val nestedVersion: String?,
) {
    fun toModel(base: String?): Rom = entity.toModel(base, files, siblings)
}

// The primary URL identifies the library even when requests use the remote tunnel.
// Never persist the URL itself (it may contain credentials).
internal fun libraryKey(baseUrl: String?): String? = baseUrl?.takeIf { it.isNotBlank() }?.let(::digest)

private fun digest(value: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
)

private fun String?.isDigest(length: Int): Boolean = this != null && this.length == length &&
    all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } && any { it != '0' }

// Some servers omit updated_at. In that case require a positive size and a content
// digest. A later detail always wins, including a rename with identical content.
private fun RomDto.nestedVersion(json: Json, source: String): String? {
    if (fsName.isNullOrBlank() || missingFromFs ||
        hasMultipleFiles || files.size > 1 || files.any { it.romId != 0 && it.romId != id }) return null
    if (updatedAt.isNullOrBlank() && (fsSizeBytes <= 0 || !(sha1Hash.isDigest(40) || md5Hash.isDigest(32)))) return null
    return digest(json.encodeToString(listOf(
        source, id.toString(), createdAt, updatedAt, platformId.toString(), platformSlug, platformFsSlug,
        fsName, fsNameNoExt, fsExtension, fsSizeBytes.toString(), revision, md5Hash, sha1Hash, crcHash,
    )))
}

// Preserve the array of RomFile objects for clients that ignore unknown JSON fields.
// Only the nested member has extra cache metadata. RomFile itself remains unchanged.
private const val SOURCE = "_rommLibrary"
private const val VERSION = "_rommVersion"

private fun Json.encodeNested(file: RomFile, source: String, version: String?): String {
    val fields = encodeToJsonElement(file).jsonObject.toMutableMap()
    fields[SOURCE] = JsonPrimitive(source)
    if (version != null) fields[VERSION] = JsonPrimitive(version)
    return JsonArray(listOf(JsonObject(fields))).toString()
}

internal fun RomEntity.matchesNestedVersion(json: Json, version: String): Boolean {
    val stored = filesJson ?: return false
    if (!hasNestedSingleFile || hasMultipleFiles || missingFromFs) return false
    return runCatching {
        val file = json.parseToJsonElement(stored).jsonArray.single().jsonObject
        file[VERSION] == JsonPrimitive(version)
    }.getOrDefault(false)
}

internal fun RomDto.prepare(json: Json, now: Long): PreparedRom = prepare(json, now, null)

internal fun RomDto.prepare(json: Json, now: Long, source: String?): PreparedRom {
    val ext = fsExtension?.trimStart('.')?.takeIf { it.isNotBlank() }
    val safeFsName = fsName?.takeIf { it.isNotBlank() } ?: fsNameNoExt?.let { n -> ext?.let { "$n.$it" } ?: n } ?: "rom_$id"
    val noExt = fsNameNoExt ?: safeFsName.substringBeforeLast('.', safeFsName)
    val files = if (this.files.isEmpty()) emptyList() else this.files.map { RomFile(it.id, it.fileName, it.filePath, it.fileSizeBytes, it.md5Hash, it.sha1Hash, it.crcHash, it.category, it.isTopLevel) }
    val siblings = if (siblingRoms.isEmpty()) emptyList() else siblingRoms.map { Sibling(it.id, it.name, it.fsNameNoTags, it.isMainSibling) }
    val nested = source?.takeIf { hasNestedSingleFile && !hasMultipleFiles && files.size <= 1 }
    val version = nested?.let { nestedVersion(json, it) }
    val entity = RomEntity(
        id = id,
        platformId = platformId,
        platformSlug = platformSlug ?: platformFsSlug ?: "",
        platformName = platformCustomName?.takeIf { it.isNotBlank() } ?: platformDisplayName ?: platformSlug ?: "",
        name = name?.takeIf { it.isNotBlank() } ?: fsNameNoTags ?: noExt,
        fsName = safeFsName,
        fsNameNoExt = noExt,
        fsExtension = fsExtension ?: safeFsName.substringAfterLast('.', ""),
        sizeBytes = fsSizeBytes,
        coverSmallPath = pathCoverSmall?.takeIf { it.isNotBlank() },
        coverLargePath = pathCoverLarge?.takeIf { it.isNotBlank() },
        urlCover = urlCover?.takeIf { it.isNotBlank() },
        regions = regions.pack(),
        languages = languages.pack(),
        revision = revision,
        siblingCount = siblingRoms.size,
        hasMultipleFiles = hasMultipleFiles || files.size > 1,
        hasNestedSingleFile = hasNestedSingleFile,
        md5 = md5Hash,
        sha1 = sha1Hash,
        crc = crcHash,
        summary = summary,
        firstReleaseDate = metadatum?.firstReleaseDate,
        rating = metadatum?.averageRating,
        genres = (metadatum?.genres ?: emptyList()).pack(),
        companies = (metadatum?.companies ?: emptyList()).pack(),
        filesJson = when {
            files.isEmpty() || (nested != null && missingFromFs) -> null
            nested != null -> json.encodeNested(files.single(), nested, version)
            else -> json.encodeToString(files)
        },
        siblingsJson = if (siblings.isEmpty()) null else json.encodeToString(siblings),
        missingFromFs = missingFromFs,
        cachedAt = now,
    )
    return PreparedRom(entity, files, siblings, version)
}

private fun RomEntity.readFiles(json: Json, source: String?): List<RomFile> {
    val stored = filesJson ?: return emptyList()
    return runCatching {
        if (hasNestedSingleFile && !hasMultipleFiles) {
            val fields = json.parseToJsonElement(stored).jsonArray.singleOrNull()?.jsonObject
            if (fields != null && SOURCE in fields) {
                if (source == null || fields[SOURCE] != JsonPrimitive(source)) return emptyList()
                return listOf(json.decodeFromJsonElement<RomFile>(JsonObject(fields - SOURCE - VERSION)))
            }
        }
        json.decodeFromString<List<RomFile>>(stored)
    }.getOrElse { emptyList() }
}

fun RomEntity.toModel(base: String?, json: Json): Rom = toModel(base, json, libraryKey(base))

internal fun RomEntity.toModel(base: String?, json: Json, source: String?): Rom = toModel(
    base,
    readFiles(json, source),
    siblingsJson?.let { runCatching { json.decodeFromString<List<Sibling>>(it) }.getOrNull() } ?: emptyList(),
)

private fun RomEntity.toModel(base: String?, files: List<RomFile>, siblings: List<Sibling>): Rom = Rom(
    id = id,
    platformId = platformId,
    platformSlug = platformSlug,
    platformName = platformName,
    name = name,
    fsName = fsName,
    fsNameNoExt = fsNameNoExt,
    fsExtension = fsExtension,
    sizeBytes = sizeBytes,
    // Server cache first (includes user-uploaded covers), external CDN only as fallback.
    coverSmall = coverSmallPath?.let { p -> base?.let { UrlNormalizer.join(it, p) } } ?: urlCover,
    coverLarge = coverLargePath?.let { p -> base?.let { UrlNormalizer.join(it, p) } } ?: urlCover,
    regions = regions.unpack(),
    languages = languages.unpack(),
    revision = revision,
    siblingCount = siblingCount,
    hasMultipleFiles = hasMultipleFiles,
    hasNestedSingleFile = hasNestedSingleFile,
    md5 = md5,
    sha1 = sha1,
    crc = crc,
    summary = summary,
    firstReleaseDate = firstReleaseDate,
    rating = rating,
    genres = genres.unpack(),
    companies = companies.unpack(),
    files = files,
    siblings = siblings,
    missingFromFs = missingFromFs,
)

fun CollectionEntity.toModel() = Collection(kind, remoteId, name, description, romCount, coverPaths.unpack(), virtualType, isFavorite)

fun Collection.toEntity(sortOrder: Int) = CollectionEntity(
    key = key, kind = kind, remoteId = remoteId, name = name, description = description, romCount = romCount,
    coverPaths = coverPaths.pack(), virtualType = virtualType, isFavorite = isFavorite, sortOrder = sortOrder,
)
