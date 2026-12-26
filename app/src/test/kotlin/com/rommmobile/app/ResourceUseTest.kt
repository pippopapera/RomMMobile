package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.util.logTail
import com.rommmobile.app.data.api.RomDto
import com.rommmobile.app.data.api.RomFileDto
import com.rommmobile.app.data.api.SiblingDto
import com.rommmobile.app.data.db.CollectionEntity
import com.rommmobile.app.data.db.CollectionKind
import com.rommmobile.app.data.db.changedCollections
import com.rommmobile.app.data.repo.prepare
import com.rommmobile.app.data.repo.toModel
import com.rommmobile.app.di.AppModule
import com.rommmobile.app.feature.library.LetterEntry
import com.rommmobile.app.feature.library.letterAtAnchor
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ResourceUseTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun rotatedLogReturnsOnlyTheRequestedTailInOrder() {
        val older = folder.newFile()
        val newer = folder.newFile()
        older.writeText((1..12000).joinToString("\r\n") { "È-$it" })
        newer.writeText("a\n\nb\n")
        assertThat(logTail(older, newer, 0)).isEmpty()
        assertThat(logTail(older, newer, 2)).containsExactly("", "b").inOrder()
        assertThat(logTail(older, newer, 5)).containsExactly("È-11999", "È-12000", "a", "", "b").inOrder()
        assertThat(logTail(older, newer, 200)).hasSize(200)
        newer.delete()
        assertThat(logTail(older, newer, 1)).containsExactly("È-12000")
        older.delete()
        assertThat(logTail(older, newer, 1)).isEmpty()
    }

    @Test fun onlinePageMatchesTheOfflineRoundTripIncludingNullableSiblings() {
        val json = AppModule.json()
        for (size in listOf(0, 1, 40, 240)) {
            val dto = RomDto(
                id = 42, fsNameNoExt = "Città 星", fsExtension = ".bin", platformSlug = "console",
                pathCoverLarge = "/larger", pathCoverSmall = "/smaller", urlCover = "https://cdn.example/cover",
                regions = listOf("France", "Italy"), languages = listOf("it", "fr"),
                files = List(size) { i -> RomFileDto(
                    i, fileName = "Disc $i.bin", fileSizeBytes = 5000000000L + i, isTopLevel = i % 2 == 0,
                    filePath = if (i % 3 == 0) null else "sub", md5Hash = "m$i", sha1Hash = "s$i", crcHash = "c$i",
                ) },
                siblingRoms = List(size) { i -> SiblingDto(i, name = if (i % 2 == 0) null else "V$i", isMainSibling = i == 0) },
            )
            val prepared = dto.prepare(json, 1234L)
            assertThat(prepared.entity.cachedAt).isEqualTo(1234L)
            for (base in listOf(null, "https://server.example/sub/")) {
                val model = prepared.toModel(base)
                assertThat(model.files).hasSize(size)
                assertThat(model.siblings).hasSize(size)
                assertThat(model).isEqualTo(prepared.entity.toModel(base, json))
            }
        }
    }

    @Test fun batchedRefreshKeepsStoredOrderAndLastWriteWins() {
        val rows = List(1201) { i ->
            CollectionEntity("virtual:$i", CollectionKind.VIRTUAL, "$i", "Title", null, 2, "path", "genre", false, i)
        }
        assertThat(changedCollections(rows, rows)).isEmpty()
        val changed = rows.toMutableList()
        changed[0] = rows[0].copy(coverPaths = "updated")
        changed[1] = rows[1].copy(description = "extra")
        changed[4] = rows[4].copy(sortOrder = 8)
        changed[399] = rows[400].copy(romCount = 100)
        changed[402] = rows[402].copy(virtualType = null)
        changed.add(rows.first().copy(isFavorite = true))
        changed.add(rows.first())
        changed.add(rows.first().copy(key = "new"))
        val actual = rows.associateByTo(linkedMapOf()) { it.key }
        for (batch in changed.chunked(400)) {
            val stored = batch.mapNotNull { actual[it.key] }.distinctBy { it.key }
            changedCollections(batch, stored).forEach { actual[it.key] = it }
        }
        val expected = (rows + changed).associateBy { it.key }
        assertThat(actual.entries.toList()).containsExactlyElementsIn(expected.entries).inOrder()
    }

    @Test fun letterMatchesOriginalWithMissingOffsetsTiesAndReorderedRows() {
        val grid = listOf(LetterEntry("A", 12), LetterEntry("B", null), LetterEntry("C", 0),
            LetterEntry("D", 12), LetterEntry("#", 3), LetterEntry("@", 23))
        repeat(30) { seed ->
            val list = grid.shuffled(kotlin.random.Random(seed))
            for (anchor in -1..30) {
                val reference = list.filter { it.offset != null && it.offset <= anchor }.maxByOrNull { it.offset!! }
                assertThat(list.letterAtAnchor(anchor)).isEqualTo(reference)
            }
        }
    }
}
