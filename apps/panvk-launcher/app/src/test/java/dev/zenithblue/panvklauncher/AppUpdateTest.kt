// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppUpdateTest {
    private fun release(tag: String, draft: Boolean = false, pre: Boolean = false, body: Any? = "text") =
        JSONObject().put("tag_name", tag).put("draft", draft).put("prerelease", pre).put("body", body ?: JSONObject.NULL).put("html_url", "https://example.com/other")

    private fun newest(vararg r: JSONObject) = AppUpdate.newest(JSONArray(r.toList()).toString())

    @Test fun newestFinalRelease() {
        assertEquals("1.4.10", newest(release("panplay-v1.4.9"), release("panplay-v1.4.10"), release("panplay-v1.4.2"))?.version)
        assertEquals("1.4.1", newest(release("panplay-v1.5.0", draft = true), release("panplay-v1.4.2", pre = true), release("panplay-v1.4.1"))?.version)
        for (t in listOf("panvk-kbase-v27.0.0", "v2.0.0", "panplay-v2.0", "panplay-v2.0.0-rc1", "panplay-v2.0.0/../../x", "xpanplay-v2.0.0", "panplay-v99999999999.0.0"))
            assertNull(t, newest(release(t)))
        assertNull(newest())
        assertEquals("", newest(release("panplay-v1.4.1", body = null))?.notes)
        assertEquals("https://github.com/zenithblue-oss/panplay/releases/tag/panplay-v1.4.1", AppUpdate.page(newest(release("panplay-v1.4.1"))!!))
    }

    @Test fun offersOnlyNewerOnes() {
        fun offered(version: String, installed: String, skipped: String? = null) = AppUpdate.offered(AppUpdate.Release(version, ""), installed, skipped) != null
        assertTrue(offered("1.4.2", "1.4.1"))
        assertTrue(offered("1.4.10", "1.4.9"))
        assertFalse(offered("1.4.1", "1.4.1"))
        assertFalse(offered("1.4.0", "1.4.1"))
        assertFalse("skipped", offered("1.4.2", "1.4.1", skipped = "1.4.2"))
        assertTrue("only that one is skipped", offered("1.4.3", "1.4.1", skipped = "1.4.2"))
        assertNull(AppUpdate.offered(null, "1.4.1", null))
    }

    @Test fun onceADay() {
        val day = 24L * 3600 * 1000
        val now = 1_800_000_000_000
        assertTrue("never asked", AppUpdate.due(now, 0))
        assertFalse(AppUpdate.due(now, now))
        assertFalse(AppUpdate.due(now, now - day + 1))
        assertTrue(AppUpdate.due(now, now - day))
        assertTrue("the clock was wrong", AppUpdate.due(now, now + day))
    }

    @Test fun plainText() {
        assertEquals("Title\n\n• One two\n  • three\n\nx < 5 and a_b", AppUpdate.plain("# Title\r\n\r\n\r\n\r\n- **One** [two](https://x.y/z)\r\n  * `three`\r\n\r\nx < 5 and a_b\r\n"))
        assertEquals("a mark that stands for itself", "* Demo_data", AppUpdate.plain("\\* Demo\\_data"))
        assertEquals("", AppUpdate.plain("[![b](https://a/b.png)](https://c)\n<a href=\"x\"><img src=\"y\"></a>\n<!-- no\nno -->\n| a | b |\n|---|---|"))
        val long = AppUpdate.plain("- line of text\n".repeat(5000))
        assertTrue(long.length <= 6002 && long.endsWith("text\n…"))
    }

    @Test fun ourReleaseText() {
        val text = AppUpdate.plain(File("../../../docs/releases/panplay-1.4.1.md").readText())
        for (s in listOf("<", ">", "](", "**", "`", "http", "Ko-fi", "sha256", "\n\n\n", "\n#")) assertFalse(s, s in text)
        for (s in listOf("What is new since 1.4.0\n\n• Steam games", "Complete changelog", "Mesa PanVK 27.0.0", "Good to know", "Install PanPlay-v1.4.1.apk over 1.4.0")) assertTrue(s, s in text)
        assertFalse("too long, so it is cut", text.endsWith("…"))
    }
}
