package com.rommmobile.app

import com.rommmobile.app.data.mapping.PlatformMapFile
import com.rommmobile.app.feature.platforms.popoConsole
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** Every platform in the shipped platform_map.json must have its own pixel-art console. */
class PopoConsolesTest {
    private val slugs = Json { ignoreUnknownKeys = true }
        .decodeFromString<PlatformMapFile>(File("src/main/assets/platform_map.json").readText())
        .platforms.map { it.slug }

    @Test fun `every known platform has its own icon`() {
        val icons = slugs.associateWith { popoConsole(it) }
        icons.forEach { (slug, icon) ->
            assertNotNull("No icon for $slug", icon)
            assertNotEquals("Generic icon for $slug", R.drawable.popo_console_generic, icon)
        }
        assertEquals("Two platforms share an icon", slugs.size, icons.values.toSet().size)
    }

    @Test fun `the names accepted before still work`() {
        mapOf(
            R.drawable.popo_console_arcade to listOf("arcade", "mame", "fbneo"),
            R.drawable.popo_console_dc to listOf("dc", "dreamcast"),
            R.drawable.popo_console_gb to listOf("gb", "gameboy"),
            R.drawable.popo_console_gba to listOf("gba", "gameboyadvance"),
            R.drawable.popo_console_gbc to listOf("gbc", "gameboycolor"),
            R.drawable.popo_console_genesis to listOf("genesis", "megadrive", "md"),
            R.drawable.popo_console_n64 to listOf("n64", "nintendo64"),
            R.drawable.popo_console_nds to listOf("nds", "nintendo-ds"),
            R.drawable.popo_console_psx to listOf("psx", "ps1", "playstation"),
            R.drawable.popo_console_psp to listOf("psp"),
            R.drawable.popo_console_snes to listOf("snes", "sfc", "SNES"),
            R.drawable.popo_console_wii to listOf("wii"),
        ).forEach { (icon, names) -> names.forEach { assertEquals(it, icon, popoConsole(it)) } }
        assertNull(popoConsole("not-a-console"))
    }
}
