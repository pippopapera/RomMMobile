package com.rommmobile.app.data.repo

private val invalidTitleChars = Regex("""[\\/:*?"<>|\p{Cntrl}]""")

private fun String.isFileName(): Boolean {
    val dot = lastIndexOf('.')
    return dot > 0 && substring(0, dot).trim(' ', '.').isNotEmpty() &&
        substring(dot + 1).isNotBlank() && !endsWith(' ') &&
        none { it == '/' || it == '\\' || it.isISOControl() }
}

/** fs_name may identify a directory. Only the single file inside it has the real extension. */
internal fun Rom.originalFileName(): String? {
    if (hasMultipleFiles) return "$fsNameNoExt.zip".takeIf { it.isFileName() }
    // The top-level download is the archive even when RomM describes just its only member.
    // For a nested file, fs_name is the directory and may itself contain a dotted suffix.
    if (!hasNestedSingleFile && fsName.isFileName() &&
        fsName.substringAfterLast('.').lowercase() in setOf("zip", "7z", "rar")
    ) return fsName
    val member = files.singleOrNull()?.fileName
    member?.takeIf { it.isFileName() }?.let { return it }
    val ext = fsExtension.trimStart('.')
    if (!hasNestedSingleFile && fsName.isFileName()) return fsName
    val stem = member?.takeIf { it.isNotBlank() } ?: fsNameNoExt.takeUnless { hasNestedSingleFile }
    return if (stem != null && ext.isNotBlank()) "$stem.$ext".takeIf { it.isFileName() } else null
}

// Arcade emulators identify sets by short name, e.g. mslug.zip. Match exact platform
// IDs so that Neo Geo Pocket, Neo Geo CD and ordinary Dreamcast images stay independent.
private val mameAndNaomi = setOf("arcade", "mame", "mame-advmame", "naomi", "naomi2", "naomigd")
private val arcadeSets = mameAndNaomi + setOf(
    "fbneo", "fba", "cps", "cps1", "cps2", "cps3", "atomiswave",
    "neogeoaes", "neogeomvs", "neo-geo", "neogeo",
)
private val arcadeZipSets = setOf("daphne", "model2", "model3")

internal fun isArcadePlatform(slug: String): Boolean =
    slug.lowercase() in arcadeSets || slug.lowercase() in arcadeZipSets

private fun requiresOriginalName(slug: String, extension: String): Boolean = when (extension.lowercase()) {
    "zip" -> isArcadePlatform(slug)
    "7z" -> slug.lowercase() in arcadeSets
    // Both MAME and Flycast look for specific disk names alongside the matching set.
    "chd" -> slug.lowercase() in mameAndNaomi
    else -> false
}

internal data class RomDownloadNames(val requested: String, val alternate: String, val variant: String? = null) {
    val candidates: List<String> get() = listOfNotNull(requested, alternate, variant).distinct()
}

/** The alternate is needed to recognize installs made before arcade names were protected. */
internal fun Rom.downloadNames(preserveOriginal: Boolean, slug: String = platformSlug): RomDownloadNames? {
    val original = originalFileName() ?: return null
    if (hasMultipleFiles) return RomDownloadNames(original, original)
    val title = titleFileName(original)
    if (requiresOriginalName(slug, original.substringAfterLast('.'))) return RomDownloadNames(original, title)
    val tag = listOfNotNull(regions.firstOrNull(), revision).filter { it.isNotBlank() }
        .joinToString(" ") { "(${it.trim()})" }
    val variant = if (tag.isEmpty() || title == original) null else titleFileName(original, " $tag")
    return if (preserveOriginal) {
        // A previously installed variant must remain recognizable when switching modes.
        RomDownloadNames(original, title, variant)
    } else {
        RomDownloadNames(title, original, variant)
    }
}

private fun Rom.titleFileName(original: String, tag: String = ""): String {
    val suffix = "." + original.substringAfterLast('.')
    val title = name.replace(invalidTitleChars, " ").trim(' ', '.').replace(Regex("""\s+"""), " ")
    val stem = if (title.endsWith(suffix, ignoreCase = true)) title.dropLast(suffix.length).trimEnd(' ', '.') else title
    val safeTag = tag.replace(invalidTitleChars, " ").replace(Regex("""\s+"""), " ")
    return "$stem$safeTag$suffix".takeIf { stem.isNotBlank() && it.isFileName() && it.toByteArray().size <= 255 } ?: original
}
