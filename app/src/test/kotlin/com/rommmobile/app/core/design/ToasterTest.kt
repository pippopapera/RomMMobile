package com.rommmobile.app.core.design

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ToasterTest {
    @Test fun consecutiveEqualMessagesExpireAfterTheLastOne() = runTest {
        val toaster = Toaster()
        var current: ToastMessage? = null
        backgroundScope.launch {
            toaster.collectVisible { if (current != it) current = it }
        }
        runCurrent()
        val message = ToastMessage("arcade")
        toaster.show(message.text)
        runCurrent()
        advanceTimeBy(2500)
        toaster.show(message.text)
        runCurrent()
        advanceTimeBy(message.durationMs - 1)
        assertEquals(message, current)
        advanceTimeBy(1)
        runCurrent()
        assertNull(current)
    }

    @Test fun earlierExpiryNeverHidesTheNextMessage() = runTest {
        val toaster = Toaster()
        val seen = mutableListOf<ToastMessage?>()
        backgroundScope.launch { toaster.collectVisible { seen += it } }
        runCurrent()
        toaster.show("one")
        runCurrent()
        advanceTimeBy(900)
        toaster.show("two", isError = true)
        runCurrent()
        advanceTimeBy(2600)
        runCurrent()
        assertEquals(listOf(ToastMessage("one"), ToastMessage("two", true), null), seen)
    }
}
