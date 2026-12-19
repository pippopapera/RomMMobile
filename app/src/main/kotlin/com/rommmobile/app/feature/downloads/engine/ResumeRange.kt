package com.rommmobile.app.feature.downloads.engine

internal sealed interface ResumeRange {
    /** Compare the final number of bytes on disk with total, even for a chunked 206. */
    data class Transfer(val append: Boolean, val total: Long?) : ResumeRange
    data object Complete : ResumeRange
    data object Reset : ResumeRange
}

private val partialRange = Regex("""bytes ([0-9]+)-([0-9]+)/([0-9]+)""", RegexOption.IGNORE_CASE)
private val unsatisfiedRange = Regex("""bytes \*/([0-9]+)""", RegexOption.IGNORE_CASE)

/** We ask for bytes=<existing>-. Only a complete suffix can finish this download. */
internal fun resumeRange(code: Int, existing: Long, contentRange: String?, contentLength: Long): ResumeRange {
    val header = contentRange.orEmpty().trim()
    return when (code) {
        // A server can ignore Range. Start over, including for a streamed multi-disc ZIP.
        200 -> ResumeRange.Transfer(append = false, total = contentLength.takeIf { it >= 0 })
        206 -> {
            // An unknown total (*) cannot establish EOF. Retry without a Range request.
            val fields = partialRange.matchEntire(header)?.groupValues ?: return ResumeRange.Reset
            val start = fields[1].toLongOrNull() ?: return ResumeRange.Reset
            val end = fields[2].toLongOrNull() ?: return ResumeRange.Reset
            val total = fields[3].toLongOrNull() ?: return ResumeRange.Reset
            if (start != existing || end < start || end != total - 1) return ResumeRange.Reset
            if (contentLength != -1L && contentLength != total - start) return ResumeRange.Reset
            ResumeRange.Transfer(append = existing > 0, total = total)
        }
        416 -> {
            // The response body describes the error. Only Content-Range gives the file size.
            val size = unsatisfiedRange.matchEntire(header)?.groupValues?.get(1)?.toLongOrNull()
            if (existing > 0 && size == existing) ResumeRange.Complete else ResumeRange.Reset
        }
        else -> ResumeRange.Reset
    }
}
