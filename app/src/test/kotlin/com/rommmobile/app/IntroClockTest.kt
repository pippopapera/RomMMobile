package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.feature.intro.nextIntroClockRead
import com.rommmobile.app.feature.intro.useIntroClockCheck
import org.junit.Test

class IntroClockTest {
    @Test fun onlyVerifiedDeviceAndPlayerVersion() {
        assertThat(useIntroClockCheck("Anbernic", "RG Rotate", 31)).isTrue()
        assertThat(useIntroClockCheck("Anbernic", "RG Rotate", 32)).isFalse()
        assertThat(useIntroClockCheck("Anbernic", "RG Rotate", 36)).isFalse()
        assertThat(useIntroClockCheck("Anbernic", "RG", 31)).isFalse()
        assertThat(useIntroClockCheck("unknown", "RG Rotate", 31)).isFalse()
    }

    @Test fun readsAtMostFiveTimesEvenIfPositionNeverAdvances() {
        for (read in 1..4) assertThat(nextIntroClockRead(0, read, 40L * read)).isTrue()
        assertThat(nextIntroClockRead(0, 5, 200)).isFalse()
    }

    @Test fun stopWhenPlaybackAdvancesOrPlayerIsUnavailable() {
        for (position in listOf(-1, 1, 100)) assertThat(nextIntroClockRead(position, 1, 40)).isFalse()
    }

    @Test fun noCatchUpAfterALateCallback() {
        assertThat(nextIntroClockRead(0, 2, 209)).isTrue()
        assertThat(nextIntroClockRead(0, 2, 210)).isFalse()
        assertThat(nextIntroClockRead(0, 1, 251)).isFalse()
        assertThat(nextIntroClockRead(0, 1, 8_000)).isFalse()
    }
}
