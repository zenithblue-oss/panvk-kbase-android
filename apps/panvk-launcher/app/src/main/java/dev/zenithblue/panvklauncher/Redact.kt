// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import java.io.File

/**
 * Removes tokens, one-time codes, authorization headers, account data and pressed keys from logs.
 * Android's JSONObject writes "/" as "\/", and a log line inside JSON has escaped quotes: every rule must match those forms
 * too, and must never remove half of an escape, so that a JSON file stays valid.
 * The patterns run on ICU (Android) and java.util.regex (tests): escape [ ] { } and - inside a character class.
 */
object Redact {
    const val GONE = "[removed]"
    private const val MIN_SECRET = 8
    private const val MIN_CODE = 20
    /** Steam Guard, from the app or by e-mail. */
    private val STEAM_CODE = Regex("(?=\\d*[A-Z])[2-9B-DF-HJKMNP-RTV-Y]{5}")

    private const val BEARER_CHARS = """[A-Za-z0-9._~+/=\-]"""
    private val HEADER = Regex("""(?i)(Bearer|Basic)(\s+)($BEARER_CHARS++(?:\\+/$BEARER_CHARS*+)*+)""")

    private const val URL_CHARS = """[^\s"'<>\\]"""
    private const val PATH_CHARS = """[^\s"'<>\\?]"""
    private val QUERY = Regex(
        """(?i)(https?:(?:\\*/){2}$PATH_CHARS*+(?:\\+/$PATH_CHARS*+)*+)\?$URL_CHARS*+(?:\\+(?:/|u[0-9a-f]{4})$URL_CHARS*+)*+"""
    )

    private const val VALUE_CHARS = """[^"'\\\s&,\}\]]"""
    // "token" also covers access_token, refresh_token, id_token and accessToken; "password" covers AUTH_PASSWORD.
    private val NAMED = Regex(
        """(?i)(token|session_id|client_secret|hmac|password|guard_?data|(?:guard|auth|two_?factor)_?code|epicovt|auth_login|epicuser(?:name|id)|user_?name|account_?name|user_id|e-?mail|authorization|code)""" +
            """((?:\\*["'])?)([ \t]*(?:[=:]|%3D|%3A|\\+u003d)[ \t]*)((?:\\*["'])?)""" +
            """(?!\[|\{|(?:Bearer|Basic)\s)($VALUE_CHARS*+(?:\\+/$VALUE_CHARS*+)*+)"""
    )

    // The host must start with a letter: "android.hardware.graphics.mapper@4.0-impl.so" is no address.
    private val EMAIL = Regex("""(\\(?:u[0-9a-fA-F]{4}|[a-z]|(?=[A-Z0-9]))|(?<![\w.+\-\\]))[\w.+\-]++@[A-Za-z][\w\-]*+(?:\.[A-Za-z][\w\-]*+)++""")

    // Android itself can write a dropped key event into the app's logcat.
    private val KEY = Regex("""KeyEvent ?\{[^\}\n]*\}|KEYCODE_\w+|\b(?:key|scan)Code=\d+""")
    fun keys(s: String) = KEY.replace(s, GONE)

    /** A signed token (JWT) without a name before it, and the link in Steam's QR code: whoever has it can take part in the sign-in. */
    private val JWT = Regex("""\bey[A-Za-z0-9_\-]{8,}+\.[A-Za-z0-9_\-]{8,}+\.[A-Za-z0-9_\-]{8,}+""")
    private val STEAM_LINK = Regex("""(?i)(\bs\.team(?:\\*/)++)$URL_CHARS++(?:\\+/$URL_CHARS*+)*+""")

    /** [secrets]: exact values to remove, besides everything that looks like a secret. */
    fun text(s: String, secrets: Collection<String> = emptyList()): String {
        var t = keys(s)
        for (x in secrets.filter { it.length >= MIN_SECRET }.sortedByDescending { it.length })
            t = t.replace(x, GONE).replace(x.replace("/", "\\/"), GONE)
        t = HEADER.replace(t) { m -> if (m.groupValues[3].length < MIN_SECRET) m.value else m.groupValues[1] + m.groupValues[2] + GONE }
        t = JWT.replace(t, GONE)
        t = STEAM_LINK.replace(t) { m -> m.groupValues[1] + GONE }
        t = QUERY.replace(t) { m -> m.groupValues[1] + "?" + GONE }
        t = NAMED.replace(t) { m ->
            val (name, close, sep, open, value) = m.destructured
            when {
                value.isEmpty() || name.equals("code", true) && !isLoginCode(value) -> m.value
                // "user_id": 123 in JSON: the new text needs the quotes that the number did not have.
                open.isEmpty() && close.isNotEmpty() -> name + close + sep + close + GONE + close
                else -> name + close + sep + open + GONE
            }
        }
        return EMAIL.replace(t) { m -> m.groupValues[1] + GONE }
    }

    /** Not "code 5", "code: VK_ERROR_DEVICE_LOST" or "code=0xc0000005". */
    private fun isLoginCode(v: String) = STEAM_CODE.matches(v) ||
        v.length >= MIN_CODE && !v.startsWith("0x") && v.any { it.isDigit() } && v.any { it.isLowerCase() }

    /** Cleans every .log, .txt and .json file below [dir], in place. A file that cannot be cleaned is deleted. */
    fun folder(dir: File, secrets: Collection<String> = emptyList()) {
        for (f in dir.walkTopDown().filter { it.isFile && it.extension.lowercase() in setOf("log", "txt", "json") }.toList()) try {
            val old = f.readText()
            val new = text(old, secrets)
            if (new != old) f.writeText(new)
        } catch (_: Throwable) { f.delete() }
    }
}
