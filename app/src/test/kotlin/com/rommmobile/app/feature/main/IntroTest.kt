package com.rommmobile.app.feature.main

import android.view.KeyEvent
import com.rommmobile.app.core.input.ButtonMap
import com.rommmobile.app.core.input.LogicalButton
import com.rommmobile.app.core.network.AuthMode
import com.rommmobile.app.data.repo.Session
import com.rommmobile.app.feature.intro.IntroButtons
import com.rommmobile.app.feature.intro.IntroPhase
import com.rommmobile.app.feature.intro.IntroPhase.GLITCH
import com.rommmobile.app.feature.intro.IntroPhase.MOVIE
import com.rommmobile.app.feature.intro.IntroPhase.READY
import com.rommmobile.app.feature.intro.IntroPhase.TERMINAL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IntroTest {
    private val controls = IntroButtons.from(null)
    private val a = KeyEvent.KEYCODE_BUTTON_A
    private val b = KeyEvent.KEYCODE_BUTTON_B
    private val start = KeyEvent.KEYCODE_BUTTON_START
    private val select = KeyEvent.KEYCODE_BUTTON_SELECT
    private val loggedIn = Session.LoggedIn("player", AuthMode.OAUTH)

    private fun IntroButtons.press(phase: IntroPhase, key: Int) = onKey(phase, key, KeyEvent.ACTION_DOWN, 0)

    @Test fun destinationAfterGlitchDependsOnlyOnSetupAndSession() {
        assertEquals(StartDestination.HOME, initialDestination(true, loggedIn))
        assertEquals(StartDestination.LOGIN, initialDestination(true, Session.LoggedOut))
        assertEquals(StartDestination.LOGIN, initialDestination(true, Session.NotConfigured))
        assertEquals(StartDestination.ONBOARDING, initialDestination(false, loggedIn))
        assertEquals(StartDestination.ONBOARDING, initialDestination(false, Session.NotConfigured))
    }

    @Test fun freshPadUsesAndroidStartAndAInThatOrder() {
        assertEquals(MOVIE, controls.press(TERMINAL, start))
        assertEquals(GLITCH, controls.press(MOVIE, a))
        for (code in listOf(a, b, select, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE)) {
            assertEquals(TERMINAL, controls.press(TERMINAL, code))
        }
        for (code in listOf(start, b, select, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER)) {
            assertEquals(MOVIE, controls.press(MOVIE, code))
        }
    }

    @Test fun buttonReleaseAndAutoRepeatNeverStartOrSkip() {
        for ((phase, code) in listOf(TERMINAL to start, MOVIE to a)) {
            assertEquals(phase, controls.onKey(phase, code, KeyEvent.ACTION_UP, 0))
            assertEquals(phase, controls.onKey(phase, code, KeyEvent.ACTION_DOWN, 1))
        }
    }

    @Test fun skipCannotRestartGlitchOrReopenTheTerminal() {
        for (phase in listOf(GLITCH, READY)) {
            assertEquals(phase, controls.press(phase, a))
            assertEquals(phase, controls.press(phase, start))
        }
    }

    @Test fun savedStartAndAWinEvenWhenStartIsTheLegacyDefault() {
        val swapped = IntroButtons.from(ButtonMap.DEFAULT.with(LogicalButton.A, b))
        assertEquals(TERMINAL, swapped.press(TERMINAL, start))
        assertEquals(MOVIE, swapped.press(TERMINAL, select))
        assertEquals(MOVIE, swapped.press(MOVIE, a))
        assertEquals(GLITCH, swapped.press(MOVIE, b))
    }

    @Test fun unboundStartNeverStealsAButtonAssignedToAnotherAction() {
        val unbound = ButtonMap.DEFAULT.without(LogicalButton.START)
        assertNull(IntroButtons.from(unbound).start)
        assertEquals(start, IntroButtons.from(unbound.without(LogicalButton.SELECT)).start)
    }

    @Test fun tvRemoteOkCanActivateStartButCannotSkipTheMovie() {
        val ok = KeyEvent.KEYCODE_DPAD_CENTER
        assertEquals(MOVIE, controls.onKey(TERMINAL, ok, KeyEvent.ACTION_DOWN, 0, remoteOnly = true))
        assertEquals(MOVIE, controls.onKey(MOVIE, ok, KeyEvent.ACTION_DOWN, 0, remoteOnly = true))
    }
}
