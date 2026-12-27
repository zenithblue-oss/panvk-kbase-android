// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import org.w3c.dom.Comment
import org.w3c.dom.Element
import java.io.File
import java.text.Normalizer
import javax.xml.parsers.DocumentBuilderFactory

/** Languages without texts. Nothing comes in, and it must be empty before a release. */
private val NOT_YET_TRANSLATED = Lang.ALL.map { it.tag } - listOf("en", "zh-CN", "ru", "es", "ar")

/** Each language has every text of res/values, and nothing in it breaks the display. The rules are in [problems]. The same ones are in the import script. */
@RunWith(Parameterized::class)
class TranslationsTest(private val tag: String) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}") fun languages() = Lang.ALL.map { it.tag } - "en"
    }

    @Test fun complete() {
        val folder = File("src/main/res/values-" + tag.replace("-", "-r"))
        if (tag in NOT_YET_TRANSLATED) {
            assertTrue("$folder is there: take $tag out of NOT_YET_TRANSLATED", !folder.exists())
            println("SKIPPED: $tag is not translated yet")
            assumeTrue("$tag is not translated yet", false)
        }
        val english = resTexts(File("src/main/res/values"))
        val own = resTexts(folder)
        // Often right ("Version"), sometimes forgotten: for a person to read.
        val same = own.filter { t -> english.any { it.key == t.key && it.forms.values.toSet() == t.forms.values.toSet() } }
        File("build/outputs/translations").apply { mkdirs() }.resolve("same-as-english-$tag.txt").writeText(same.joinToString("") { "${it.key} | ${it.forms.values.first()}\n" })
        assertEquals("", problems(tag, english, own).joinToString("\n"))
    }
}

/** Each rule with a small wrong sample. */
class TranslationRulesTest {
    private fun texts(xml: String) = File.createTempFile("texts", "").let { f ->
        f.delete(); f.mkdirs()
        try { File(f, "strings_x.xml").writeText("<resources>$xml</resources>"); resTexts(f) } finally { f.deleteRecursively() }
    }
    private val english = texts("""
        <string name="app_name" translatable="false">PanPlay</string>
        <!-- Button. max 6 characters. -->
        <string name="play">Play</string>
        <string name="pair">%1${'$'}s of %2${'$'}d, 5%%</string>
        <string name="percent">100% PanPlay\n\nGo to C:\\users</string>
        <plurals name="games"><item quantity="one">%1${'$'}d game</item><item quantity="other">%1${'$'}d games</item></plurals>
    """)
    private val good = mapOf(
        "play" to "Los", "pair" to "Von %2\$d sind %1\$s da, 5 %%", "percent" to "100 % PanPlay\\n\\nGehe zu C:\\\\users", "one" to "Ein Spiel", "other" to "%1\$d Spiele"
    )
    private fun found(vararg change: Pair<String, String>, tag: String = "de", more: String = ""): List<String> {
        val t = good + change
        val one = listOf("play", "pair", "percent").joinToString("") { k -> t.getValue(k).let { if (it == "-") "" else "<string name=\"$k\">$it</string>" } }
        val many = (t - listOf("play", "pair", "percent")).entries.joinToString("") { (q, s) -> if (s == "-") "" else "<item quantity=\"$q\">$s</item>" }
        return problems(tag, english, texts("$one<plurals name=\"games\">$many</plurals>$more"))
    }

    @Test fun rightTexts() {
        assertEquals(emptyList<String>(), found())
        assertEquals("a number that can be 0 or 1 stands in the text", listOf("games one: placeholders [] in place of [1d]"), found(tag = "hi"))
        val ar = arrayOf("zero" to "0", "one" to "1", "two" to "2", "few" to "%1\$d", "many" to "%1\$d", "other" to "%1\$d")
        assertEquals(emptyList<String>(), found(*ar, tag = "ar"))
    }

