// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SettingsPagesTest {
    init { englishTexts() }

    private fun ids(search: String) = searchSettings(search).map { it.id }

    @Test fun everyTabHasItsPages() {
        assertEquals(SETTINGS.size, SETTINGS.map { it.id }.toSet().size)
        for (t in SettingsTab.entries) SETTINGS.filter { it.tab == t }.let { assertTrue(t.title, it.isNotEmpty() && (it.size == 1 || !it[0].direct)) }
        assertEquals(ContentManager.CATALOG.map { COMPONENT + it.type } + listOf("audio", "own"), SETTINGS.filter { it.tab == SettingsTab.COMPONENTS }.map { it.id })
        assertEquals(listOf("About", "License"), SettingsTab.entries.takeLast(2).map { it.title })
        assertTrue(SETTINGS_LINKS.keys.all { l -> SETTINGS.any { it.id == l && it.tab == SettingsTab.ABOUT } })
        assertEquals("https://ko-fi.com/zenithblue", SETTINGS_LINKS["support"])
    }

    @Test fun searchFindsPages() {
        assertTrue("drivers" in ids("gpu"))
        assertTrue("overlay" in ids("vibration"))
        for (s in listOf("multiplayer", "player 2", "four controllers")) assertEquals(s, listOf("players"), ids(s))
        assertEquals(ids("haptic"), ids("  H\u00c1PTIC "))
        for (s in listOf("spoof", "gt 1030", "vram", "graphics card")) assertTrue(s, "gpu" in ids(s))
        assertTrue(COMPONENT + "VKD3D" in ids("directx 12"))
        for (s in listOf(".net", "msvcp140", "physx")) assertEquals(s, listOf("requirements"), ids(s))
        assertEquals(listOf("appearance"), ids("dark"))
        for (s in listOf("language", "Sprache") + Lang.ALL.map { it.name } + listOf("german", "chinese", "arabic")) assertEquals(s, listOf("language"), ids(s))
        for (s in listOf("first-start", "onboarding", "welcome")) assertEquals(s, listOf("first"), ids(s))
        assertTrue("license" in ids("licence"))
        assertTrue("container" in ids("wine saves"))
        assertTrue("github" in ids("zenithblue"))
        for (s in listOf("donate", "ko-fi", "coffee")) assertEquals(s, listOf("support"), ids(s))
        assertTrue(ids("zebra").isEmpty())
    }

    @Test fun backClosesPageThenSearchThenSettings() {
        val v = SettingsView
        v.show(SettingsTab.WINE, "tools")
        v.back(); assertNull(v.page); assertTrue(v.open)
        v.search = "x"
        v.back(); assertEquals("", v.search); assertTrue(v.open)
        v.back(); assertFalse(v.open)
        assertEquals(SettingsTab.WINE, v.tab) // the last tab is kept
    }

    @Test fun noticesOfTheComponents() {
        val file = File("src/main/assets/components-NOTICE.txt").readText()
        val all = notices(file)
        fun of(title: String) = all.single { it.title.startsWith(title) }
        assertEquals("Zlib", of("DXVK 3.1.1").license)
        assertEquals("MIT", of("FEX 2611.1").license)
        assertEquals("CC0-1.0", of("Store icons").license)
        assertEquals("MIT", of("cnc-ddraw 7.1.0.0").license)
        assertEquals("Microsoft's own terms", of("Microsoft Foundation Classes").license)
        assertEquals("MIT, BSD-3-Clause, Apache-2.0", of("Libraries for the Steam library").license)
        assertEquals("Apache-2.0", of("ZeroFG 1.3.0").license)
        assertTrue(all.filter { it.text.isNotEmpty() }.all { it.license.isNotEmpty() })
        // Nothing of the file is lost: a title without a text stands in the list, any other in the first paragraph.
        val shown = all.joinToString(" ") { n -> n.text.ifEmpty { listOf(n.title) }.joinToString(" ") }
        assertEquals(file.split(Regex("\\s+")).filter { it.isNotEmpty() }, shown.split(" "))
    }

    @Test fun paragraphsOfWrappedText() =
        assertEquals(listOf("One two", "- a b", "Source: x y", "End"), paragraphs("One\n  two\n- a\n  b\nSource: x\ny\n\nEnd\n"))
}
