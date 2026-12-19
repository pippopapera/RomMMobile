package com.rommmobile.app.feature.downloads.engine

import com.rommmobile.app.core.storage.FileInfo

private val extractDir = Regex("""\.romm-[0-9]+\.tmp""")
private val incoming = Regex("""\.romm-(?:[0-9]+|[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12})\.rommpart""")

internal fun FileInfo.isAbandonedStaging(open: Set<String>, now: Long): Boolean {
    // Never touch recent work, unknown timestamps, suspended queue entries or recovery backups.
    if (lastModified <= 0L || lastModified > now - 86_400_000L || name in open) return false
    return if (isDirectory) extractDir.matches(name) else incoming.matches(name)
}
