// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.provider.DocumentsContract
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/** [tag]: as in the name of its resource folder. [name]: in its own script, for the list in Settings. */
class Language(val tag: String, val name: String) {
    /** Its name in the language of [locale]. */
    fun nameIn(locale: Locale): String = Locale.forLanguageTag(when (tag) { "zh-CN" -> "zh-Hans"; "zh-TW" -> "zh-Hant"; else -> tag })
        .getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }
}

/**
 * A text as an argument of another one: a size, or the name of a component, also in a list. Each sentence reads it in its own language, so that the
 * English version of a [UserMessage] stays English.
 */
class Words(@param:StringRes val id: Int, vararg val args: Any?) {
    val english get() = Lang.en(id, *args)
    /** On its own. As a string it is a part of another text. */
    val text get() = Lang.s(id, *args)
    override fun toString() = Lang.s(this)
}

/**
 * The texts of the app in the language of the app, from any thread and without a Context. Also in composables, in place of stringResource:
 * a dialog takes its context from the activity again and would show the language of the phone.
 */
object Lang {
    private const val PREF = "language" // empty: the language of the phone

    val ALL = listOf(
        Language("en", "English"), Language("zh-CN", "简体中文"), Language("zh-TW", "繁體中文"), Language("ru", "Русский"),
        Language("es", "Español"), Language("ar", "العربية"), Language("pt-BR", "Português (Brasil)"), Language("hi", "हिन्दी"),
        Language("in", "Bahasa Indonesia"), Language("fr", "Français"), Language("de", "Deutsch"), Language("ja", "日本語"),
        Language("ko", "한국어"), Language("tr", "Türkçe"), Language("vi", "Tiếng Việt")
    )

    /** [res]: null before [init]. */
    private class Shown(val choice: String, val tag: String, val res: Resources?) {
        /** For numbers in a text: always the digits 0 to 9, the decimal separator of the language. */
        val format: Locale = Locale.forLanguageTag("$tag-u-nu-latn")
        val rtl get() = tag == "ar" // the only one in [ALL]
    }

    private val none = Shown("", "en", null)
    @Volatile private var english = none
    /** A Compose state: everything that shows a text is drawn again after a change. */
    private var shown by mutableStateOf(none)
    private lateinit var app: Context

    /** For JVM tests, which have no Android resources: the English text of an id, for a number if it is a plural. */
    @Volatile internal var raw: ((Int, Int?) -> String)? = null

    /** One of [ALL], or empty: the language of the phone. */
    val choice get() = shown.choice
    val tag get() = shown.tag
    /** What an empty [choice] means. */
    val ofPhone get() = match(phone())
    val rtl get() = shown.rtl