    @Test fun eachRule() {
        fun wrong(expected: String, vararg change: Pair<String, String>, more: String = "") = assertEquals(listOf(expected), found(*change, more = more))
        wrong("play: missing", "play" to "-")
        wrong("extra: not in English", more = "<string name=\"extra\">x</string>")
        wrong("app_name: must not be translated", more = "<string name=\"app_name\">PanPlay</string>")
        wrong("play: twice", more = "<string name=\"play\">Los</string>")
        wrong("play: empty", "play" to " ")
        wrong("pair: placeholders [1s] in place of [1s, 2d]", "pair" to "%1\$s, 5 %%")
        wrong("pair: placeholders [1d, 2d] in place of [1s, 2d]", "pair" to "%1\$d %2\$d")
        wrong("pair: placeholders [1s, 1s, 2d] in place of [1s, 2d]", "pair" to "%1\$s %1\$s %2\$d")
        wrong("pair: a percent sign that is not %%", "pair" to "%1\$s %2\$d 5 %")
        wrong("pair: placeholders [2d, s] in place of [1s, 2d]", "pair" to "%s %2\$d")
        wrong("percent: a placeholder or %% in a text without placeholders", "percent" to "100 %% PanPlay\\n\\nC:\\\\users")
        wrong("games: forms [few, one, other] in place of [one, other]", "few" to "%1\$d")
        wrong("games: forms [other] in place of [one, other]", "one" to "-")
        wrong("percent: 1 line breaks in place of 2", "percent" to "100 % PanPlay\\nC:\\\\users")
        wrong("play: an apostrophe or quote without \\", "play" to "L'a")
        wrong("play: an apostrophe or quote without \\", "play" to "\"Los\"")
        wrong("play: an unknown escape", "play" to "L\\os")
        wrong("play: starts with @ or ?", "play" to "?Los")
        wrong("play: a tag in the text", "play" to "<b>Los</b>")
        wrong("percent: without PanPlay", "percent" to "100 % \u0411\u0430\u043d\\n\\nC:\\\\users")
        wrong("percent: without C:\\users", "percent" to "100 % PanPlay\\n\\nC:\\\\Benutzer")
        wrong("play: 9 characters, max 6", "play" to "Losspiele")
        wrong("play: 8 characters, max 6", "play" to "\u5f00\u59cb\u6e38\u620f") // a wide character counts as two
        assertEquals("a mark above a letter has no width", emptyList<String>(), found("play" to "\u0644\u0651\u0644\u0651\u0644\u0651\u0644\u0651"))
    }

    /** What the rules ask of a translation, the English texts have too. */
    @Test fun englishKeepsTheRules() {
        val all = resTexts(File("src/main/res/values"))
        assertEquals("", problems("en", all.filter { it.translatable }, all.filter { it.translatable }).joinToString("\n"))
    }
}

/** A text of a language. [forms]: one with the name "", or the forms of a plural. As they stand in the file, with the escapes. */
internal class ResText(val key: String, val forms: Map<String, String>, val max: Int?, val translatable: Boolean, val tags: Boolean)

/** [ResText.max]: from "max N characters" in the comment right before it. */
internal fun resTexts(folder: File): List<ResText> = folder.listFiles { f -> f.name.startsWith("strings") && f.extension == "xml" }.orEmpty().sorted().flatMap { f ->
    val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).documentElement.childNodes.let { l -> List(l.length) { l.item(it) } }
    nodes.mapIndexedNotNull { i, e ->
        if (e !is Element || e.tagName !in listOf("string", "plurals")) return@mapIndexedNotNull null
        val items = e.getElementsByTagName("item").let { l -> List(l.length) { l.item(it) as Element } }
        val before = nodes.subList(0, i).lastOrNull { it is Comment || it is Element } as? Comment
        ResText(
            e.getAttribute("name"), if (e.tagName == "string") mapOf("" to e.textContent) else items.associate { it.getAttribute("quantity") to it.textContent },
            before?.let { MAX.find(it.data)?.groupValues?.get(1)?.toInt() }, e.getAttribute("translatable") != "false",
            (if (e.tagName == "string") listOf(e) else items).any { it.getElementsByTagName("*").length > 0 }
        )
    }
}

/** Forms of a plural for whole numbers, from CLDR. LangScreenTest compares them with Android's ICU. */
internal val PLURAL_FORMS = mapOf(
    "en" to "one other", "zh-CN" to "other", "zh-TW" to "other", "ru" to "one few many other", "es" to "one many other", "ar" to "zero one two few many other",
    "pt-BR" to "one many other", "hi" to "one other", "in" to "other", "fr" to "one many other", "de" to "one other", "ja" to "other", "ko" to "other", "tr" to "one other", "vi" to "other"
).mapValues { it.value.split(' ') }
/** Forms that are for a single number: "One game" is right without it. In the others "one" is for more numbers, such as 21 or 0. */
private val SINGLE = mapOf("en" to setOf("one"), "de" to setOf("one"), "es" to setOf("one"), "tr" to setOf("one"), "ar" to setOf("zero", "one", "two"))

