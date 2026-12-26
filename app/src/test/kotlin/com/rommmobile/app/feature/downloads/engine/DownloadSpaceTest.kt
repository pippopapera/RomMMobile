package com.rommmobile.app.feature.downloads.engine

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.StorageRoot
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadSpaceTest {
    @get:Rule val folder = TemporaryFolder()
    private val mib = 1024L * 1024

    @Test fun resumedGigabyteNeedsOnlyTheSuffixInCacheButTheFullFileOnSd() {
        val total = 1024 * mib
        val part = 900 * mib
        assertThat(hasCacheSpace(156 * mib, total, part)).isTrue()
        assertThat(hasCacheSpace(156 * mib - 1, total, part)).isFalse()
        assertThat(hasPublicationSpace(256 * mib, total, extract = false, rename = false)).isFalse()
        assertThat(hasPublicationSpace(1200 * mib, total, extract = false, rename = false)).isTrue()
    }

    @Test fun fullRestartCanReclaimAnOldPartButUnknownSpaceNeverBlocks() {
        assertThat(hasCacheSpace(100 * mib, 256 * mib, 220 * mib)).isTrue()
        assertThat(hasCacheSpace(100 * mib, 256 * mib, 0)).isFalse()
        assertThat(hasCacheSpace(-1, Long.MAX_VALUE, 0)).isTrue()
        assertThat(hasCacheSpace(1024, Long.MAX_VALUE, 0)).isFalse()
        assertThat(hasPublicationSpace(-1, Long.MAX_VALUE, extract = true, rename = false)).isTrue()
        assertThat(hasPublicationSpace(1024, Long.MAX_VALUE, extract = false, rename = false)).isFalse()
    }

    @Test fun directRenameCanFinishAtEofEvenOnAnAlmostFullVolume() {
        val part = folder.newFile("1.part")
        val destination = folder.newFolder("library")
        val gateway = DirectFileGateway(StorageRoot.Direct(destination.path))
        val rename = gateway.canRenamePart(part, "new-folder", false) { 1L }
        assertThat(rename).isTrue()
        assertThat(hasPublicationSpace(0, 2048 * mib, extract = false, rename)).isTrue()
        assertThat(hasPublicationSpace(0, 2048 * mib, extract = true, rename)).isFalse()
        assertThat(gateway.canRenamePart(part, "", true) { 1L }).isFalse()
        assertThat(gateway.canRenamePart(part, "", false) { if (it == destination) 2L else 1L }).isFalse()
    }

    @Test fun publicationRechecksSpaceLostDuringDownloadAndAccountsForExtraction() {
        val total = 256 * mib
        assertThat(hasPublicationSpace(800 * mib, total, extract = true, rename = false)).isTrue()
        assertThat(hasPublicationSpace(400 * mib, total, extract = true, rename = false)).isFalse()
        assertThat(hasPublicationSpace(400 * mib, total, extract = false, rename = false)).isTrue()
    }

    @Test fun onlyAFailureOfThisDeviceKeepsTheVerifiedArchive() {
        assertThat(OutOfMemoryError("Failed to allocate a 268435472 byte allocation").leavesArchiveUsable()).isTrue()
        assertThat(IOException("write failed: ENOSPC").leavesArchiveUsable()).isTrue()
        assertThat(IOException("Checksum verification failed").leavesArchiveUsable()).isFalse()
        assertThat(IllegalStateException("broken header").leavesArchiveUsable()).isFalse()
    }

    @Test fun diskFullCanSurfaceAsAWrappedErrorButConnectionDropsAreDifferent() {
        assertThat(IOException("write failed: ENOSPC").isNoSpace()).isTrue()
        assertThat(IllegalStateException(IOException("No space left on device")).isNoSpace()).isTrue()
        assertThat(IOException("unexpected end of stream").isNoSpace()).isFalse()
        assertThat(IOException("read failed: EIO").isNoSpace()).isFalse()
    }

    @Test fun delayed206CannotAppendToAnEvictedOrTruncatedPrefixEvenWithAValidDigest() {
        val payload = ByteArray(1000) { it.toByte() }
        val part = folder.newFile("2.part")
        for (remaining in listOf(0, 300)) {
            part.writeBytes(payload.copyOf(600))
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(part.readBytes())
            if (remaining == 0) assertThat(part.delete()).isTrue() else part.writeBytes(payload.copyOf(remaining))
            assertThat(resumeRange(206, 600, "bytes 600-999/1000", 400)).isEqualTo(ResumeRange.Transfer(true, 1000))
            FileOutputStream(part, true).use { output ->
                val error = runCatching { output.checkResumeOffset(600) }.exceptionOrNull()
                assertThat(error).isInstanceOf(InvalidPartLength::class.java)
                // Simulate the old unchecked append. The digest alone would pass.
                output.write(payload, 600, 400)
                digest.update(payload, 600, 400)
            }
            assertThat(digest.digest()).isEqualTo(MessageDigest.getInstance("SHA-256").digest(payload))
            assertThat(runCatching { part.checkPartLength(1000) }.exceptionOrNull())
                .isInstanceOf(InvalidPartLength::class.java)
        }
    }

    @Test fun eof416StillRequiresTheCompleteFileAndAnIntactResumeCanFinish() {
        val part = folder.newFile("3.part").apply { writeBytes(ByteArray(600)) }
        FileOutputStream(part, true).use { output ->
            output.checkResumeOffset(600)
            output.write(ByteArray(400))
        }
        assertThat(resumeRange(416, 1000, "bytes */1000", 0)).isEqualTo(ResumeRange.Complete)
        part.checkPartLength(1000)
        part.writeBytes(ByteArray(999))
        assertThat(runCatching { part.checkPartLength(1000) }.exceptionOrNull()).isInstanceOf(InvalidPartLength::class.java)
        assertThat(part.delete()).isTrue()
        assertThat(runCatching { part.checkPartLength(1000) }.exceptionOrNull()).isInstanceOf(InvalidPartLength::class.java)
    }
}
