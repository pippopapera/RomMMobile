package com.rommmobile.app.feature.downloads.engine

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.FileInfo
import org.junit.Test

class AbandonedStagingTest {
    @Test fun onlyOldRecognizableStagingIsEligible() {
        val now = 1234567890L
        fun eligible(name: String, dir: Boolean = false, date: Long = 1L) =
            FileInfo(name, dir, 10, date).isAbandonedStaging(setOf(".romm-17.tmp"), now)
        assertThat(eligible(".romm-12.tmp", true)).isTrue()
        assertThat(eligible(".romm-17.tmp", true)).isFalse()
        assertThat(eligible(".romm-13.tmp")).isFalse()
        assertThat(eligible(".romm-13.tmp", true, now - 500L)).isFalse()
        assertThat(eligible(".romm-123.rommpart", date = 0L)).isFalse()
        assertThat(eligible(".romm-123.rommpart")).isTrue()
        assertThat(eligible(".romm-13572468-abcd-4123-a345-123456789abc.rommpart")).isTrue()
        assertThat(eligible(".romm-personale.tmp", true)).isFalse()
        assertThat(eligible(".romm-1.bak")).isFalse()
        assertThat(eligible(".other.rommpart")).isFalse()
    }
}
