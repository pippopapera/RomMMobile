package com.rommmobile.app.feature.downloads.engine

import com.google.common.truth.Truth.assertThat
import okhttp3.Request
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ResumeValidatorTest {
    @get:Rule val folder = TemporaryFolder()
    private val url = "https://example.invalid/a.zip?user=local"
    private val v1 = "\"file-a\""
    private val v2 = "\"file-b\""
    private val part get() = File(folder.root, "8.part")

    @Test fun matchingArchiveResumesWithBothHeaders() {
        ResumeValidator(part, url, false).replace(v1)
        val resume = ResumeValidator(part, url, false)
        val builder = Request.Builder().url(url)
        assertThat(resume.configure(builder, 584)).isEqualTo(584)
        assertThat(builder.build().header("If-Range")).isEqualTo(v1)
        assertThat(builder.build().header("Accept-Encoding")).isEqualTo("identity")
        assertThat(builder.build().header("Range")).isEqualTo("bytes=584-")
        assertThat(resume.matches(206, v1)).isTrue()
        assertThat(resume.matches(416, v1)).isTrue()
        assertThat(part.resumeTag.readText()).doesNotContain("example.invalid")
    }

    @Test fun anEncodedRangeOrFullFallbackCannotBeWrittenAsRawData() {
        for (checksFile in listOf(false, true)) {
            val saved = ResumeValidator(part, url, checksFile)
            saved.replace(v1)
            saved.configure(Request.Builder().url(url), 584)
            assertThat(saved.matches(206, v1, "gzip")).isFalse()
            assertThat(saved.matches(200, v2, "br")).isFalse()
            assertThat(saved.matches(200, v2, "Identity")).isTrue()
            assertThat(saved.matches(206, v1, "identity")).isTrue()
            assertThat(saved.matches(503, null, "gzip")).isTrue()
        }
    }

    @Test fun sameLengthButDifferentArchiveNeverAppendsOrAcceptsEof() {
        ResumeValidator(part, url, false).replace(v1)
        val resume = ResumeValidator(part, url, false)
        resume.configure(Request.Builder().url(url), 584)
        assertThat(resumeRange(206, 584, "bytes 584-1216/1217", 633)).isEqualTo(ResumeRange.Transfer(true, 1217))
        for (tag in listOf(v2, "W/$v1", null)) {
            assertThat(resume.matches(206, tag)).isFalse()
            assertThat(resume.matches(416, tag)).isFalse()
        }
        assertThat(resume.matches(200, v2)).isTrue()
        assertThat(resume.matches(503, null)).isTrue()
    }

    @Test fun missingWeakOrInvalidValidatorsRestartFromZero() {
        for (tag in listOf(null, "W/$v1", "tag", "\"a\nb\"", "$v1, $v2", "\"" + "a".repeat(1024) + "\"")) {
            val saved = ResumeValidator(part, url, false)
            saved.replace(v1)
            saved.replace(tag)
            assertThat(part.resumeTag.exists()).isFalse()
            val builder = Request.Builder().url(url)
            assertThat(ResumeValidator(part, url, false).configure(builder, 12)).isEqualTo(0)
            assertThat(builder.build().header("Range")).isNull()
            assertThat(builder.build().header("If-Range")).isNull()
        }
    }

    @Test fun markerIsBoundToOneUrlAndCannotSurviveTruncationOrCorruption() {
        val saved = ResumeValidator(part, url, false)
        saved.replace(v1)
        assertThat(ResumeValidator(part, url + "2", false).configure(Request.Builder(), 12)).isEqualTo(0)
        assertThat(ResumeValidator(part, url, false).configure(Request.Builder(), 0)).isEqualTo(0)
        part.resumeTag.appendText("\r\nUnexpected: 1")
        assertThat(ResumeValidator(part, url, false).configure(Request.Builder(), 12)).isEqualTo(0)
        saved.replace(v2)
        val builder = Request.Builder().url(url)
        assertThat(ResumeValidator(part, url, false).configure(builder, 8)).isEqualTo(8)
        assertThat(builder.build().header("If-Range")).isEqualTo(v2)
    }

    @Test fun aPlainFileVerifiedInFullRetainsRangeEvenWithoutEntityTag() {
        val resume = ResumeValidator(part, url, true)
        val builder = Request.Builder().url(url)
        resume.replace(v1)
        assertThat(part.resumeTag.exists()).isFalse()
        assertThat(resume.configure(builder, 4294967296L)).isEqualTo(4294967296L)
        assertThat(builder.build().header("Range")).isEqualTo("bytes=4294967296-")
        assertThat(builder.build().header("If-Range")).isNull()
        assertThat(resume.matches(206, null)).isTrue()
    }
}
