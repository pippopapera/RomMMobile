package com.rommmobile.app.feature.downloads.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ResumeRangeTest {
    @Test fun fullResponseRestartsInsteadOfAppendingToPartialFile() {
        assertThat(resumeRange(200, 17, null, 40)).isEqualTo(ResumeRange.Transfer(false, 40))
        assertThat(resumeRange(200, 17, null, -1)).isEqualTo(ResumeRange.Transfer(false, null))
    }

    @Test fun acceptsOnlyTheRequestedSuffixAndKeepsTotalForChunkedBodies() {
        for (length in listOf(6L, -1L)) {
            assertThat(resumeRange(206, 4, "bytes 4-9/10", length)).isEqualTo(ResumeRange.Transfer(true, 10))
        }
        assertThat(resumeRange(206, 9, "Bytes 9-9/10", 1)).isEqualTo(ResumeRange.Transfer(true, 10))
        assertThat(resumeRange(206, 0, "bytes 0-9/10", 10)).isEqualTo(ResumeRange.Transfer(false, 10))
    }

    @Test fun rejectsOverlapsGapsAndWrongBodyLengths() {
        assertThat(resumeRange(206, 4, "bytes 3-9/10", 7)).isEqualTo(ResumeRange.Reset)
        assertThat(resumeRange(206, 4, "bytes 5-9/10", 5)).isEqualTo(ResumeRange.Reset)
        for (length in listOf(0L, 5L, 7L)) {
            assertThat(resumeRange(206, 4, "bytes 4-9/10", length)).isEqualTo(ResumeRange.Reset)
        }
    }

    @Test fun refusesToPublishAnUnprovenEndOfFile() {
        for (header in listOf(null, "bytes 4-9/*", "bytes 4-8/10", "bytes 4-10/10", "bytes 4-3/4",
            "bytes */10", "items 4-9/10", "bytes 4-9/10, 12-15/16", "bytes 4-9/9223372036854775808")) {
            assertThat(resumeRange(206, 4, header, -1)).isEqualTo(ResumeRange.Reset)
        }
        assertThat(resumeRange(206, 4, "bytes 4-9/*", 6)).isEqualTo(ResumeRange.Reset)
    }

    @Test fun handlesOffsetsBeyondFourGiBWithoutWrapping() {
        assertThat(resumeRange(206, 4_294_967_296, "bytes 4294967296-4294967305/4294967306", 10))
            .isEqualTo(ResumeRange.Transfer(true, 4_294_967_306))
    }

    @Test fun onlyExactNonEmptyLengthProvesCompletionOn416() {
        assertThat(resumeRange(416, 10, "bytes */10", 128)).isEqualTo(ResumeRange.Complete)
        assertThat(resumeRange(416, 11, "bytes */10", 0)).isEqualTo(ResumeRange.Reset)
        assertThat(resumeRange(416, 9, "bytes */10", 0)).isEqualTo(ResumeRange.Reset)
        assertThat(resumeRange(416, 0, "bytes */0", 0)).isEqualTo(ResumeRange.Reset)
        for (header in listOf(null, "bytes */*", "bytes 4-9/10", "bytes */9223372036854775808")) {
            assertThat(resumeRange(416, 10, header, 10)).isEqualTo(ResumeRange.Reset)
        }
    }
}