private val MAX = Regex("""max (\d+) characters""")
private val PLACEHOLDER = Regex("""%(?:(\d+)\$)?([-#+ 0,(]*\d*(?:\.\d+)?)([a-zA-Z])""")
private val ESCAPES = Regex("""\\(?:[nt'"@?\\#]|u[0-9a-fA-F]{4})""")
/** Names, and files, paths and addresses: they stay as they are in every language. */
private val STAYS = Regex(
    """(?<![\w.])(?:PanPlay|PanProbe|PanVK|Steam|Valve|GOG|Epic|DXVK|vkd3d-proton|MangoHud|Proton|Wine|FEXCore|FEX|Box64|WoW64|PulseAudio|ALSA|Mesa|Zink|Vulkan|Direct3D|DirectX|OpenGL|OpenAL|PhysX|""" +
        """Mali|Android|Windows|GitHub|Microsoft|Telegram|Termux|Bifrost|AppData|ProgramData|GeForce|Fallout|Unity|\.NET|[\w-]+\.(?:dll|exe|reg|zip|json|conf|moe|io|com|wcp|so)|/dev/\w+|C:\\\w+)(?!\w)"""
)

private fun placeholders(s: String) = PLACEHOLDER.findAll(s.replace("%%", "")).map { it.groupValues[1] + it.groupValues[2] + it.groupValues[3] }.sorted().toList()
/** Width in letters: a Chinese, Japanese or Korean character is as wide as two, and a mark above or below a letter has none. */
private fun width(s: String) = Normalizer.normalize(PLACEHOLDER.replace(unescape(s), "").replace("%%", "%"), Normalizer.Form.NFC).codePoints().toArray().sumOf { c ->
    val wide = c in 0x1100..0x115f || c in 0x2e80..0xa4cf || c in 0xac00..0xd7a3 || c in 0xf900..0xfaff || c in 0xff00..0xff60
    val width: Int = if (Character.getType(c).toByte() in listOf(Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.FORMAT)) 0 else if (wide) 2 else 1
    width
}

/** What is wrong with the texts [own] of the language [tag], one line each. */
internal fun problems(tag: String, english: List<ResText>, own: List<ResText>): List<String> {
    val out = mutableListOf<String>()
    val by = own.associateBy { it.key }
    val known = english.associateBy { it.key }
    english.filter { it.translatable && it.key !in by }.forEach { out += "${it.key}: missing" }
    own.groupBy { it.key }.filter { it.value.size > 1 }.keys.forEach { out += "$it: twice" }
    for (t in by.values) {
        val e = known[t.key]
        if (e == null) { out += "${t.key}: not in English"; continue }
        if (!e.translatable) { out += "${t.key}: must not be translated"; continue }
        val forms = if ("" in e.forms) listOf("") else PLURAL_FORMS.getValue(tag)
        if (t.forms.keys != forms.toSet()) { out += "${t.key}: forms ${t.forms.keys.sorted()} in place of ${forms.sorted()}"; continue }
        if (t.tags) { out += "${t.key}: a tag in the text"; continue }
        for ((form, s) in t.forms) {
            val name = "${t.key} $form".trim()
            val source = e.forms[form] ?: e.forms.getValue(if ("" in e.forms) "" else "other")
            if (s.isBlank()) { out += "$name: empty"; continue }
            val rest = s.replace(ESCAPES, "")
            if ('\\' in rest) out += "$name: an unknown escape"
            if ('\'' in rest || '"' in rest) out += "$name: an apostrophe or quote without \\"
            if (s.trim()[0] in "@?") out += "$name: starts with @ or ?"
            val want = placeholders(e.forms["other"] ?: source).filter { it[0].isDigit() } // all of ours have a number; "100% PanPlay" has none
            val have = placeholders(s)
            if (want.isEmpty()) { if (Regex("""%(%|\d+\$)""").containsMatchIn(s)) out += "$name: a placeholder or %% in a text without placeholders" }
            else {
                if (have != want && !(form in SINGLE[tag].orEmpty() && have == want - "1d")) out += "$name: placeholders $have in place of $want"
                if ('%' in s.replace("%%", "").replace(PLACEHOLDER, "")) out += "$name: a percent sign that is not %%"
            }
            val lines = { x: String -> unescape(x).count { it == '\n' } }
            if (lines(s) != lines(source)) out += "$name: ${lines(s)} line breaks in place of ${lines(source)}"
            val there = unescape(s)
            STAYS.findAll(unescape(source)).map { it.value }.distinct().filter { it !in there }.forEach { out += "$name: without $it" }
            if (e.max != null && width(s) > e.max) out += "$name: ${width(s)} characters, max ${e.max}"
        }
    }
    return out
}
