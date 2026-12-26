package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.FileGateway
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.feature.downloads.engine.Extractor
import com.rommmobile.app.feature.downloads.engine.withRomPublication
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RomPublicationTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir by lazy { folder.newFolder("gba") }
    private val direct by lazy { DirectFileGateway(StorageRoot.Direct(folder.root.path)) }
    private val shared = "README.txt"

    private fun archive(title: String, vararg names: String) = folder.newFile("$title.zip").apply {
        ZipOutputStream(outputStream()).use { zip ->
            for (name in names) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(title.toByteArray())
                zip.closeEntry()
            }
        }
    }

    private suspend fun extract(file: File, gateway: FileGateway = direct) = runCatching {
        Extractor(gateway).extractZip(file, dir.name, ".romm-${file.nameWithoutExtension}.tmp", { false }, {})
    }

    @Test fun overlappingArchivesCannotBothClaimTheSameNote() = runBlocking<Unit> {
        val firstArchive = archive("first", "A.gba", shared)
        val secondArchive = archive("second", "B.gba", shared)
        val blocked = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val slow = object : FileGateway by direct {
            override fun moveWithin(fromRelDir: String, name: String, toRelDir: String): Boolean {
                if (name == shared) {
                    blocked.complete(Unit)
                    check(release.await(10, TimeUnit.SECONDS))
                }
                return direct.moveWithin(fromRelDir, name, toRelDir)
            }
        }
        val first = async(Dispatchers.IO) { extract(firstArchive, slow) }
        val second = try {
            withTimeout(5_000) { blocked.await() }
            async(start = CoroutineStart.UNDISPATCHED) { extract(secondArchive) }
        } finally {
            release.countDown()
        }
        first.await().getOrThrow()
        assertThat(second.await().exceptionOrNull()).isInstanceOf(Extractor.Conflict::class.java)
        assertThat(dir.resolve(shared).readText()).isEqualTo("first")
        assertThat(dir.list()!!.toList()).containsExactly("A.gba", shared)
    }

    @Test fun archiveWaitsForOrdinaryMoveButUnrelatedGameDoesNot() = runBlocking<Unit> {
        val name = "Travel.gba"
        val part = folder.newFile("1.part").apply { writeText("single") }
        val arrived = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val single = async {
            withRomPublication(dir.name, listOf(name), {}) {
                check(!direct.exists(dir.name, name))
                arrived.complete(Unit)
                release.await()
                direct.moveIn(part, dir.name, name)
            }
        }
        arrived.await()
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { extract(archive("packed", name)) }
        try {
            assertThat(waiting.isCompleted).isFalse()
            withTimeout(2_000) { extract(archive("other", "Other.gba")).getOrThrow() }
        } finally { release.complete(Unit) }
        assertThat(single.await()).isTrue()
        assertThat(waiting.await().exceptionOrNull()).isInstanceOf(Extractor.Conflict::class.java)
        assertThat(dir.resolve(name).readText()).isEqualTo("single")
        assertThat(dir.resolve("Other.gba").readText()).isEqualTo("other")
        assertThat(dir.list()!!.toList()).containsExactly(name, "Other.gba")
    }

    @Test fun ordinaryMoveRechecksAfterArchiveAndCannotOverwriteItsOutput() = runBlocking<Unit> {
        val name = "Travel.gba"
        val part = folder.newFile("2.part").apply { writeText("single") }
        val inside = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val extractor = Extractor(direct) { move ->
            inside.complete(Unit)
            release.await()
            move()
        }
        val zipped = async {
            extractor.extractZip(archive("packed", name), dir.name, ".romm-1.tmp", { false }, {})
        }
        inside.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            withRomPublication(dir.name, listOf(name), {}) {
                !direct.exists(dir.name, name) && direct.moveIn(part, dir.name, name)
            }
        }
        try { assertThat(second.isCompleted).isFalse() } finally { release.complete(Unit) }
        zipped.await()
        assertThat(second.await()).isFalse()
        assertThat(dir.resolve(name).readText()).isEqualTo("packed")
        assertThat(part.readText()).isEqualTo("single")
    }

    @Test fun pauseWhileWaitingLeavesTheFirstOwnerAndNoStagingDirectory() = runBlocking<Unit> {
        val name = "Travel.gba"
        var abort = false
        val held = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = async {
            withRomPublication("GBA", listOf(name.uppercase()), {}) {
                held.complete(Unit)
                release.await()
            }
        }
        held.await()
        try {
            val waiting = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching {
                    Extractor(direct).extractZip(archive("packed", name), dir.name, ".romm-1.tmp", { abort }, {})
                }
            }
            abort = true
            assertThat(withTimeout(2_000) { waiting.await() }.exceptionOrNull()).isInstanceOf(Extractor.Aborted::class.java)
            assertThat(first.isCompleted).isFalse()
            assertThat(dir.list()!!.toList()).isEmpty()
        } finally { release.complete(Unit) }
        first.await()
    }

    @Test fun cancelledWaiterAndFailedOwnerReleaseExactlyTheirClaims() = runBlocking<Unit> {
        val names = listOf("Disc1.bin", "Disc2.bin")
        val held = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = async {
            runCatching {
                withRomPublication("psx", names, {}) {
                    held.complete(Unit)
                    release.await()
                    throw IOException("publication failed")
                }
            }
        }
        held.await()
        val waiter = async(start = CoroutineStart.UNDISPATCHED) {
            withRomPublication("psx", names.reversed() + "unrelated.bin", {}) { error("must not enter") }
        }
        try {
            waiter.cancelAndJoin()
            withTimeout(2_000) { withRomPublication("psx", listOf("unrelated.bin"), {}) { Unit } }
            withTimeout(2_000) { withRomPublication("saturn", names, {}) { Unit } }
            val last = async(start = CoroutineStart.UNDISPATCHED) {
                withRomPublication("psx", names.reversed(), {}) { true }
            }
            assertThat(last.isCompleted).isFalse()
            release.complete(Unit)
            assertThat(withTimeout(2_000) { last.await() }).isTrue()
        } finally { release.complete(Unit) }
        assertThat(first.await().exceptionOrNull()).isInstanceOf(IOException::class.java)
    }

    @Test fun singleMemberIsRecheckedAtTheLastMoment() = runBlocking<Unit> {
        val name = "Travel.gba"
        val extractor = Extractor(direct) { move ->
            dir.resolve(name).writeText("external")
            move()
        }
        val error = runCatching {
            extractor.extractZip(archive("packed", name), dir.name, ".romm-1.tmp", { false }, {})
        }.exceptionOrNull()
        assertThat(error).isInstanceOf(Extractor.Conflict::class.java)
        assertThat(dir.resolve(name).readText()).isEqualTo("external")
    }
}
