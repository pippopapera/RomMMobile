package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.data.mapping.FolderCandidate
import com.rommmobile.app.data.mapping.PlatformMap
import com.rommmobile.app.data.mapping.PlatformMapFile
import com.rommmobile.app.data.prefs.Launcher
import kotlinx.serialization.json.Json
import org.junit.Test
import java.io.File

/** Runs against the shipped platform_map.json: the folders below are the ones ES-DE 3.5.0 creates. */
class FolderRankingTest {
    private val map = PlatformMap(
        Json { ignoreUnknownKeys = true }.decodeFromString<PlatformMapFile>(File("src/main/assets/platform_map.json").readText()),
    )

    private fun first(slug: String, vararg dirs: Pair<String, Int>, launcher: Launcher = Launcher.ESDE): String =
        map.rankCandidates(slug, launcher, dirs.map { FolderCandidate(it.first, it.second) }).first().relDir

    @Test
    fun `empty folders fall back to the main system of the launcher`() {
        assertThat(first("snes", "sfc" to 0, "snes" to 0, "snesna" to 0)).isEqualTo("snes")
        assertThat(first("nes", "famicom" to 0, "nes" to 0)).isEqualTo("nes")
        assertThat(first("genesis", "genesis" to 0, "megadrive" to 0, "megadrivejp" to 0)).isEqualTo("megadrive")
        assertThat(first("sms", "mark3" to 0, "mastersystem" to 0)).isEqualTo("mastersystem")
        assertThat(first("zxs", "zx81" to 0, "zxspectrum" to 0)).isEqualTo("zxspectrum")
        assertThat(first("videopac-g7400", "odyssey2" to 0, "videopac" to 0)).isEqualTo("videopac")
    }

    @Test
    fun `games already on disk win over the main system`() {
        assertThat(first("snes", "sfc" to 12, "snes" to 0, "snesna" to 0)).isEqualTo("sfc")
        assertThat(first("arcade", "arcade" to 0, "fbneo" to 0, "mame" to 300)).isEqualTo("mame")
    }

    @Test
    fun `empty arcade folders prefer fbneo`() {
        assertThat(first("arcade", "arcade" to 0, "cps" to 0, "fba" to 0, "fbneo" to 0, "mame" to 0)).isEqualTo("fbneo")
    }

    @Test
    fun `the main folder follows the launcher`() {
        assertThat(first("genesis", "megadrive" to 0, "genesis" to 0, launcher = Launcher.DAIJISHO)).isEqualTo("genesis")
    }

    @Test
    fun `no candidate is dropped and unknown platforms keep the listing order`() {
        val dirs = listOf(FolderCandidate("b", 0), FolderCandidate("a", 0), FolderCandidate("c", 2))
        assertThat(map.rankCandidates("not-a-platform", Launcher.ESDE, dirs).map { it.relDir }).containsExactly("c", "b", "a").inOrder()
    }
}
