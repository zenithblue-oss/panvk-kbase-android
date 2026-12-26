// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Lets [Lang] answer from res/values, because JVM tests have no Android resources. One line in a test class: init { englishTexts() } */
fun englishTexts() {
    Lang.raw = { id, count -> texts.getValue(names.getValue(id) + when (count) { null -> ""; 1 -> " one"; else -> " other" }) }
}

/** The pictures of the pages are in English and Arabic, light and dark. PICTURES=zh-CN,ru in the environment draws these languages in their place, only light. */
internal val PICTURE_TAGS = System.getenv("PICTURES")?.split(",") ?: listOf("en", "ar")
internal val PICTURE_MODES = if (System.getenv("PICTURES") == null) listOf("light", "dark") else listOf("light")

private val names: Map<Int, String> by lazy {
    listOf("string", "plurals").flatMap { type ->
        try { Class.forName("${R::class.java.name}\$$type").fields.map { it.getInt(null) to it.name } } catch (_: ClassNotFoundException) { emptyList() } // no plural yet
    }.toMap()
}

/** By name, or by name and form of a plural. */
private val texts: Map<String, String> by lazy {
    fun Element.all(tag: String) = getElementsByTagName(tag).let { l -> List(l.length) { l.item(it) as Element } }
    File("src/main/res/values").listFiles { f -> f.extension == "xml" }!!.flatMap { f ->
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).documentElement
        root.all("string").map { it.getAttribute("name") to unescape(it.textContent) } +
            root.all("plurals").flatMap { p -> p.all("item").map { "${p.getAttribute("name")} ${it.getAttribute("quantity")}" to unescape(it.textContent) } }
    }.toMap()
}

/** As aapt2 does it. shortcut: spaces inside of quotes are not kept, extend it when a text needs them. */
internal fun unescape(xml: String) = Regex("""\\u([0-9a-fA-F]{4})|\\(.)|"|\s+""").replace(xml.trim()) { m ->
    val (code, char) = m.destructured
    when {
        code.isNotEmpty() -> code.toInt(16).toChar().toString()
        char.isNotEmpty() -> if (char == "n") "\n" else char
        else -> if (m.value == "\"") "" else " "
    }
}
