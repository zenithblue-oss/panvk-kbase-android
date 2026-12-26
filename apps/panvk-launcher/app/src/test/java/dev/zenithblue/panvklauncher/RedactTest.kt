// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RedactTest {
    @get:Rule val tmp = TemporaryFolder()

    private val secret = "Zq7-made_up.Secret0123456789"

    private fun gone(line: String, vararg keep: String) {
        val out = Redact.text(line)
        assertFalse(out, secret in out)
        assertTrue(out, Redact.GONE in out)
        for (k in keep) assertTrue(out, k in out)
        assertEquals("a second run changes nothing", out, Redact.text(out))
    }

    @Test fun exactValues() {
        assertEquals("a [removed] b", Redact.text("a plain-looking-word b", listOf("plain-looking-word")))
        assertEquals("a slash, as Android's JSON writes it", "a [removed] b", Redact.text("a one\\/two\\/three b", listOf("one/two/three")))
        assertEquals("too short to be a secret", "a short b", Redact.text("a short b", listOf("short")))
        assertEquals("the longer value first", "[removed]", Redact.text("abcdefgh-ijkl", listOf("abcdefgh", "abcdefgh-ijkl")))
    }

    @Test fun headers() {
        gone("> Authorization: Bearer $secret", "Authorization: Bearer ")
        gone("authorization: basic $secret", "basic ")
        gone("{\"headers\":\"Authorization: Bearer $secret\"}", "\"}")
        gone("Authorization: $secret")
        gone("line one\\nBearer $secret")
    }

    @Test fun addresses() {
        assertEquals("GET https://auth.example.com/token?[removed] done", Redact.text("GET https://auth.example.com/token?a=1&code=$secret done"))
        gone("https:\\/\\/embed.example.com\\/on_login_success?origin=client&code=$secret", "embed.example.com")
        gone("https://example.com/x?a=b\\u0026code=$secret")
        gone("https://example.com/x?next=\\/home\\/$secret")
        gone("https://cdn.example.com/token=nva=17~dirs=4~token=$secret/content/ab/cd", "cdn.example.com")
        gone("https://cdn.example.com/exp=17~hmac=$secret/file.bin", "cdn.example.com")
    }

    @Test fun names() {
        for (n in listOf("access_token", "refresh_token", "id_token", "session_id", "client_secret", "token", "hmac",
            "AUTH_PASSWORD", "epicovt", "AUTH_LOGIN", "epicusername", "epicuserid", "username", "user_id", "email", "Access_Token", "refreshToken", "code")) {
            gone("$n=$secret", n)
            gone("$n: $secret", n)
            gone("{\"$n\":\"$secret\",\"other\":1}", "\"other\":1")
            gone("{\"text\":\"{\\\"$n\\\": \\\"$secret\\\", \\\"other\\\": 1}\"}", "\\\"other\\\": 1")
            gone("game.exe -$n=$secret -windowed", "-windowed")
            gone("game.exe \"-$n=$secret\" -windowed", "\" -windowed")
        }
        gone("access_token%3D$secret")
        gone("access_token\\u003d$secret")
        gone("the value may contain a slash: token=ab/cd\\/$secret")
    }

    @Test fun mailAddresses() {
        assertEquals("user [removed] ok", Redact.text("user some.one+x@mail.example.com ok"))
        assertEquals("{\"a\":\"x\\n[removed]\"}", Redact.text("{\"a\":\"x\\nsome@example.com\"}"))
    }

    @Test fun jsonStaysValid() {
        val inner = JSONObject().put("access_token", secret).put("user_id", 48123456789).toString()
        val j = JSONObject().put("errors", JSONArray(listOf("[wine-run.log] err: $inner", "https://example.com/a/b?code=$secret", "name some@example.com")))
            .put("user_id", 48123456789).put("token", JSONObject.NULL).put("refresh_token", secret).put("exit", 5).put("exe", "/data/a/b.exe")
        // Android's JSONObject escapes every slash, the one of the tests does not.
        for (text in listOf(j.toString(2), j.toString(), j.toString().replace("/", "\\/"))) {
            val out = Redact.text(text)
            assertFalse(out, secret in out || "48123456789" in out || "some@" in out)
            val back = JSONObject(out)
            assertEquals(5, back.getInt("exit"))
            assertEquals("/data/a/b.exe", back.getString("exe"))
            assertEquals(Redact.GONE, back.getString("user_id"))
            assertEquals(Redact.GONE, back.getString("refresh_token"))
            assertEquals(3, back.getJSONArray("errors").length())
        }
    }

    @Test fun normalLinesStay() {
        for (l in listOf(
            "exit=0", "Wine exit code: 5", "code 5", "Abnormal exit (code 139)", "code=0xc0000005", "error code: VK_ERROR_OUT_OF_DEVICE_MEMORY",
            "info:  DXVK: v2.7.1", "warn:  D3D11Device: feature level 12_1", "Z:\\data\\games\\Game One\\bin\\game.exe -dx11 -w=1280",
            "WINEPREFIX=/data/user/0/dev.example/files/container/.wine", "https://github.com/doitsujin/dxvk/releases",
            "/vendor/lib64/hw/android.hardware.graphics.mapper@4.0-impl.so", "Token created", "{\"token\":\"\",\"a\":[1,2]}", "basic test"
        )) assertEquals(l, Redact.text(l))
    }

    @Test fun folder() {
        val sub = File(tmp.root, "20260101_Game/system").apply { mkdirs() }
        val config = File(sub.parentFile, "config.txt").apply { writeText("== Wine command ==\ngame.exe -AUTH_PASSWORD=$secret\nA=1\n") }
        val log = File(sub, "deep.LOG").apply { writeText("x plain-looking-word") }
        val png = File(sub, "shot.png").apply { writeText("token=$secret") }
        val same = File(sub, "same.json").apply { writeText("{}"); setLastModified(1_000_000_000_000) }
        val raw = png.readBytes()
        Redact.folder(tmp.root, listOf("plain-looking-word"))
        assertEquals("== Wine command ==\ngame.exe -AUTH_PASSWORD=[removed]\nA=1\n", config.readText())
        assertEquals("x [removed]", log.readText())
        assertArrayEquals(raw, png.readBytes())
        assertEquals("not written again", 1_000_000_000_000, same.lastModified())
    }

    @Test fun fast() {
        val line = "0123:trace:file:NtCreateFile handle=0x1c access=80100080 name=L\"\\\\??\\\\Z:\\\\games\\\\a b\\\\data.pak\" token https://example.com/a\n"
        for (text in listOf(line.repeat((4 shl 20) / line.length), "a".repeat(4 shl 20), "\\".repeat(4 shl 20), "https://" + "a/".repeat(2 shl 20))) {
            Redact.text(text.take(200_000)) // warm up
            val t = System.nanoTime()
            Redact.text(text)
            val ms = (System.nanoTime() - t) / 1_000_000
            assertTrue("${text.take(20)}: $ms ms", ms < 2000)
        }
    }
}
