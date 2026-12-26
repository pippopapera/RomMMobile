package com.rommmobile.app.feature.main

import com.rommmobile.app.core.design.ThemeMode
import com.rommmobile.app.data.prefs.Experience
import com.rommmobile.app.data.prefs.classicTheme
import com.rommmobile.app.data.prefs.resolveExperience
import com.rommmobile.app.feature.intro.IntroButtons
import com.rommmobile.app.feature.intro.IntroPhase
import com.rommmobile.app.feature.intro.entryPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExperienceTest {
    @Test fun cleanInstallWaitsForChoiceWithNeutralPalette() {
        assertNull(resolveExperience(null, false, false, null))
        assertEquals(ThemeMode.DARK, classicTheme(null))
    }

    @Test fun legacyConfigurationsNeverRequireASecondSetup() {
        assertEquals(Experience.CLASSIC, resolveExperience(null, true, false, null))
        assertEquals(Experience.CLASSIC, resolveExperience(null, false, false, "LIGHT"))
        assertEquals(Experience.BLACKWALL, resolveExperience(null, true, true, null))
        assertEquals(Experience.BLACKWALL, resolveExperience(null, true, false, "POPO"))
    }

    @Test fun explicitChoiceSurvivesInterruptedOrRepeatedSetup() {
        for (setup in listOf(false, true)) {
            assertEquals(Experience.BLACKWALL, resolveExperience("BLACKWALL", setup, false, "LIGHT"))
            assertEquals(Experience.CLASSIC, resolveExperience("CLASSIC", setup, true, "POPO"))
        }
        assertEquals(ThemeMode.DARK, classicTheme("POPO"))
    }

    @Test fun switchingExperiencePreservesClassicPaletteAndDestination() {
        for (palette in listOf(ThemeMode.DARK, ThemeMode.LIGHT, ThemeMode.SYSTEM)) {
            for (dest in StartDestination.entries) {
                val start = AppStart(dest, IntroButtons.from(null), Experience.CLASSIC, classicTheme(palette.name), 4)
                val wall = start.copy(experience = Experience.BLACKWALL)
                assertEquals(ThemeMode.POPO, wall.theme)
                assertEquals(palette, wall.copy(experience = Experience.CLASSIC).theme)
                assertEquals(dest, wall.destination)
            }
        }
    }

    @Test fun onlyBlackwallLaunchesIntoTheTerminal() {
        assertEquals(IntroPhase.TERMINAL, entryPhase(blackwall = true, openDownloads = false))
        assertEquals(IntroPhase.READY, entryPhase(blackwall = false, openDownloads = false))
        for (blackwall in listOf(false, true)) {
            assertEquals(IntroPhase.READY, entryPhase(blackwall, openDownloads = true))
        }
    }
}
