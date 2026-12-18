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
    val member = files.singleOrNull()?.fileName
    member?.takeIf { it.isFileName() }?.let { return it }
    val ext = fsExtension.trimStart('.')
    if (!hasNestedSingleFile && fsName.isFileName()) return fsName
    val stem = member?.takeIf { it.isNotBlank() } ?: fsNameNoExt.takeUnless { hasNestedSingleFile }
    return if (stem != null && ext.isNotBlank()) "$stem.$ext".takeIf { it.isFileName() } else null
}

/** Choose once, before queueing. HTTP responses may supply only a localized display title. */
internal fun Rom.downloadFileName(preserveOriginal: Boolean): String? {
    val original = originalFileName() ?: return null
    if (preserveOriginal || hasMultipleFiles) return original
    val suffix = "." + original.substringAfterLast('.')
    val title = name.replace(invalidTitleChars, " ").trim(' ', '.').replace(Regex("""\s+"""), " ")
    val stem = if (title.endsWith(suffix, ignoreCase = true)) title.dropLast(suffix.length).trimEnd(' ', '.') else title
    return "$stem$suffix".takeIf { it.isFileName() && it.toByteArray().size <= 255 } ?: original
}