    /** From [ContainerDocumentsProvider], which Android makes before every activity and service. */
    fun init(ctx: Context) {
        if (english !== none) return
        app = ctx.applicationContext
        english = Shown("", "en", resources("en"))
        show(prefs().getString(PREF, "").orEmpty())
        app.registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) { if (choice.isEmpty() && match(phone()) != tag) show("") }
            @Deprecated("Deprecated in Java") override fun onLowMemory() {}
        })
    }

    /** The choice in Settings: a tag of [ALL], or empty for the language of the phone. Without [save] only until the app ends. */
    fun set(choice: String, save: Boolean = true) {
        if (english === none) return
        if (save) prefs().edit().putString(PREF, choice).apply()
        show(choice)
    }

    fun s(@StringRes id: Int, vararg args: Any?) = shown.text(id, null, args)
    fun s(words: Words) = shown.text(words)

    /** [count] chooses the form. It is not an argument by itself: q(id, n, n). */
    fun q(@PluralsRes id: Int, count: Int, vararg args: Any?) = shown.text(id, count, args)

    /** In the language of the app and in English, for a search. */
    fun both(@StringRes id: Int) = if (tag == "en") s(id) else "${s(id)} ${en(id)}"
    /** In English, for logs and reports. */
    fun en(@StringRes id: Int, vararg args: Any?) = english.text(id, null, args)

    /** A number for a text that takes it as %s. [format]: as of String.format, "%.1f". */
    fun number(format: String, value: Double): String = String.format(shown.format, format, value)

    /** For dates and times: with the region of the phone, if the phone has the language of the app. */
    val dates: Locale get() = shown.format.let { own ->
        Locale.Builder().setLocale(Locale.getDefault().takeIf { it.language == own.language } ?: own).setUnicodeLocaleKeyword("nu", "latn").build()
    }

    /** Several facts in one line, with dots or [between] them. */
    fun line(parts: List<String>, between: String = "  ·  ") = parts.joinToString(shown.apart(between)) { shown.isolate(it) }
    /** A name, version, path or English sentence on a line of its own. What [s] made has its marks already. */
    fun value(s: String) = if ('\u2068' in s) s else shown.isolate(s)
    /** Names in one line, with the comma of the language. */
    fun list(parts: List<String>) = line(parts, s(R.string.common_comma))

    /** With marks: else the numbers in "line 5 · 6 times" are one run from left to right and change their places. */
    private fun Shown.apart(between: String) = if (rtl) "\u200f$between\u200f" else between

    /**
     * Isolated in a language from right to left: else "5.7 GiB" shows as "GiB 5.7". Android's StaticLayout mixes up the words of an isolated
     * text that has another one in it, or words from right to left. So there is never one in another, and a text with a word from right to left has no marks.
     */
    private fun Shown.text(words: Words) = isolate(text(words.id, null, words.args))
    private fun Shown.isolate(s: String): String {
        if (!rtl) return s
        return if (s.any { it.fromTheRight }) s else isolated(s)
    }

    private fun isolated(s: String) = "\u2068${s.filter { it != '\u2068' && it != '\u2069' }}\u2069"
    private val Char.fromTheRight get() = Character.getDirectionality(this).let { it == Character.DIRECTIONALITY_RIGHT_TO_LEFT || it == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC } // Kotlin knows no isolates

    /**
     * Latin words and numbers in their own order in a text from right to left: else ".NET" shows as "NET.", "C:" as ":C", "10_0" as "0_10" and "1.2 GB" as "GB 1.2".
     * An end of such a word that is no letter gets a mark; what is isolated has none. A text without a word from right to left is isolated as a whole,
     * but not "%1$s / %2$s": such values stand in the order of their name, "average / highest".
     * A name and its version, or a number and its unit, are one part. A quotation after a Latin word goes on from right to left.
     */
    private fun inOrder(text: String): String {
        val s = TOGETHER.replace(text) { if ('\u2068' in it.value) isolated(it.value) else it.value }
        if (s.none { it.fromTheRight }) {
            val plain = s.isEmpty() || s.first().isLetter() && s.last().isLetterOrDigit() && '\u2068' !in s
            return if (plain || " / " in s || s.none(Char::isLetterOrDigit)) s else isolated(s)
        }
        return LATIN.replace(s) { m ->
            val word = m.value.let { if (PATH.matches(it)) it else it.trimEnd('.', ',', ':', ';', '!', '?') }
            if (word.none(Char::isLetterOrDigit) || word[0] == '\u2068' || word[0] == '%') return@replace m.value // '%': not filled in yet
            (if (word.first().isLetter()) "" else "\u200e") + word + (if (word.last().isLetterOrDigit()) "" else "\u200e") + m.value.substring(word.length)
        }.replace(QUOTED, " \u200f«")
    }

    private val TOGETHER = "(?:\u2068[^\u2069]*\u2069|[A-Za-z0-9+.%\u00b0-]*[A-Za-z0-9+%])".let { Regex("$it(?: $it)+") }
    private val QUOTED = Regex("(?<=[A-Za-z0-9\u200e\u2069]) «")
    private val LATIN = Regex("\u2068[^\u2069]*\u2069|[!#-'*-~\u00b0\u2212]+") // no quotes and brackets
    private val PATH = Regex("[A-Z]:(\\\\.*)?") // the colon of a drive is a part of it

    private fun Shown.text(id: Int, count: Int?, args: Array<out Any?>): String {
        val text = when {
            res == null -> raw?.invoke(id, count) ?: return ""
            count == null -> res.getString(id)
            else -> res.getQuantityString(id, count)
        }
        val whole = if (args.isEmpty()) text else String.format(format, text, *Array(args.size) { arg(args[it]) })
        return if (rtl) inOrder(whole) else whole
    }

    private fun Shown.arg(a: Any?): Any? = when (a) {
        is Words -> text(a)
        is UserMessage -> isolate(if (this === english) a.message!! else a.text) // the reason, after a colon
        is List<*> -> a.joinToString(apart(text(R.string.common_comma, null, emptyArray()))) { "${arg(it)}" }
        is String -> isolate(a) // a name or a version
        else -> a
    }

    private fun prefs() = app.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    private fun phone() = Resources.getSystem().configuration.locales.let { l -> List(l.size()) { l[it] } }

    private fun resources(tag: String): Resources =
        app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }).resources

    private fun show(wanted: String) {
        val old = shown
        val choice = if (ALL.any { it.tag == wanted }) wanted else ""
        val tag = choice.ifEmpty { match(phone()) }
        shown = Shown(choice, tag, resources(tag))
        if (old !== none && old.tag != tag) Thread(::renew, "language").start()
    }

    /** Texts that Android keeps. The notification of a running download renews itself every second. */
    private fun renew() {
        StoreDownloadService.renew(app)
        GameService.renew(app)
        app.contentResolver.notifyChange(DocumentsContract.buildRootsUri(ContainerDocumentsProvider.AUTHORITY), null)
    }

    /** The first language of the [phone] that we have, else English. */
    internal fun match(phone: List<Locale>): String = phone.firstNotNullOfOrNull { l ->
        when (l.language) {
            "zh" -> if (l.script == "Hant" || l.script.isEmpty() && l.country in listOf("TW", "HK", "MO")) "zh-TW" else "zh-CN"
            "id" -> "in" // Java's new code, Android's folder has the old one
            else -> ALL.find { it.tag.substringBefore('-') == l.language }?.tag
        }
    } ?: "en"
}
