package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.data.api.RomDto
import com.rommmobile.app.data.api.RomFileDto
import com.rommmobile.app.data.repo.downloadFileName
import com.rommmobile.app.data.repo.toEntity
import com.rommmobile.app.data.repo.toModel
import kotlinx.serialization.json.Json
import org.junit.Test

class RomFileNamesTest {
    private val real = "Flight + (USA) (Rev 1) [Patch].NDS"
    private val member = RomFileDto(11, fileName = real, isTopLevel = false)
    private val nested = RomDto(
        1, fsName = "Pilot v1.2", fsNameNoExt = "Pilot v1.2", fsExtension = "",
        name = "Nova: Pilot", hasNestedSingleFile = true, files = listOf(member),
    )
    private fun RomDto.model() = toEntity(Json, 0).toModel(null, Json)

    @Test fun nestedOriginalUsesFileAndRetainsServerKey() {
        val rom = nested.model()
        assertThat(rom.downloadFileName(true)).isEqualTo(real)
        assertThat(rom.fsName).isEqualTo("Pilot v1.2")
        assertThat(rom.nameKey).isEqualTo(nested.copy(files = emptyList()).model().nameKey)
        assertThat(rom.nameKey).isNotEqualTo(nested.copy(fsName = "Pilot v1.3").model().nameKey)
    }

    @Test fun titlePreservesSuffixAndSanitizesPathCharacters() {
        assertThat(nested.model().downloadFileName(false)).isEqualTo("Nova Pilot.NDS")
        assertThat(nested.copy(name = "Galaxy / Moon?.nds").model().downloadFileName(false)).isEqualTo("Galaxy Moon.NDS")
        assertThat(nested.copy(name = " .. / ").model().downloadFileName(false)).isEqualTo(real)
    }

    @Test fun folderAndUnsafeMemberAreNeverUsedAsFiles() {
        assertThat(nested.copy(files = emptyList()).model().downloadFileName(true)).isNull()
        for (invalid in listOf("../x.nds", "d\\x.nds", "Game", "", "..", "Bad\nName.nds")) {
            val rom = nested.copy(files = listOf(member.copy(fileName = invalid))).model()
            assertThat(rom.downloadFileName(true)).isNull()
            assertThat(rom.downloadFileName(false)).isNull()
        }
    }

    @Test fun flatFilesWorkWithOrWithoutHashesAndDetails() {
        for (hash in listOf(null, "1234")) {
            val rom = RomDto(2, name = "Pilot", fsName = real, md5Hash = hash).model()
            assertThat(rom.downloadFileName(true)).isEqualTo(real)
            assertThat(rom.downloadFileName(false)).isEqualTo("Pilot.NDS")
        }
    }

    @Test fun availableMetadataRestoresMissingExtension() {
        val dto = RomDto(2, fsNameNoExt = "Pilot (EU)", fsExtension = ".nds")
        assertThat(dto.model().downloadFileName(true)).isEqualTo("Pilot (EU).nds")
        assertThat(dto.copy(fsName = "Pilot (EU)").model().downloadFileName(true)).isEqualTo("Pilot (EU).nds")
        assertThat(dto.copy(fsName = "Pilot (EU).nds", files = listOf(member.copy(fileName = "Pilot"))).model().downloadFileName(true)).isEqualTo("Pilot (EU).nds")
    }

    @Test fun multipleMembersAlwaysDownloadAsOneArchive() {
        val multi = nested.copy(files = listOf(member, member.copy(id = 12)))
        for (dto in listOf(multi, multi.copy(files = emptyList(), hasMultipleFiles = true))) {
            for (preserve in listOf(true, false)) assertThat(dto.model().downloadFileName(preserve)).isEqualTo("Pilot v1.2.zip")
        }
    }

    @Test fun singleArchiveKeepsInternalExtensionAndTagsByDefault() {
        val archive = "星 (Japan) [T+Eng].bin.7z"
        val rom = nested.copy(files = listOf(member.copy(fileName = archive))).model()
        assertThat(rom.downloadFileName(true)).isEqualTo(archive)
        assertThat(rom.downloadFileName(false)).isEqualTo("Nova Pilot.7z")
    }
}
