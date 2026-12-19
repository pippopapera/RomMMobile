package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.FileInfo
import com.rommmobile.app.data.db.LocalFileEntity
import com.rommmobile.app.data.repo.Installation
import com.rommmobile.app.data.repo.RomReplacement
import com.rommmobile.app.data.repo.installationFor
import com.rommmobile.app.data.repo.permits
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Test

class RomInstallationTest {
    private val full = "Pilot (Europe) (En,Fr,De,Es,It) (Rev 1).gba"
    private val short = "Pilot.gba"
    private fun entry(name: String, dir: String = "gba", directory: Boolean = false) =
        LocalFileEntity("gba", name, "pilot (europe) (en,fr,de,es,it) (rev 1)", 64, "$dir/$name", directory, true, 0)
    private fun resolve(request: String, vararg files: LocalFileEntity, extract: Boolean = false) =
        installationFor("direct:ROMs", "gba", request, extract, files.toList())

    @Test fun firstDownloadNeedsNoConfirmation() {
        assertThat(resolve(full).permits(null, full)).isTrue()
    }

    @Test fun retryAfterScanCanUseEmptyDestinationButNeverReplaceUnrelatedFiles() {
        val dir = "psx/Pilot"
        val folder = entry("Pilot", "psx", directory = true).copy(downloadedByApp = false)
        val file = FileInfo("Pilot.m3u", false, 10, 0)
        fun resolveFolder(row: LocalFileEntity, vararg children: FileInfo) =
            installationFor("direct:ROMs", dir, "Pilot.zip", true, listOf(row)) { children.toList() }
        assertThat(resolveFolder(folder)).isEqualTo(Installation.Absent)
        assertThat(resolveFolder(folder, file)).isEqualTo(Installation.Ambiguous)
        val known = folder.copy(downloadedByApp = true)
        assertThat(resolveFolder(known, file)).isEqualTo(Installation.Present(
            RomReplacement("direct:ROMs", dir, listOf("Pilot.m3u"), true)
        ))
        assertThat(resolveFolder(known, file.copy(isDirectory = true))).isEqualTo(Installation.Ambiguous)
    }

    @Test fun bothNamingModesOnlyReplaceTheInstalledName() {
        for ((installed, requested) in listOf(full to short, short to full, full to full)) {
            val decision = resolve(requested, entry(installed)) as Installation.Present
            val approval = decision.replacement
            assertThat(approval.displayPath).isEqualTo("gba/$installed")
            assertThat(decision.permits(null, requested)).isFalse()
            assertThat(decision.permits(approval, installed)).isTrue()
            if (installed != requested) assertThat(decision.permits(approval, requested)).isFalse()
        }
    }

    @Test fun approvalSurvivesProcessRestartButCannotBeUsedForAnotherDestination() {
        val installed = resolve(short, entry(full)) as Installation.Present
        val restored = Json.decodeFromString<RomReplacement>(Json.encodeToString(installed.replacement))
        assertThat(installed.permits(restored, full)).isTrue()
        assertThat(installed.permits(restored.copy(root = "direct:SD"), full)).isFalse()
        assertThat(installed.permits(restored.copy(dir = "other"), full)).isFalse()
        assertThat(installed.permits(restored.copy(names = listOf(short)), full)).isFalse()
        assertThat(resolve(short).permits(restored, full)).isFalse()
    }

    @Test fun existingDuplicatesAndOtherFoldersAreNeverSelectedAutomatically() {
        assertThat(resolve(full, entry(short), entry(full))).isEqualTo(Installation.Ambiguous)
        assertThat(resolve(full, entry(short, "other"))).isEqualTo(Installation.Ambiguous)
        assertThat(resolve(full, entry(short, directory = true))).isEqualTo(Installation.Ambiguous)
    }

    @Test fun changingArchivePolicyCannotCreateSecondCopy() {
        assertThat(resolve("Pilot.zip", entry(full))).isEqualTo(Installation.Ambiguous)
        assertThat(resolve("Pilot.zip", entry("Pilot.zip"), extract = true)).isEqualTo(Installation.Ambiguous)
    }

    @Test fun multiDiscArchiveMatchesTheWholeSetRegardlessOfOrder() {
        val cue = entry("Pilot.cue")
        val disc = entry("Pilot.bin")
        val installed = resolve("Pilot.zip", cue, disc, extract = true) as Installation.Present
        val reverse = resolve("Pilot.zip", disc, cue, extract = true)
        assertThat(reverse.permits(installed.replacement, "Pilot.zip")).isTrue()
        assertThat(reverse.permits(null, "Pilot.zip")).isFalse()
        assertThat(resolve("Pilot.zip", disc, extract = true).permits(installed.replacement, "Pilot.zip")).isFalse()
    }
}
