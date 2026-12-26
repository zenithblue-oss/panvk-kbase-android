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
class Language(val tag: String, val name: String)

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
    val rtl get() = tag == "ar" // the only one in [ALL]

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

    /** The choice in Settings: a tag of [ALL], or empty for the language of the phone. */
    fun set(choice: String) {
        if (english === none) return
        prefs().edit().putString(PREF, choice).apply()
        show(choice)
    }

    fun s(@StringRes id: Int, vararg args: Any?) = shown.text(id, null, args)

    /** [count] chooses the form. It is not an argument by itself: q(id, n, n). */
    fun q(@PluralsRes id: Int, count: Int, vararg args: Any?) = shown.text(id, count, args)

    /** In the language of the app and in English, for a search. */
    fun both(@StringRes id: Int) = if (tag == "en") s(id) else "${s(id)} ${en(id)}"
    /** In English, for logs and reports. */
    fun en(@StringRes id: Int, vararg args: Any?) = english.text(id, null, args)

    private fun Shown.text(id: Int, count: Int?, args: Array<out Any?>): String {
        val text = when {
            res == null -> raw?.invoke(id, count) ?: return ""
            count == null -> res.getString(id)
            else -> res.getQuantityString(id, count)
        }
        return if (args.isEmpty()) text else String.format(format, text, *args)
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
