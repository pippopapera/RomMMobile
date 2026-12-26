package com.rommmobile.app.feature.downloads

import com.rommmobile.app.R
import com.rommmobile.app.data.db.DownloadEntity
import com.rommmobile.app.data.db.DownloadKind
import com.rommmobile.app.data.db.DownloadState
import com.rommmobile.app.feature.downloads.engine.DownloadProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadSectionsTest {
    private fun row(id: Long, state: DownloadState, total: Long = 100L, downloaded: Long = 0L) =
        DownloadEntity(
            id = id, kind = DownloadKind.ROM, romId = id.toInt(), title = "Game $id",
            platformSlug = "gb", platformName = "Game Boy", fileName = "$id.gb",
            url = "games/$id", targetRelDir = "gb", extract = false,
            totalBytes = total, downloadedBytes = downloaded, state = state, error = null,
            attempt = 0, priority = 0, notBefore = 0L, md5 = null, sha1 = null, crc = null,
            coverSmallPath = null, resultPath = null, createdAt = 0L, updatedAt = 0L, completedAt = null,
        )

    @Test fun everyStateCombinationKeepsSectionOrderActionsAndStationPriority() {
        val all = DownloadState.entries.mapIndexed { i, state -> row(i + 1L, state) }.reversed()
        for (mask in 0 until (1 shl all.size)) {
            val items = all.filterIndexed { i, _ -> (mask and (1 shl i)) != 0 }
            val states = items.map { it.state }
            val active = items.filter { it.state.isActive }
            val done = items.filter { it.state == DownloadState.COMPLETED || it.state == DownloadState.SKIPPED }
            val arrived = items.isNotEmpty() && items == done
            val title = when {
                arrived -> R.string.popo_train_arrival
                active.isNotEmpty() -> R.string.popo_train_active
                else -> R.string.popo_train_wait
            }
            val message = when {
                items.isEmpty() -> R.string.dl_empty
                arrived -> R.string.dl_section_done
                active.isNotEmpty() -> R.string.popo_train_ride
                DownloadState.PENDING in states -> R.string.state_pending
                DownloadState.PAUSED in states -> R.string.state_paused
                DownloadState.FAILED in states -> R.string.dl_section_failed
                else -> R.string.state_cancelled
            }
            val sections = DownloadSections(items)
            val context = states.toString()
            assertEquals(context, active, sections.active)
            assertEquals(context, done, sections.done)
            assertEquals(context, items.filter { it.state == DownloadState.PENDING || it.state == DownloadState.PAUSED }, sections.waiting)
            assertEquals(context, items.filter { it.state == DownloadState.FAILED || it.state == DownloadState.CANCELLED }, sections.failed)
            assertEquals(context, active.isNotEmpty() || DownloadState.PENDING in states, sections.anyOpen)
            assertEquals(context, DownloadState.PAUSED in states, sections.anyPaused)
            assertEquals(context, arrived, sections.arrived)
            assertEquals(context, title, sections.stationTitle)
            assertEquals(context, message, sections.stationMessage)
            val percent = when {
                arrived -> 100
                active.isNotEmpty() -> 0
                else -> null
            }
            assertEquals(context, percent, sections.stationPercent(emptyMap()))
        }
    }

    @Test fun stationWeightsOnlyActiveBytesAndFallsBackToPersistedTotals() {
        val sections = DownloadSections(listOf(
            row(1, DownloadState.DOWNLOADING, total = 100, downloaded = 15),
            row(2, DownloadState.EXTRACTING, total = 300, downloaded = 50),
            row(3, DownloadState.COMPLETED, total = 800, downloaded = 800),
        ))
        assertEquals(16, sections.stationPercent(emptyMap()))
        val live = mapOf(
            1L to DownloadProgress(1, 105, 0, 0, DownloadState.DOWNLOADING),
            2L to DownloadProgress(2, 150, 400, 0, DownloadState.EXTRACTING),
            3L to DownloadProgress(3, 800, 800, 0, DownloadState.COMPLETED),
        )
        assertEquals(50, sections.stationPercent(live))
    }

    @Test fun anyUnknownActiveTotalHidesThePercentageUntilKnown() {
        val sections = DownloadSections(listOf(
            row(1, DownloadState.VERIFYING, total = 100, downloaded = 100),
            row(2, DownloadState.DOWNLOADING, total = 0),
        ))
        assertNull(sections.stationPercent(emptyMap()))
        val live = mapOf(2L to DownloadProgress(2, 20, 100, 0, DownloadState.DOWNLOADING))
        assertEquals(60, sections.stationPercent(live))
    }
}
