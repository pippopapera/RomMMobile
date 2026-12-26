package com.rommmobile.app.data.mapping

import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class MappedFolderCreationTest {
    @Test fun resultIsPassedThroughWithoutRetry() {
        var calls = 0
        assertTrue(ensureMappingFolder { calls++; true })
        assertFalse(ensureMappingFolder { calls++; false })
        assertEquals(2, calls)
    }

    @Test fun revokedPermissionAndIncompleteDirectoryAreFailures() {
        assertFalse(ensureMappingFolder { throw SecurityException() })
        assertFalse(ensureMappingFolder { throw IOException() })
    }

    @Test fun onlyANamedFolderInsideTheRootCanBeCreated() {
        for (name in listOf("gba", "Game Boy Advance", "handheld/gba", "..gba", "v1.0"))
            assertTrue(name, isFolderPath(name))
        for (name in listOf("", " ", ".", "..", "../gba", "gba/..", "gba/", "/gba", "a//b"))
            assertFalse(name, isFolderPath(name))
    }

    @Test(expected = CancellationException::class)
    fun cancellationPropagates() {
        ensureMappingFolder { throw CancellationException() }
    }

    @Test(expected = IllegalStateException::class)
    fun doesNotHideProgrammingErrors() {
        ensureMappingFolder { error("unexpected") }
    }
}
