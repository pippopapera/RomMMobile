package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.data.api.RomDto
import com.rommmobile.app.data.api.RomFileDto
import com.rommmobile.app.data.prefs.romNamePreference
import com.rommmobile.app.data.repo.Rom
import com.rommmobile.app.data.repo.RomDownloadContext
import com.rommmobile.app.data.repo.downloadNames
import com.rommmobile.app.data.repo.isArcadePlatform
import com.rommmobile.app.data.repo.toEntity
import com.rommmobile.app.data.repo.toModel
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import org.junit.Test

class RomFileNamesTest {
    private val real = "Flight + (USA) (Rev 1) [Patch].NDS"
    private val member = RomFileDto(11, fileName = real, isTopLevel = false)
    private val nested = RomDto(
        1, fsName = "Pilot v1.2", fsNameNoExt = "Pilot v1.2", fsExtension = "",
        name = "Nova: Pilot", hasNestedSingleFile = true, files = listOf(member),
    )
    private fun RomDto.model() = toEntity(Json, 0).toModel(null, Json)

    @Test fun archiveDownloadUsesContainerExtensionEvenWithOneMember() {
        for (ext in listOf("zip", "7Z", "rar")) {
            val dto = nested.copy(fsName = "set1.$ext", fsExtension = ext,
                files = listOf(member.copy(isTopLevel = true)), hasNestedSingleFile = false)
            assertThat(dto.model().downloadNames(true)?.requested).isEqualTo("set1.$ext")
            assertThat(dto.model().downloadNames(false)?.requested).isEqualTo("Nova Pilot.$ext")
            assertThat(dto.copy(hasNestedSingleFile = true).model().downloadNames(true)?.requested).isEqualTo(real)
        }
    }

    @Test fun firstSetupAndUpgradeKeepTheirChoiceEvenIfNextWasPressedWithoutTapping() {
        assertThat(romNamePreference(null, null)).isFalse()
        assertThat(romNamePreference(null, false)).isFalse()
        assertThat(romNamePreference(null, true)).isTrue()
        for (saved in listOf(false, true)) {
            assertThat(romNamePreference(saved, false)).isEqualTo(saved)
            assertThat(romNamePreference(saved, true)).isEqualTo(saved)
        }
    }

    @Test fun arcadeSetsPreserveCaseAndLegacyTitleIsStillRecognized() {
        for (slug in listOf("arcade", "mame", "mame-advmame", "FBNeo", "fba", "cps", "cps1", "cps2", "cps3",
            "neogeoaes", "neogeomvs", "neogeo", "neo-geo", "naomi", "naomi2", "naomigd", "atomiswave")) {
            assertThat(isArcadePlatform(slug)).isTrue()
            for (ext in listOf("ZIP", "7z")) {
                val rom = RomDto(2, platformSlug = slug, fsName = "set1.$ext", name = "Galaxy", regions = listOf("USA")).model()
                for (preserve in listOf(true, false)) {
                    val names = requireNotNull(rom.downloadNames(preserve))
                    assertThat(names.requested).isEqualTo("set1.$ext")
                    assertThat(names.alternate).isEqualTo("Galaxy.$ext")
                    assertThat(names.variant).isNull()
                }
            }
        }
    }

    @Test fun exceptionsAreLimitedToTheRelevantPlatformsAndFormats() {
        val disk = RomDto(2, fsName = "gdl-0010.chd", name = "Galaxy")
        for (slug in listOf("arcade", "mame", "naomi", "naomi2", "naomigd")) {
            assertThat(disk.model().downloadNames(false, slug)?.requested).isEqualTo("gdl-0010.chd")
        }
        for (slug in listOf("dc", "neogeocd", "neo-geo-pocket", "neo-geo-pocket-color", "gb", "gba", "psx", "custom")) {
            assertThat(disk.model().downloadNames(false, slug)?.requested).isEqualTo("Galaxy.chd")
            assertThat(disk.copy(fsName = "Game (Europe).zip").model().downloadNames(false, slug)?.requested)
                .isEqualTo("Galaxy.zip")
        }
        for (slug in listOf("model2", "model3", "daphne")) {
            assertThat(disk.copy(fsName = "set1.zip").model().downloadNames(false, slug)?.requested).isEqualTo("set1.zip")
        }
        assertThat(nested.model().downloadNames(false, "arcade")?.requested).isEqualTo("Nova Pilot.NDS")
        val set = nested.copy(files = listOf(member.copy(fileName = "set1.ZiP")))
        assertThat(set.model().downloadNames(false, "arcade")?.requested).isEqualTo("set1.ZiP")
    }

    @Test fun tagIsOptionalAndSwitchingModesStillRecognizesTaggedInstalls() {
        val rom = nested.copy(regions = listOf("Europe"), revision = "Rev 1").model()
        val names = requireNotNull(rom.downloadNames(false))
        assertThat(names.requested).isEqualTo("Nova Pilot.NDS")
        assertThat(names.variant).isEqualTo("Nova Pilot (Europe) (Rev 1).NDS")
        assertThat(rom.downloadNames(true)?.candidates).containsExactlyElementsIn(names.candidates)
        assertThat(nested.copy(regions = listOf("../bad")).model().downloadNames(false)?.variant).doesNotContain("/")
        assertThat(nested.copy(name = "星".repeat(90)).model().downloadNames(false)?.requested).isEqualTo(real)
    }

