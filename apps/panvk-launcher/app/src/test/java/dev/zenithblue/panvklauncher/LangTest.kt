// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

class LangTest {
    private fun match(vararg phone: String) = Lang.match(phone.map(Locale::forLanguageTag))

    @Before @After fun reset() { englishTexts() }

    @Test fun languageOfThePhone() {
        for (t in listOf("zh-TW", "zh-HK", "zh-MO", "zh-Hant", "zh-Hant-TW", "zh-Hant-HK", "zh-Hant-CN")) assertEquals(t, "zh-TW", match(t))
        for (t in listOf("zh", "zh-CN", "zh-SG", "zh-Hans", "zh-Hans-CN", "zh-Hans-HK")) assertEquals(t, "zh-CN", match(t))
        for (t in listOf("pt", "pt-PT", "pt-BR")) assertEquals(t, "pt-BR", match(t))
        for (t in listOf("in", "id", "in-ID", "id-ID")) assertEquals(t, "in", match(t))
        assertEquals("Java's old code", "in", Lang.match(listOf(Locale("in", "ID"))))
        for (t in listOf("de-AT" to "de", "ar-EG" to "ar", "es-419" to "es", "en-GB" to "en", "sr-Latn" to "en")) assertEquals(t.first, t.second, match(t.first))
        for (l in Lang.ALL) assertEquals(l.name, l.tag, match(l.tag))
    }

    @Test fun wholeListOfThePhone() {
        assertEquals("the second is the first that we have", "fr", match("nl-NL", "fr-CA", "de-DE"))
        assertEquals("English was meant", "en", match("en-US", "de-DE"))
        assertEquals("none", "en", match("nl-NL", "pl-PL"))
        assertEquals("empty list", "en", match())
    }

    @Test fun beforeTheStart() {
        Lang.raw = null
        assertEquals("", Lang.s(R.string.common_allow))
        assertEquals("", Lang.q(0, 3, 3))
        assertEquals("", Lang.en(0, "x"))
        Lang.set("de")
        assertEquals("en", Lang.tag)
    }

    @Test fun textsAndNumbers() {
        assertEquals("Allow", Lang.s(R.string.common_allow))
        Lang.raw = { _, count -> if (count == 1) "%1\$d game" else "%1\$d games, %2\$.1f GB" }
        assertEquals("1 game", Lang.q(0, 1, 1))
        assertEquals("3 games, 1.5 GB", Lang.q(0, 3, 3, 1.5))
        Lang.raw = { _, _ -> "100%" }
        assertEquals("no format without arguments", "100%", Lang.s(0))
    }

    @Test fun sizesAndTimes() {
        assertEquals(listOf("0 MiB", "300 MiB", "1.5 GiB"), listOf(1L, 300L shl 20, 3L shl 29).map { size(it).toString() })
        assertEquals("1536 MiB", mib(3L shl 29))
        assertEquals(listOf("< 1 min", "1 min", "59 min", "2 h 5 min"), listOf(59L, 60, 3599, 7520).map { duration(it).toString() })
        assertEquals(listOf("59 s", "1 min 0 s", "2 h 5 min"), listOf(59L, 60, 7520).map { duration(it, seconds = true).toString() })
        assertEquals("0.5", Lang.number("%.1f", 0.5))
    }

    @Test fun wordsAsArguments() {
        val e = UserMessage(R.string.component_own_failed, listOf(Words(R.string.component_driver), "DXVK"))
        assertEquals("PanPlay's build could not be installed: PanVK driver, DXVK. Your choice was not changed.", e.message)
        assertEquals("Not enough free space: 980 MiB needed while installing, 1 MiB free.", Lang.s(R.string.common_no_space_to_install, size(980L shl 20), size(1L shl 20)))
    }

    @Test fun messageForTheUser() {
        val e = UserMessage(R.string.notice_notifications_blocked)
        assertTrue(e.text.startsWith("Notifications of PanPlay are blocked."))
        assertEquals(e.text, e.message)
        assertEquals("a finished sentence", UserMessage("a finished sentence").text)
    }

    @Test fun textsAreReadAsAndroidDoes() = assertEquals("It's \"new\"\n… a b @", unescape("  It\\'s \\\"new\\\"\\n\\u2026 a\n     b \\@ "))
}
