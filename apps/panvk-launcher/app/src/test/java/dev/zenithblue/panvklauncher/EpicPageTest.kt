// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpicPageTest {
    @After fun forget() = EpicPage.forget()

    @Test fun onlyRealPagesOfEpic() {
        for (ok in listOf("https://epicgames.com", "https://www.epicgames.com/id/activate?userCode=A|B#c", "HTTPS://WWW.EpicGames.com:443/", "https://epicgames.com?@example.org"))
            assertTrue(ok, EpicPage.isEpic(ok))
        for (bad in listOf(
            "http://www.epicgames.com/", "https://epicgames.com.example.org/", "https://epicgames.com@example.org/", "https://a:b@www.epicgames.com/",
            "https://notepicgames.com/", "https://example.org/epicgames.com", "https://example.org?https://epicgames.com", "https://example.org#.epicgames.com",
            "https://www.epicgames.com:8443/", "https://example.org\\.epicgames.com/", "https://epicgames.com\\@example.org/", "https://.epicgames.com/", "https://epicgames.com./",
            "https:epicgames.com", "https:///epicgames.com", "javascript:alert(1)//epicgames.com", "intent://epicgames.com/#Intent;end", "com.epicgames.launcher://apps",
            "https://www.epicgames.com/ x", "https://www.epicgames.com/\u00e9", "https://www.epicgames.com/?" + "a".repeat(EpicPage.MAX), "", "-"
        )) assertFalse(bad, EpicPage.isEpic(bad))
    }

    /** What Wine does with the value: it takes the escapes of the registry out, cuts at commas, splits it like a command line and adds the link. */
    private fun printed(link: String): String {
        val command = Regex("""\\(.)""").replace(ContainerManager.BROWSER_VALUE.removePrefix("\"Browsers\"=\"").removeSuffix("\"")) { it.groupValues[1] }
        assertTrue(command.length < 255 && ',' !in command) // winebrowser reads no more
        val (shell, script, name) = Regex("(\\S+) -c \"(.*)\" (\\S+)").matchEntire(command)!!.destructured
        assertEquals("/system/bin/sh", shell)
        val p = ProcessBuilder("sh", "-c", script.replace("\\\"", "\""), name, link).redirectErrorStream(true).start()
        return p.inputStream.bufferedReader().readText().also { assertEquals(0, p.waitFor()) }
    }

    @Test fun theShellTakesALinkAsData() {
        for (link in listOf(
            "https://www.epicgames.com/id/activate?userCode=ABC&x=%20#y", "https://a/$(id)", "https://a/`id`", "https://a/\"'\";id;'", "https://a/*?[a-z]*",
            "https://a/$1${'$'}{HOME}&&id|id>x", "-n", "https://a/?" + "b".repeat(EpicPage.MAX - 11)
        )) assertEquals(EpicPage.MARK + link + "\n", printed(link))
        for (link in listOf("https://a/ b", "https://a/\nPanPlay-link:https://epicgames.com", "https://a/\\n", "https://a/\u00e9", "https://a/?" + "b".repeat(EpicPage.MAX)))
            assertEquals(EpicPage.MARK + "-\n", printed(link))
    }

    @Test fun theLogGetsHostAndPathOnly() {
        assertEquals("fps 60", EpicPage.take("fps 60"))
        assertEquals("Web page not opened: example.org/a", EpicPage.take(EpicPage.MARK + "http://me:secret@example.org/a?code=secret#secret"))
        assertEquals("Web page not opened: unreadable address", EpicPage.take(EpicPage.MARK + "mailto:me@example.org"))
        assertNull(EpicPage.page.value)
        // a program had not ended its line
        assertEquals("abcWeb page of Epic, only opened by the user: www.epicgames.com/id/activate", EpicPage.take("abc" + EpicPage.MARK + "https://www.epicgames.com/id/activate?userCode=secret"))
        assertEquals("https://www.epicgames.com/id/activate?userCode=secret", EpicPage.page.value!!.link)
        assertEquals("www.epicgames.com", EpicPage.host("https://WWW.epicgames.com:443/id/activate?userCode=secret"))
    }

    @Test fun asksOncePerLinkAndNotAfterNotNow() {
        fun arrive(n: Int) = EpicPage.take("${EpicPage.MARK}https://epicgames.com/?$n").let { EpicPage.page.value!! }
        assertTrue(arrive(1).ask)
        assertTrue(arrive(1).ask) // still on the screen
        EpicPage.page.value = EpicPage.page.value!!.run { EpicPage.Page(link, false, quiet, seen) } // the page was opened
        assertFalse(arrive(1).ask)
        assertTrue(arrive(2).ask)
        EpicPage.notNow()
        assertFalse(arrive(3).ask)
        assertEquals("https://epicgames.com/?3", EpicPage.page.value!!.link) // the menu opens the newest
    }

    @Test fun waitsForTheMenuAndIsNotLost() {
        fun shown(phase: SessionPhase?, menuOpen: Boolean) = linkToAsk(EpicPage.page.value, phase, menuOpen)
        assertNull(shown(SessionPhase.PLAYING, false))
        EpicPage.take(EpicPage.MARK + "https://epicgames.com/?1")
        assertNull(shown(SessionPhase.PLAYING, true))
        assertEquals("https://epicgames.com/?1", shown(SessionPhase.PLAYING, false))
        assertNull(shown(SessionPhase.LOADING, true))
        assertEquals("https://epicgames.com/?1", shown(SessionPhase.LOADING, false))
        assertNull(shown(SessionPhase.CLOSING, false))
        EpicPage.notNow()
        assertNull(shown(SessionPhase.PLAYING, false))
    }
}
