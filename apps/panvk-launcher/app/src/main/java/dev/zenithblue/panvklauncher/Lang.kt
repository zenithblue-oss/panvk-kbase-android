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
    fun line(parts: List<String>, between: String = "  ·  ") = parts.joinToString(between) { shown.isolate(it) }

    /**
     * Isolated in a language from right to left: else "5.7 GiB" shows as "GiB 5.7". Android's StaticLayout mixes up the words of an isolated
     * text that has another one in it, or words from right to left. So there is never one in another, and a text that starts from right to left has no marks.
     */
    private fun Shown.text(words: Words) = isolate(text(words.id, null, words.args))
    private fun Shown.isolate(s: String): String {
        if (!rtl) return s
        val way = ISOLATED.replace(s, "").firstOrNull(Char::isLetter)?.directionality
        if (way == CharDirectionality.RIGHT_TO_LEFT || way == CharDirectionality.RIGHT_TO_LEFT_ARABIC) return s
        return "\u2068${s.filter { it != '\u2068' && it != '\u2069' }}\u2069"
    }

    private val ISOLATED = Regex("\u2068[^\u2069]*\u2069")

    private fun Shown.text(id: Int, count: Int?, args: Array<out Any?>): String {
        val text = when {
            res == null -> raw?.invoke(id, count) ?: return ""
            count == null -> res.getString(id)
            else -> res.getQuantityString(id, count)
        }
        return if (args.isEmpty()) text else String.format(format, text, *Array(args.size) { arg(args[it]) })
    }

    private fun Shown.arg(a: Any?): Any? = when (a) {
        is Words -> text(a)
        is UserMessage -> isolate(if (this === english) a.message!! else a.text) // the reason, after a colon
        is List<*> -> a.joinToString(text(R.string.common_comma, null, emptyArray())) { "${arg(it)}" }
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