    @Test fun archiveKeysDistinguishDottedVersionsWithoutLosingInnerExtensions() {
        assertThat(Rom.nameKeyOf("Pilot v1.1.zip")).isNotEqualTo(Rom.nameKeyOf("Pilot v1.2.zip"))
        assertThat(Rom.nameKeyOf("Pilot v1.1.gba.zip")).isEqualTo(Rom.nameKeyOf("Pilot v1.1.gba"))
        assertThat(Rom.nameKeyOf("Pilot v1.1.7z")).isEqualTo("pilot v1.1")
        assertThat(Rom.nameKeyOf("Pilot Vol. 2.zip")).isEqualTo("pilot vol. 2")
        assertThat(Rom.nameKeyOf("Game.bin.zip")).isEqualTo("game")
    }

    @Test fun resumedQueueKeepsAlternativeNamesServerAndStorageRoot() {
        val context = RomDownloadContext("http://server", "direct:ROMs", listOf("Galaxy (USA).gba"))
        val restored = Json.decodeFromString<RomDownloadContext>(Json.encodeToString(context))
        assertThat(restored.alternates).containsExactly("Galaxy (USA).gba")
        assertThat(restored.matches("http://server", "direct:ROMs")).isTrue()
        assertThat(restored.matches("http://other", "direct:ROMs")).isFalse()
        assertThat(restored.matches("http://server", "direct:SD")).isFalse()
    }

    @Test fun nestedOriginalUsesFileAndRetainsServerKey() {
        val rom = nested.model()
        assertThat(rom.downloadNames(true)?.requested).isEqualTo(real)
        assertThat(rom.fsName).isEqualTo("Pilot v1.2")
        assertThat(rom.nameKey).isEqualTo(nested.copy(files = emptyList()).model().nameKey)
        assertThat(rom.nameKey).isNotEqualTo(nested.copy(fsName = "Pilot v1.3").model().nameKey)
    }

    @Test fun titlePreservesSuffixAndSanitizesPathCharacters() {
        assertThat(nested.model().downloadNames(false)?.requested).isEqualTo("Nova Pilot.NDS")
        assertThat(nested.copy(name = "Galaxy / Moon?.nds").model().downloadNames(false)?.requested).isEqualTo("Galaxy Moon.NDS")
        assertThat(nested.copy(name = " .. / ").model().downloadNames(false)?.requested).isEqualTo(real)
    }

    @Test fun folderAndUnsafeMemberAreNeverUsedAsFiles() {
        assertThat(nested.copy(files = emptyList()).model().downloadNames(true)?.requested).isNull()
        for (invalid in listOf("../x.nds", "d\\x.nds", "Game", "", "..", "Bad\nName.nds")) {
            val rom = nested.copy(files = listOf(member.copy(fileName = invalid))).model()
            assertThat(rom.downloadNames(true)?.requested).isNull()
            assertThat(rom.downloadNames(false)?.requested).isNull()
        }
    }

    @Test fun flatFilesWorkWithOrWithoutHashesAndDetails() {
        for (hash in listOf(null, "1234")) {
            val rom = RomDto(2, name = "Pilot", fsName = real, md5Hash = hash).model()
            assertThat(rom.downloadNames(true)?.requested).isEqualTo(real)
            assertThat(rom.downloadNames(false)?.requested).isEqualTo("Pilot.NDS")
        }
    }

    @Test fun availableMetadataRestoresMissingExtension() {
        val dto = RomDto(2, fsNameNoExt = "Pilot (EU)", fsExtension = ".nds")
        assertThat(dto.model().downloadNames(true)?.requested).isEqualTo("Pilot (EU).nds")
        assertThat(dto.copy(fsName = "Pilot (EU)").model().downloadNames(true)?.requested).isEqualTo("Pilot (EU).nds")
        assertThat(dto.copy(fsName = "Pilot (EU).nds", files = listOf(member.copy(fileName = "Pilot"))).model().downloadNames(true)?.requested).isEqualTo("Pilot (EU).nds")
    }

    @Test fun multipleMembersAlwaysDownloadAsOneArchive() {
        val multi = nested.copy(files = listOf(member, member.copy(id = 12)))
        for (dto in listOf(multi, multi.copy(files = emptyList(), hasMultipleFiles = true))) {
            for (preserve in listOf(true, false)) assertThat(dto.model().downloadNames(preserve)?.requested).isEqualTo("Pilot v1.2.zip")
        }
    }

    @Test fun singleArchiveKeepsInternalExtensionAndTagsByDefault() {
        val archive = "星 (Japan) [T+Eng].bin.7z"
        val rom = nested.copy(files = listOf(member.copy(fileName = archive))).model()
        assertThat(rom.downloadNames(true)?.requested).isEqualTo(archive)
        assertThat(rom.downloadNames(false)?.requested).isEqualTo("Nova Pilot.7z")
    }
}
