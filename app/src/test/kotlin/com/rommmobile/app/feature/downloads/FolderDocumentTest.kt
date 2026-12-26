package com.rommmobile.app.feature.downloads

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FolderDocumentTest {
    @get:Rule val temporary: TemporaryFolder = TemporaryFolder.builder().assureDeletion().build()

    private val mount = "/storage/D9A5-5576"
    private val root = mount + "/ROMs"
    private val dir = root + "/gba"

    private fun decide(
        folder: String = dir,
        base: String? = root,
        relative: String = "gba",
        file: String = "Test.gba",
        result: String = folder + "/" + file,
        valid: Boolean = true,
        extracted: Boolean = false,
    ) = folderDocument(result, base, relative, file, extracted) { id, prefix, intended ->
        valid && id == "D9A5-5576" && prefix == mount && folder == intended
    }.document

    @Test fun ordinaryPrimaryAndUnknownProvidersKeepTheirOriginalRoute() {
        for (root in listOf("/storage/emulated/0", "/storage/emulated/10", "/sdcard", "/data", "/storage/42")) {
            assertFalse(possibleRemovablePath(root))
            assertEquals(FolderDocument.Unchanged, folderDocument(root + "/f", root, "", "f", false) { _, _, _ ->
                error("no volume lookup on this path")
            }.document)
        }
        assertEquals(FolderDocument.Unchanged, decide(base = null))
    }

    @Test fun directAndConfirmedExternalDocumentsVolume() {
        assertEquals(FolderDocument.Removable("D9A5-5576:ROMs/gba"), decide())
        assertEquals(FolderDocument.Removable("D9A5-5576:ROMs/gba"), decide(file = "Game.zip", result = dir, extracted = true))
        assertEquals(FolderDocument.Removable("D9A5-5576:ROMs/gba"), decide(base = mount, relative = "ROMs/gba"))
        assertEquals(FolderDocument.Removable("D9A5-5576:ROMs"), decide(folder = root, relative = ""))
    }

    @Test fun encodeOnlyAtTheAndroidBoundary() {
        val relative = "psx/Été + #2 (99%)"
        val game = root + "/" + relative
        assertEquals(FolderDocument.Removable("D9A5-5576:ROMs/" + relative),
            decide(folder = game, relative = relative, file = "Œuvre.zip", result = game, extracted = true))
    }

    @Test fun longVolumeIdMustBeConfirmedExactly() {
        val vol = "1bfde617-34d8-40ba-90c7-f1b1b263b05a"
        val parent = "/storage/" + vol
        val folder = parent + "/ROMs/gba"
        assertEquals(FolderDocument.Removable(vol + ":ROMs/gba"),
            folderDocument(folder, parent + "/ROMs", "gba", "X.zip", true) { uuid, path, intended ->
                uuid == vol && path == parent && folder == intended
            }.document)
        assertEquals(FolderDocument.Clipboard, decide(valid = false))
    }

    @Test fun noInferredVolumeRootOrOtherDirectory() {
        assertEquals(FolderDocument.Clipboard, decide(base = mount, relative = "", folder = mount))
        assertEquals(FolderDocument.Clipboard, decide(base = "/storage/DEAD-BEEF/ROMs"))
        assertEquals(FolderDocument.Clipboard, decide(base = "/storage/D9A5-5576-old/ROMs"))
        assertEquals(FolderDocument.Clipboard, decide(base = root + "2"))
        assertEquals(FolderDocument.Clipboard, decide(folder = root, result = dir))
        assertEquals(FolderDocument.Clipboard, decide(result = dir + "/Other.gba"))
        assertEquals(FolderDocument.Clipboard, decide(file = "../x"))
        assertEquals(FolderDocument.Clipboard, decide(file = "sub/game"))
    }

    @Test fun traversalUnpairedSurrogatesControlsAndAmbiguousEscapes() {
        for (bad in listOf("..", "a/../b", ".", "a/./b", "a//b", "a/", "/foo", "a\\b", "a:b",
            "a\u0000b", "bad\ud800", "a\nb", "%2e%2E", "%252e", "%2f", "a%5Cb", "%00")) {
            val path = root + "/" + bad
            assertEquals(bad, FolderDocument.Clipboard, decide(folder = path, relative = bad))
            assertEquals(bad, FolderDocument.Clipboard, decide(folder = path + "/gba", base = path))
        }
    }

    @Test fun disconnectedCardKeepsExactExtractedDirectory() {
        val relative = "psx/Été + #2 (99%)"
        val path = root + "/" + relative
        val target = folderDocument(path, root, relative, "Game.7Z", true) { _, _, folder ->
            assertEquals(path, folder)
            false
        }
        assertEquals(FolderTarget(path, FolderDocument.Clipboard), target)
        assertEquals(FolderTarget(root, FolderDocument.Clipboard),
            folderDocument(root, root, "", "Game.ZIP", true) { _, _, _ -> throw SecurityException() })
    }

    @Test fun removedFileAndRetainedArchiveUseTheirExactRecordedParent() {
        for (file in listOf("Travel.gba", "Game.zip", "Game.7z")) {
            val target = folderDocument(dir + "/" + file, root, "gba", file, false) { _, _, folder ->
                assertEquals(dir, folder)
                throw java.nio.file.NoSuchFileException(file)
            }
            assertEquals(FolderTarget(dir, FolderDocument.Clipboard), target)
        }
    }

    @Test fun contradictoryResultsStayVerbatimAndCannotGrantAccess() {
        for ((path, extracted) in listOf(
            dir to false, dir + "/Game.zip" to true, root to true, dir + "/Other.zip" to false,
            dir + "//Game.zip" to false, root + "/../Elsewhere" to true,
        )) {
            val target = folderDocument(path, root, "gba", "Game.zip", extracted) { _, _, _ ->
                fail("An inconsistent target must not be queried")
                true
            }
            assertEquals(FolderTarget(path, FolderDocument.Clipboard), target)
        }
    }

    @Test fun exactPhysicalDirectoryAndFile() {
        val isolated = temporary.root.canonicalFile.toPath()
        val folder = Files.createDirectories(isolated.resolve("ROMs/gba"))
        val regular = Files.createFile(folder.resolve("Test.gba"))
        assertTrue(exactFolderPath(regular, folder, isolated))
        assertTrue(exactFolderPath(folder, folder, isolated))
        assertFalse(exactFolderPath(folder, isolated, isolated))
        assertFalse(exactFolderPath(regular, isolated.resolve("ROMs"), isolated))
        assertFalse(exactFolderPath(regular, folder, folder.resolve("other")))
        val bad = folder.resolve("../gba")
        assertFalse(exactFolderPath(bad, bad, isolated))
        val sibling = Files.createDirectories(isolated.resolve("ROMs/other"))
        val alias = isolated.resolve("alias")
        try {
            Files.createSymbolicLink(alias, sibling)
        } catch (_: java.nio.file.FileSystemException) {
            println("Link creation unavailable on this host")
            return
        }
        assertFalse(exactFolderPath(alias, alias, isolated))
        val nested = Files.createDirectory(sibling.resolve("nested"))
        assertTrue(exactFolderPath(nested, nested, isolated))
        assertFalse(exactFolderPath(alias.resolve("nested"), alias.resolve("nested"), isolated))
        println("Physical link and ancestor rejected")
    }
}
