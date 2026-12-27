// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Looper
import android.provider.DocumentsContract
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.format.DateUtils
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.winlator.xserver.Drawable
import java.io.File
import java.time.Duration
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** The menu over a game asks the class for the present path. The class loads libwinlator.so, which is not on the PC. */
@Implements(Drawable::class)
class NoNativeCode {
    companion object {
        @JvmStatic @Implementation fun __staticInitializer__() {}
    }
}

/** [Lang] with real Android resources, and pictures of pages. The languages come from Android's own texts, so this does not depend on our translations. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34]) // the image of targetSdk 28 is not on the PC, 33 and 34 are
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LangScreenTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private val text = android.R.string.VideoView_error_title

    /** As a new process: Android makes the providers of the manifest before anything else. */
    @Before fun start() {
        ReflectionHelpers.setStaticField(Lang::class.java, "english", ReflectionHelpers.getStaticField(Lang::class.java, "none"))
        val info = app.packageManager.resolveContentProvider(ContainerDocumentsProvider.AUTHORITY, 0)!!
        Robolectric.buildContentProvider(ContainerDocumentsProvider::class.java).create(info)
    }

    private fun phone(qualifiers: String) {
        RuntimeEnvironment.setQualifiers("+$qualifiers")
        app.onConfigurationChanged(app.resources.configuration)
    }

    private fun show(content: @Composable () -> Unit): ActivityController<ComponentActivity> =
        Robolectric.buildActivity(ComponentActivity::class.java).setup().also { it.get().setContent(content = content); idle() }

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1)) // Compose draws with the next frame

    private fun <T : Any> soon(what: String, value: () -> T?): T {
        repeat(100) { value()?.let { return it }; Thread.sleep(50) }
        throw AssertionError("not within 5 s: $what")
    }

    @Test fun textsOfEachLanguage() {
        val seen = Lang.ALL.associate { Lang.set(it.tag); it.tag to Lang.s(text) }
        assertEquals("Video problem", seen["en"])
        assertEquals("视频问题", seen["zh-CN"])
        assertEquals("not the text of Hong Kong", "影片發生問題", seen["zh-TW"])
        assertEquals("Masalah video", seen["in"])
        assertEquals("each is another one: $seen", Lang.ALL.size, seen.values.toSet().size)
        assertEquals("Video problem", Lang.en(text))
        Lang.set("ko")
        assertTrue("the search finds both", found("video PROBLEM", Lang.both(text)) && found(seen.getValue("ko").take(3), Lang.both(text)))
        Lang.set("en")
        assertEquals("Video problem", Lang.both(text))
    }

    /** Android's question for the first volume of an empty list. Robolectric has no volumes at the start. */
    @Test fun storageAccessWithoutAVolume() = assertEquals(false, StorageAccess.granted(app))

    @Test fun searchOfTheSettingsKnowsEnglish() {
        Lang.set("ar")
        for ((typed, id) in listOf("on-screen controls" to "overlay", "vibration" to "overlay", "dxvk hud" to "hud", "directx 12" to COMPONENT + "VKD3D"))
            assertTrue(typed, searchSettings(typed).any { it.id == id })
    }

    @Test fun pluralsAndDigits() {
        val attempts = app.resources.getIdentifier("pinpuk_attempts", "plurals", "android")
        Lang.set("ru")
        assertEquals("one, few and many", 3, listOf(1, 3, 5).map { n -> Lang.q(attempts, n, n).replace("$n", "") }.toSet().size)
        for (t in listOf("ar", "hi")) { Lang.set(t); assertTrue(t, "11" in Lang.q(attempts, 11, 11)) }
    }

    @Test fun formsOfThePlurals() {
        for ((tag, forms) in PLURAL_FORMS) assertEquals(tag, forms.toSet(), android.icu.text.PluralRules.forLocale(java.util.Locale.forLanguageTag(tag)).keywords)
    }

    /** The list in Settings: a tap changes the language at once, and TalkBack reads which one is chosen. */
    @Config(qualifiers = "w400dp-h1400dp-xhdpi")
    @Test fun choiceOfTheLanguage() {
        Lang.set("")
        val a = show { PanvkTheme("dark", false) { LanguageSettings {} } }
        val compose = (a.get().findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as android.view.ViewGroup).getChildAt(0) as androidx.compose.ui.node.RootForTest
        fun rows() = compose.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }
        fun chosen() = rows().filter { it.config[SemanticsProperties.Selected] }.map { n -> n.config[SemanticsProperties.Text].joinToString(" | ") }
        assertEquals("the phone, and each language", 1 + Lang.ALL.size, rows().size)
        draw("languages-whole", a.get().window.decorView)
        assertEquals(listOf("Phone's language (English)"), chosen())
        rows().single { it.config[SemanticsProperties.Text].first().text == "Deutsch" }.config[SemanticsActions.OnClick].action!!()
        idle()
        assertEquals("de", Lang.tag)
        assertEquals("its own name once only", listOf("Deutsch"), chosen())
        assertTrue("the others in German", rows().any { n -> n.config[SemanticsProperties.Text].map { it.text } == listOf("Fran\u00e7ais", "Franz\u00f6sisch") })
        a.pause().stop().destroy()
    }

    @Test fun wordsInsideOfAText() {
        val two = { android.R.string.VideoView_error_title.let { Words(it) } }
        Lang.set("de")
        assertEquals(Lang.s(text), "${two()}")
        assertEquals("the log stays English", "Video problem", two().english)
        Lang.set("ar")
        assertEquals("needs no marks", Lang.s(text), "${two()}")
        assertTrue("\u2068v2 (a)\u2069" in Lang.s(R.string.component_not_installed, "v2 (a)"))
        assertEquals("v2 (a) (not installed)", Lang.en(R.string.component_not_installed, "v2 (a)"))
        for (t in listOf("ar", "hi", "de")) { Lang.set(t); assertEquals(t, if (t == "de") "1,5" else "1.5", Lang.number("%.1f", 1.5).replace('\u066b', '.')) }
        assertEquals("Latin digits", "26", java.text.SimpleDateFormat("dd", Lang.dates).format(java.util.Date(1798282800000)))
    }

    /** As Android draws it, from the left to the right. */
    private fun drawn(text: String): String {
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, TextPaint().apply { textSize = 20f }, 2000).setTextDirection(TextDirectionHeuristics.RTL).build()
        // By the second letter: the first one can stand at the edge of a run, which has two places.
        return Regex("[^ \u2068\u2069]{2,}").findAll(text).sortedBy { layout.getPrimaryHorizontal(it.range.first + 1) }.joinToString(" ") { it.value }
    }

    @Test fun wordsKeepTheirOrderInArabic() {
        Lang.set("ar")
        val (before, minutes) = listOf("\u0642\u0628\u0644", "\u062f\u0642\u0627\u0626\u0642")
        assertEquals("$minutes 55 $before Played", drawn("Played " + Lang.line(listOf("$before 55 $minutes"))))
        assertEquals("$minutes Touch: Auto xx $before", drawn("$before ${Lang.line(listOf("Touch: " + Lang.line(listOf("Auto xx"))))} $minutes"))
        assertEquals("5.7 GiB $before", drawn("$before ${Lang.line(listOf("5.7 GiB"))}"))
        assertEquals("the reason for the marks", "${before.reversed()} 5  ·  6 ${before.reversed()}", signs("$before \u200e5  ·  \u200e6 $before"))
        assertEquals("numbers at both sides of the dot", "${before.reversed()} 6  ·  5 ${before.reversed()}", signs(Lang.line(listOf("$before \u200e5", "\u200e6 $before"))))
        assertTrue("a number and its unit", "\u206832.0 °C\u2069" in Lang.s(R.string.perf_temperature_value, "31.9", "32.0"))
    }

    /**
     * The window of a menu gets its direction after the first layout. In a column as wide as its longest text, Compose then keeps the first layout of the texts:
     * the short last line stays on the left. A direction in the style prevents that. When the first assertion fails, Compose is repaired and [PanvkTheme] needs no style.
     * Not with a real menu: its endless loop for its place hangs the test. A part of [changeShowsAtOnce], because it needs changes too.
     */
    private fun menusInArabic() {
        fun side(style: @Composable () -> TextStyle): String {
            var direction by mutableStateOf(LayoutDirection.Ltr)
            val a = show { PanvkTheme("light", false) { Surface(Modifier.fillMaxSize()) {
                val own = style()
                CompositionLocalProvider(LocalLayoutDirection provides direction) { Column(Modifier.width(IntrinsicSize.Max)) { Text("\u0642".repeat(20) + "\n\u0642", style = own) } }
            } } }
            direction = LayoutDirection.Rtl
            idle()
            val v = a.get().window.decorView
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
            val ink = (0 until b.height).map { y -> (0 until b.width).filter { x -> android.graphics.Color.luminance(b.getPixel(x, y)) < 0.2f } }.filter { it.isNotEmpty() }
            a.pause().stop().destroy()
            return if (ink.last().average() < (ink.minOf { it.first() } + ink.maxOf { it.last() }) / 2) "left" else "right"
        }
        assertEquals("without a direction", "left", side { TextStyle(fontSize = 14.sp) })
        for (style in listOf<@Composable () -> TextStyle>({ MaterialTheme.typography.labelLarge }, { MaterialTheme.typography.bodySmall }))
            assertEquals("right", side(style))
    }

    /** Each sign from the left to the right, as Android draws it. Brackets are as in the text, Android draws them the other way round. */
    private fun signs(text: String): String {
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, TextPaint().apply { textSize = 20f }, 2000).setTextDirection(TextDirectionHeuristics.RTL).build()
        fun left(i: Int) = android.graphics.Path().also { layout.getSelectionPath(i, i + 1, it) }.let { p -> android.graphics.RectF().also { p.computeBounds(it, true) }.left }
        return text.indices.filter { text[it] !in "\u2068\u2069\u200e\u200f" }.sortedBy(::left).joinToString("") { "${text[it]}" }
    }

    @Test fun latinWordsInArabicTexts() {
        anotherLanguage()
        val before = "\u0642\u0628\u0644"
        for (word in listOf(".NET", "C:", "C:\\...", "10_0", "1.2 GB", "2005-2012", "-5", "X+", "/dev/mali0", "0.1%", ".wine", "60 FPS")) {
            Lang.raw = { _, _ -> "$before $word $before" }
            assertTrue("$word: ${signs(Lang.s(0))}", " $word " in signs(Lang.s(0)))
        }
        Lang.raw = { _, _ -> "$before Wine." }
        assertEquals("the end of a sentence", ".Wine ${before.reversed()}", signs(Lang.s(0)))
        Lang.raw = { _, _ -> "%1\$s/s" }
        assertEquals("no Arabic word", "5.7 MB/s", signs(Lang.s(0, "5.7 MB")))
        Lang.raw = { _, _ -> "%1\$s / %2\$s ms" }
        assertEquals("in the order of the name", "9 ms / 8", signs(Lang.s(0, "8", "9")))
        assertEquals("the same alone on a line", "9 ms / 8", signs(Lang.value(Lang.s(0, "8", "9"))))
        for (value in listOf("27.0.0-devel (git-521d5e60aa)", "3.1.1-5-arm64ec", "/sdcard/Games/a.exe", "Translates Direct3D to Vulkan.")) assertEquals(value, signs(Lang.value(value)))
        Lang.raw = { _, _ -> "$before %1\$s / %2\$s MB (%3\$d%%)" }
        assertEquals("a number and its unit", ")25%( 5.00 MB / 1.25 ${before.reversed()}", signs(Lang.s(0, "1.25", "5.00", 25)))
        Lang.raw = { _, _ -> "$before Proton %1\$s $before" }
        assertTrue("a name and its version", " Proton 10.0-custom " in signs(Lang.s(0, "10.0-custom")))
        Lang.raw = { _, _ -> "$before %1\$s %2\$s" }
        assertEquals("both filled in", "DXVK 3.1.1 ${before.reversed()}", signs(Lang.s(0, "DXVK", "3.1.1")))
        Lang.raw = { _, _ -> "$before (%1\$s)" }
        assertEquals("a Latin name with Arabic words", ")${before.reversed()} EGL( ${before.reversed()}", signs(Lang.s(0, "EGL $before")))
        Lang.raw = { _, _ -> "$before .NET «any CPU» $before" }
        assertTrue("a quotation: ${signs(Lang.s(0))}", " »any CPU« .NET " in signs(Lang.s(0)))
        Lang.raw = { _, _ -> "PanPlay" }
        assertEquals("needs no marks", "PanPlay", Lang.s(0))
        Lang.raw = { _, _ -> "$before %1\$s" }
        assertEquals("not filled in yet: a name that is stored", "$before %1\$s", Lang.s(0))
    }

    @Test fun namesInOneLine() {
        val game = Shortcut("game-1", "Moon Garden", "/data/none/moon.exe")
        for (tag in listOf("en", "zh-CN", "ar")) {
            Lang.set(tag)
            val comma = Lang.s(R.string.common_comma)
            fun plain(s: String) = s.filter { it !in "\u200e\u200f\u2068\u2069" }
            assertEquals(tag, "NVIDIA GeForce GT 1030${comma}2 GB", plain(ShownGpu.cardOptions.first().second).replace("\u00a0", " "))
            assertEquals(tag, 2, plain(BuiltinTests.checksText("5 passed, 1 failed")).split(comma).size)
            assertEquals(tag, tag == "en", ", " in BuiltinTests.checksText("5 passed, 1 failed"))
            assertEquals(tag, "DXVK v3.1.1-5${comma}vkd3d-proton v3.0.1", plain(gameLines(mapOf("DXVK" to "3.1.1-5", "VKD3D" to "3.0.1"), "", RenderApi.AUTO).single().second))
            val output = LaunchInfoResolver.resolve(app, game).controller.version
            assertTrue(output, "keyboard" !in output && plain(Lang.s(ControllerConfig.default(app).outputText)) in plain(output))
        }
    }

    /** The label of an [InfoRow] is readable, and breaks only between words, also with the largest system font. */
    @Config(qualifiers = "w400dp-h2400dp-xhdpi")
    @Test fun labelsBreakBetweenWords() {
        val ids = listOf(R.string.component_rootfs, R.string.component_driver, R.string.game_detected_api, R.string.game_last_api, R.string.game_arch, R.string.run_duration,
            R.string.run_average_fps, R.string.run_low_fps, R.string.session_api, R.string.run_driver, R.string.game_resolution, R.string.run_code, R.string.run_tombstone)
        val bad = mutableListOf<String>()
        for (scale in listOf(1f, 1.3f, 2f)) {
            RuntimeEnvironment.setFontScale(scale)
            for (language in Lang.ALL) {
                Lang.set(language.tag)
                val labels = ids.map { Lang.s(it) } + "vkd3d-proton"
                val a = show { PanvkTheme("dark", false) { Column { labels.forEach { InfoRow(it, "x") } } } }
                val compose = (a.get().findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as android.view.ViewGroup).getChildAt(0) as androidx.compose.ui.node.RootForTest
                val texts = compose.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).filter { it.config.getOrNull(SemanticsProperties.Text)?.single()?.text in labels }
                assertEquals(labels.size, texts.size)
                for (n in texts) {
                    val l = mutableListOf<androidx.compose.ui.text.TextLayoutResult>().also { n.config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single()
                    val text = l.layoutInput.text.text
                    val dp = with(l.layoutInput.density) { l.layoutInput.style.fontSize.toDp().value }
                    if (dp < 9.5f || l.hasVisualOverflow || (0 until l.lineCount - 1).any { text[l.getLineEnd(it) - 1].let { c -> c != ' ' && c < '\u1100' } }) bad += "${language.tag} x$scale $text: $dp dp, ${l.lineCount} lines"
                }
                a.pause().stop().destroy()
            }
        }
        assertEquals("", bad.joinToString("\n"))
    }

    /** What goes into a file is the same in every language, and a name in a file has no marks. */
    @Test fun filesHaveNoLanguage() {
        val all = MangoHudSettings.Cfg(true, MangoHudSettings.GROUPS.flatMap { it.opts }.associate { it.key to it.hint.ifEmpty { "1.5" } })
        val seen = Lang.ALL.map { Lang.set(it.tag); MangoHudSettings.confText(all) + MangoHudSettings.toJson(all) + ControllerConfig.WASD.toJson() + SlotTable().apply { put(1, TOUCH) }.toJson() }
        assertEquals(1, seen.toSet().size)
        Lang.set("ar")
        val copy = ControllerLibrary.load(app, ControllerLibrary.save(app, null, ControllerConfig.default(app).with(name = ControllerLibrary.copyName(app, "Moon Garden"))))!!
        assertTrue(copy.name, "Moon Garden" in copy.name && copy.name.none { it in '\u2066'..'\u2069' })
        assertEquals("the user's name stays", copy.name, Lang.run { set("de"); ControllerLibrary.user(app).single().config.name })
    }

    /** Each text is its number, apart from the English ones for logs. So this finds a visible text in a report also before there are translations. */
    private fun anotherLanguage() {
        val name = Lang::class.java.name + "\$Shown"
        val shown = ReflectionHelpers.callConstructor(Class.forName(name), ClassParameter.from(String::class.java, "ar"), ClassParameter.from(String::class.java, "ar"), ClassParameter.from(Resources::class.java, null))
        ReflectionHelpers.getStaticField<MutableState<Any>>(Lang::class.java, "shown\$delegate").value = shown
        Lang.raw = { id, _ -> "\u27e6\u0642$id\u27e7" }
        assertTrue(Lang.s(R.string.common_cancel).startsWith("\u27e6"))
        assertEquals("Cancel", Lang.en(R.string.common_cancel))
    }

    /** The logs of a session, the ZIP for the upload with its manifest, and the record for the server. Without numbers: times and sizes differ. */
    private fun report(): List<String> {
        ControllerInput.config = ControllerConfig.asset(app, "wasd.json")!!
        val dir = SessionLogs.collect(app, Shortcut("game-1", "Moon Garden", "/data/none/moon.exe"), "/data/none/moon.exe", System.currentTimeMillis() - 60_000, "a line\n", false)
        val zip = SessionLogs.buildCloudZip(app, dir)
        val a = UploadPathState("catbox / gofile", url = "https://files.catbox.moe/x.zip").verified(null)
        val b = UploadPathState(Words(R.string.upload_storage), url = "https://example.org/x.zip").verified(friendlyUploadError(java.net.SocketTimeoutException()))
        val record = buildUploadRecord(app, zip, "00", a, b)
        assertEquals("true false", "${record["verified_a"]} ${record["verified_b"]}")
        val files = ZipFile(zip).use { z -> z.entries().toList().sortedBy { it.name }.map { e -> e.name + "\n" + z.getInputStream(e).bufferedReader().readText() } }
        dir.deleteRecursively()
        return (files + "$record").map { it.replace(Regex("[0-9a-f]{64}|[0-9]+"), "#") }
    }

    @Test fun reportsHaveNoLanguage() {
        Lang.set("en")
        val english = report()
        for (name in listOf("session.json", "summary.txt", "config.txt", "device.txt", "manifest.json")) assertTrue(name, english.any { name in it.lineSequence().first() })
        assertTrue("the name of the config that comes with PanPlay", english.any { "\"name\": \"Keyboard + mouse (WASD)\"" in it })
        anotherLanguage()
        assertEquals(english, report())
    }

    /** Texts of several paragraphs: the log and what the game loop writes stay English. */
    @Test fun problemsOfTheWindowsFiles() {
        Lang.set("en")
        val problem = ContainerRescue.protonMissing("10.0-custom", "11.0-2")
        val english = problem.text
        assertEquals(english, problem.message)
        assertEquals(4, english.split("\n\n").size)
        val both = UserMessage(listOf("wineboot: exit 5", ContainerRescue.noSpace(ContainerRescue.SPACE)))
        assertTrue("PanPlay needs 1.2 GB of" in both.text)
        anotherLanguage()
        assertEquals(english, ContainerRescue.protonMissing("10.0-custom", "11.0-2").message)
        assertTrue(problem.text.split("\n\n").all { it.startsWith("\u27e6") })
        assertTrue(both.text, both.text.startsWith("wineboot: exit 5\n\n\u27e6") && "PanPlay needs 1.2 GB of" in both.message!!)
    }

    /** What is stored in English is translated when it is shown, also from an older version. What a download keeps is the sentence that the user has read. */
    @Test fun textsOfTheStores() {
        Lang.set("en")
        val stored = listOf(StoreNotes.NOT_FOR_WINDOWS, StoreNotes.ANTI_CHEAT, EpicApi.NEEDS_SIGN_IN, "This game is installed by another program (Origin), so PanPlay cannot install it.")
        assertEquals(stored, stored.map { StoreNotes.text(it) })
        val needed = SignInNeeded(SignInAgain(EpicApi), signedOut = true)
        val paused = LoadPaused(StoreInstall.blocked(null, wifiOnly = true)!!, auto = true)
        val english = paused.text
        anotherLanguage()
        assertTrue(stored.all { StoreNotes.text(it).startsWith("\u27e6") })
        assertTrue(StoreNotes.needs(listOf(StoreNotes.RUNTIMES, "MSVC2019")).let { "${it[0]}".contains('\u27e6') && it[1] == "MSVC2019" })
        assertTrue(paused.text.startsWith("\u27e6") && needed.text.startsWith("\u27e6"))
        assertEquals("for the log", listOf(english, "Sign in to Epic again."), listOf(paused.message, needed.message))
    }

    @Test fun reasonsOfAFailedUpload() {
        Lang.set("en")
        assertEquals("Timed out", friendlyUploadError(java.net.SocketTimeoutException("x")))
        assertEquals("Host not reachable", friendlyUploadError(java.net.UnknownHostException("catbox.moe")))
        assertEquals("Network error: connection lost", friendlyUploadError(java.io.IOException("okhttp3.internal.x@1f")))
        assertEquals("HTTP 502: busy", friendlyUploadError(java.io.IOException("HTTP 502: busy")))
        assertEquals("rate limited", friendlyUploadError(UserMessage(R.string.upload_error_rate)))
        val part = UserMessage(R.string.upload_error_rate)
        assertTrue("with both languages, as a part of another message", uploadError(part) === part)
        anotherLanguage()
        assertTrue(friendlyUploadError(java.net.SocketTimeoutException("x")).startsWith("\u27e6"))
    }

    @Test fun timeSinceARun() {
        val now = 1798282800000 // 26 December 2026
        fun android(ms: Long) = "${DateUtils.getRelativeTimeSpanString(ms, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE)}"
        val hour = 3_600_000L
        val times = listOf(60_000L, 5 * 60_000, hour, 23 * hour, 25 * hour, 50 * hour, 6 * 24 * hour, 8 * 24 * hour, 400 * 24 * hour, -5 * 60_000).map { now - it }
        Lang.set("en")
        assertEquals("the same as Android, which has only the language of the phone", times.map(::android), times.map { ago(it, now) })
        Lang.set("de")
        assertTrue(ago(times[1], now), ago(times[1], now).startsWith("Vor 5 Min"))
        Lang.set("ar")
        assertTrue("Latin digits: ${ago(times[1], now)}", '5' in ago(times[1], now))
    }

    @Test fun followsThePhone() {
        for ((phone, tag) in listOf("zh-rHK" to "zh-TW", "b+zh+Hant" to "zh-TW", "zh-rSG" to "zh-CN", "in-rID" to "in", "pt-rPT" to "pt-BR", "nl" to "en")) {
            phone(phone)
            assertEquals(phone, tag, Lang.tag)
        }
        Lang.set("de")
        phone("fr")
        assertEquals("an own choice stays", "de", Lang.tag)
        Lang.set("")
        assertEquals("fr", Lang.tag)
        assertEquals("the language of downloads is not ours to change", "fr", Resources.getSystem().configuration.locales[0].language)
    }

    @Test fun choiceIsKept() {
        Lang.set("ko")
        start()
        assertEquals("ko", Lang.choice)
        app.getSharedPreferences("launcher", 0).edit().putString("language", "xx").commit() // of a newer version
        start()
        assertEquals("", Lang.choice)
        assertEquals("en", Lang.tag)
    }

    /** Sdk 33: classes of its own, because Compose watches for changes only in the first test of a process. */
    @Config(sdk = [33]) @Test fun changeShowsAtOnce() {
        val seen = mutableListOf<Pair<String, LayoutDirection>>()
        val a = show { PanvkTheme("dark", false) { seen += Lang.s(text) to LocalLayoutDirection.current } }
        Thread { Lang.set("ar") }.apply { start(); join() }
        idle()
        assertEquals(listOf(LayoutDirection.Ltr, LayoutDirection.Rtl), seen.map { it.second })
        assertEquals("the same activity", 2, seen.map { it.first }.toSet().size)
        a.pause().stop().destroy()
        menusInArabic()
    }

    @Test fun textsThatAndroidKeeps() {
        val roots = DocumentsContract.buildRootsUri(ContainerDocumentsProvider.AUTHORITY)
        fun roots() = shadowOf(app.contentResolver).notifiedUris.count { it.uri == roots }
        Lang.set("de")
        soon("roots") { roots().takeIf { it == 1 } }
        assertEquals("no channel, no question from Android", 0, manager.notificationChannels.size)
        manager.createNotificationChannel(NotificationChannel(StoreDownloadService.CHANNEL, "old", NotificationManager.IMPORTANCE_LOW))
        Lang.set("fr")
        soon("name of the channel") { manager.getNotificationChannel(StoreDownloadService.CHANNEL).name.takeIf { it != "old" } }
        soon("roots") { roots().takeIf { it == 2 } }
        assertEquals("no other channel", 1, manager.notificationChannels.size)
    }

    @Test fun notificationOfARunningGame() {
        GameService.start(app, LaunchOptions())
        assertNotNull("started", shadowOf(app).nextStartedService)
        Lang.set("de")
        soon("again") { shadowOf(app).nextStartedService }
        GameService.stop(app)
        GameService.renew(app)
        assertNull("not after the game", shadowOf(app).nextStartedService)
    }

    /**
     * Look at them after a change of a page: build/outputs/pictures. A dialog is a window of its own: only it is in the picture with [dialog].
     * [tapAt]: opens what is there first, dp from the upper edge; in a dialog it is a tap on the column at the start.
     */
    @Config(qualifiers = "w400dp-h800dp-xhdpi", shadows = [NoNativeCode::class], instrumentedPackages = ["com.winlator.xserver"])
    @Test fun pictures() {
        shadowOf(manager).setNotificationsEnabled(false)
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", 30) // the glass of GlassPage needs a GPU
        Lang.set("en")
        gamesOfTheStores() // before the first page that asks for the downloads
        for (tag in PICTURE_TAGS) for (mode in PICTURE_MODES) {
            Lang.set(tag)
            picture("downloads-$tag-$mode", mode) { DownloadsPage(false, {}, {}, {}) }
            SettingsView.show(SettingsTab.GRAPHICS)
            picture("settings-$tag-$mode", mode) { SettingsPages(true, { null }, emptyMap(), emptyMap(), {}) {} }
            picture("drivers-$tag-$mode", mode) {
                val d = Driver("x", "Mesa PanVK", "", "", "27.0.0", "/x.so", true, "Mesa 34a57998", "0123456789abcdef")
                DriversScreen(listOf(d, d.copy(id = "y", bundled = false, version = Driver.UNKNOWN)), d, null, false, false, {}, {}, {}, {}, false, "my-driver")
            }
            picture("controls-$tag-$mode", mode) { Column { OverlaySettings(); } }
            picture("fps-$tag-$mode", mode) { Column(Modifier.padding(16.dp)) { FpsLimitField(60) {}; Text("${size(6_120_000_000)}"); Text("${duration(7520)}") } }
            val game = Shortcut("game-1", "Moon Garden", "/data/none/moon.exe", args = "-windowed", env = mapOf("A" to "1", "B" to "2"), fpsLimit = 60, lastPlayed = System.currentTimeMillis() - 5 * 60_000)
            ShortcutStore.save(app, game)
            picture("games-$tag-$mode", mode) { GamesScreen(emptyList(), "1280x720", false, null, {}, {}, {}) }
            val page: @Composable () -> Unit = { GamePages(game, emptyList(), "1280x720", false, null, null, {}, {}, {}, {}, {}, {}) }
            picture("game-$tag-$mode", mode, content = page)
            picture("game-graphics-$tag-$mode", mode, tapAt = 505, content = page)
            for (scale in listOf(1f, 2f)) picture("labels-$tag-$mode-x${scale.toInt()}", mode) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    Column(Modifier.padding(16.dp)) {
                        for (id in listOf(R.string.component_driver, R.string.game_detected_api, R.string.game_last_api, R.string.game_arch)) InfoRow(Lang.s(id), "DXVK (D3D11)")
                        InfoRow("vkd3d-proton", "v3.0.1")
                    }
                }
            }
            GameSession.set(game, game.exe)
            FpsOverlayPrefs.setOn(app, true)
            ReflectionHelpers.setStaticField(ContainerManager::class.java, "lastComponents", mapOf("Proton" to "11.0-2-arm64ec", "DXVK" to "3.1.1-5-arm64ec", "VKD3D" to "3.0.1-452-2-g22307558"))
            for (tab in 0..4) picture("menu$tab-$tag-$mode", mode, dialog = true, tapAt = 93 + 48 * tab) {
                GameMenu(false, {}, {}, {}, {}, {}, false, {}, {}, {})
            }
            ReflectionHelpers.setStaticField(ContainerManager::class.java, "lastComponents", emptyMap<String, String>())
            picture("stop-$tag-$mode", mode, dialog = true) { StopGameDialog(game.name, {}, {}, glass = true) }
            val session = SessionFlow.begin(game.name, game)
            SessionFlow.result(session, RunResult("Crashed", "The run broke off without an exit code.", bad = true)) { app.filesDir } // the page before it has an endless animation: the test would hang
            picture("ended-$tag-$mode", mode) { SessionPages() }
            SessionFlow.clear(session)
            ControllerSlots.init(app)
            picture("players-$tag-$mode", mode) { PlayersCard() }
            for (touch in listOf(true, false)) picture("library-${if (touch) "touch" else "config"}-$tag-$mode", mode) { ControlsScreen(touch) {} }
            picture("config-$tag-$mode", mode, dialog = true) { ControllerEditorScreen(ControllerConfig.WASD.with(name = "Moon Garden"), false, Lang.s(R.string.library_saved), {}, {}) }
            picture("mangohud-$tag-$mode", mode, dialog = true) { MangoHudPage("game-1", "Moon Garden") {} }
            picturesOfTheLogs(tag, mode)
            picturesOfTheWindowsFiles(tag, mode)
            picturesOfTheStores(tag, mode)
            SettingsView.show(SettingsTab.GENERAL)
            picture("general-$tag-$mode", mode) { SettingsPages(false, { null }, mapOf(SettingsTab.GENERAL to { AppearanceSettings(mode, {}, true, {}) }), emptyMap(), {}) {} }
            picture("general-off-$tag-$mode", mode) { SettingsPages(true, { null }, emptyMap(), emptyMap(), {}, off = { if (it == "first") Lang.s(R.string.common_busy) else null }) {} }
            SettingsView.show(SettingsTab.GENERAL, "language")
            for (scale in listOf(1f, 2f)) picture("languages-$tag-$mode-x${scale.toInt()}", mode) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) { SettingsPages(false, { null }, emptyMap(), emptyMap(), {}) { LanguageSettings {} } }
            }
            SettingsView.close()
            picture("notice-$tag-$mode", mode) { NotificationNotice() }
            picture("news-$tag-$mode", mode) { PageList { whatsNew() } }
            picture("news-dialog-$tag-$mode", mode, dialog = true) { WhatsNewDialog() }
        }
        picturesOfTheLayoutEditor()
    }

    /** The pages of a recorded session and of its performance, and the dialogs of the upload. */
    private fun picturesOfTheLogs(tag: String, mode: String) {
        UiPrefs.setTheme(app, mode)
        val dir = File(SessionLogs.root(app), "20261226-213000_Moon_Garden").apply { mkdirs() }
        File(dir, "wine-run.log").writeText("0024:err:module:load failed\n0024:warn:heap:low 5\n0030:warn:heap:low 7\n(done) wine: ready.\n")
        File(dir, "config.txt").writeText("== Shortcut ==\n{\"name\": \"Moon Garden\"}\n\n== Wine command ==\nwine C:\\moon.exe\n")
        File(dir, "device.txt").writeText("Device: Xiaomi POCO X6 Pro\n")
        File(dir, "session.json").writeText("""{"time":1798282800000,"game":"Moon Garden","exit":53,"missingDll":"msvcp140.dll","durationSec":3725,"api":"DXVK (D3D11)","perfId":"20261226-213000_Moon",
            "manifestInfo":{"driver":{"name":"PanVK","version":"27.0.0"},"components":{"DXVK":"3.1.1-5"},"resolution":"1280x720"}}""")
        val perf = PerfRecorder.dir(app)
        File(perf, "20261226-213000_Moon.json").writeText("""{"game":"Moon Garden","dxvkStats":true,"durationSec":3725.4,"avgFps":57.3,"low1Fps":41.2,"low01Fps":33,"minFps":28.4,"maxFps":60.1,
            "frametimeP50Ms":16.7,"frametimeP95Ms":21,"frametimeP99Ms":30.2,"stutters":12,"gpuLoadAvg":81,"gpuLoadMax":99,"gameCpuAvg":32.1,"gameCpuMax":60,"gameCoresAvg":2.6,"ramPeakMb":2210,"fileReadsMb":0,
            "battTempAvgC":38.1,"battTempMaxC":41.5,"powerAvgMw":5120,"cpuFreqAvgMhz":2100,"driver":"PanVK","driverVersion":"27.0.0","emulator":"FEX Compatibility","resolution":"1280x720","dxvk":"3.1.1-5"}""")
        File(perf, "20261226-213000_Moon-sys.csv").writeText("t_ms,procs,game_cpu_pct,game_rss_mb,batt_temp_c\n" + (1..60).joinToString("\n") { "${it * 1000},1,${it % 9 + it / 2},${1000 + it * 20},${36 + it / 12}" })
        val open = { i: Intent -> i.putExtra("dir", dir.name).putExtra("id", "20261226-213000_Moon") }
        fun page(name: String, c: Class<out ComponentActivity>, i: Intent, tab: Int? = null) {
            val a = Robolectric.buildActivity(c, i).setup()
            repeat(20) { Thread.sleep(25); idle() } // it reads the files
            val v = a.get().window.decorView
            tab?.let { n -> nodes(a.get()).filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }[n].config[SemanticsActions.OnClick].action!!(); repeat(10) { Thread.sleep(25); idle() } } // their places change with the language
            draw("$name-$tag-$mode", v)
            a.pause().stop().destroy()
        }
        page("sessions", SessionLogsActivity::class.java, Intent(app, SessionLogsActivity::class.java))
        page("session", SessionLogsActivity::class.java, open(Intent(app, SessionLogsActivity::class.java)))
        page("session-problems", SessionLogsActivity::class.java, open(Intent(app, SessionLogsActivity::class.java)), 1)
        page("session-details", SessionLogsActivity::class.java, open(Intent(app, SessionLogsActivity::class.java)), 3)
        page("performance", PerfReportActivity::class.java, open(Intent(app, PerfReportActivity::class.java)))
        picture("log-$tag-$mode", mode) { LogViewer(File(dir, "wine-run.log"), -1) {} }
        val upload = CloudUploadState().apply { startFlow(dir) }
        picture("upload-$tag-$mode", mode, dialog = true) { CloudUploadFlow(upload) }
        upload.dismissConfirm()
        upload.isUploading = true
        upload.pathAState = upload.pathAState.copy(bytesSent = 1_310_720, totalBytes = 5_242_880)
        upload.pathBState = upload.pathBState.copy(step = UploadStep.TOO_BIG)
        picture("upload-running-$tag-$mode", mode, dialog = true) { CloudUploadFlow(upload) }
        upload.isUploading = false
        upload.uploadSha256 = "0123456789abcdef".repeat(4)
        upload.recordStatus = R.string.upload_recorded
        upload.pathAState = UploadPathState("catbox / gofile", url = "https://files.catbox.moe/abc123.zip", directUrl = "https://files.catbox.moe/abc123.zip").verified("x")
        upload.showLinkDialog = true
        picture("upload-done-$tag-$mode", mode, dialog = true) { CloudUploadFlow(upload) }
        upload.showLinkDialog = false
        upload.showErrorDialog = true
        upload.pathAState = UploadPathState("catbox / gofile", step = UploadStep.FAILED, error = UserMessage(R.string.upload_both_failed, Words(R.string.upload_error_timeout), "HTTP 502").text)
        picture("upload-failed-$tag-$mode", mode, dialog = true) { CloudUploadFlow(upload) }
    }

    /** The page of the requirements, and the questions about damaged and old Windows files. */
    private fun picturesOfTheWindowsFiles(tag: String, mode: String) {
        val c = File(app.filesDir, "container")
        fun put(path: String, text: String = "x") = File(c, path).apply { parentFile!!.mkdirs(); writeText(text) }
        ContentManager.deleteTree(c)
        put(ContainerCheck.DONE)
        put("container.json", """{"use_Proton":"${ContentManager.PANPLAY}"}""")
        put("old-1/.wine/drive_c/users/xuser/Documents/save.dat")
        put(".wine/drive_c/ProgramData/Game/save.dat")
        ContainerCheck.of(c).let { ContainerProblem.report(it.message, it) }
        picture("windows-damaged-$tag-$mode", mode, dialog = true) { ContainerProblemDialog { _, _ -> } }
        ContainerProblem.report(ContainerRescue.protonMissing("10.0-custom", "11.0-2"), instead = Fix.RENEW)
        picture("windows-proton-$tag-$mode", mode, dialog = true) { ContainerProblemDialog { _, _ -> } }
        ContainerProblem.solved()
        for (dll in listOf("ntdll", "kernel32", "kernelbase")) put(".wine/drive_c/windows/system32/$dll.dll")
        put(".wine/system.reg", ContainerCheck.REGISTRY_HEADER)
        OldContainerNote.add(app, ContainerRescue.Note("old-1", taken = true, own = true))
        picture("windows-new-$tag-$mode", mode, dialog = true) { OldContainerDialog(true) }
        OldContainerNote.clear(app)
        picture("windows-old-$tag-$mode", mode) { Column(Modifier.padding(16.dp)) { OldContainerList(true) } }
        RequirementsView.show(emptyMap(), "directx")
        val a = show { PanvkTheme(mode, false) { Surface(Modifier.fillMaxSize()) { RequirementsScreen() } } }
        val v = a.get().window.decorView
        repeat(10) { Thread.sleep(25); idle() } // it reads the files
        draw("requirements-$tag-$mode", v)
        // The first button. Its place depends on the length of the texts.
        nodes(a.get()).first { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == Lang.s(R.string.req_install) } == true && n.config.getOrNull(SemanticsActions.OnClick) != null }.config[SemanticsActions.OnClick].action!!()
        repeat(10) { Thread.sleep(25); idle() }
        draw("requirements-ask-$tag-$mode", ShadowDialog.getLatestDialog().window!!.decorView)
        a.pause().stop().destroy()
    }

    /** Games and downloads of GOG on the device: nothing runs, and without addresses of pictures nothing is asked for in the network. */
    private fun gamesOfTheStores() {
        for ((id, title) in listOf("1001" to "Moon Garden", "1002" to "Rust & Rain")) StoreInstall.root(app, GogApi.STORE, id).apply { mkdirs() }.let {
            File(it, StoreInstall.STATE).writeText(StoreGame(GogApi.STORE, id, title, "1", "1.0", "", "en", id == "1001", listOf("MSVC2019"), StoreNotes.ANTI_CHEAT).toJson().toString())
        }
        fun load(id: String, title: String, state: LoadState, reason: String = "", why: String = "") =
            Download(GogApi.STORE, StoreTitle(id, title), state, reason, done = 3_400_000_000, total = 8_100_000_000, why = why).toJson()
        val all = listOf(
            load("1002", "Rust & Rain", LoadState.PAUSED, StoreInstall.errorText(SignInAgain(GogApi), GogApi).text, LoadPaused.SIGN_IN),
            load("1003", "Hollow Meridian", LoadState.FAILED, StoreInstall.errorText(DamagedPart(), GogApi).text), load("1001", "Moon Garden", LoadState.DONE)
        )
        File(app.noBackupFilesDir, "store-downloads.json").writeText(JSONObject().put("boot", 0).put("all", JSONArray(all)).toString())
    }

    /** The list of the stores, the page of a store and of its game, and the questions before a sign-in and before a start of Steam. */
    private fun picturesOfTheStores(tag: String, mode: String) {
        fun page(name: String, dialog: Boolean, tapAt: Float? = null, content: @Composable () -> Unit) {
            val a = show { PanvkTheme(mode, false) { Surface(Modifier.fillMaxSize()) { content() } } }
            fun read() = repeat(10) { Thread.sleep(25); idle() }
            read()
            tapAt?.let { tap(a.get().window.decorView, if (Lang.rtl) 300f else 100f, it); read() }
            draw("$name-$tag-$mode", (if (dialog || tapAt != null) ShadowDialog.getLatestDialog().window!! else a.get().window).decorView)
            a.pause().stop().destroy()
        }
        page("stores", true) { StoresPage(false, {}, {}) }
        page("store", false) { StorePage(StoreBrand.GOG, false, {}, {}) }
        page("store-game", true, 330f) { StorePage(StoreBrand.GOG, false, {}, {}) }
        page("steam-window", false) { Column(Modifier.padding(16.dp)) { SteamSection(false) {} } }
        page("store-uninstall", true) { UninstallDialog(StoreInstall.list(app, GogApi.STORE).first(), {}, {}) }
        picture("steam-consent-$tag-$mode", mode, dialog = true) { QuestionDialog(SteamHost.TITLE, SteamHost.QUESTION, Lang.s(R.string.steam_host_allow), {}, Lang.s(R.string.common_not_now), {}, {}) }
        picture("signin-consent-$tag-$mode", mode, dialog = true) { SignInWarning(SteamApi.label, Lang.s(R.string.signin_consent_steam), {}, {}) }
    }

    /** The editor of a touch layout is an activity of its own. Not a test of its own: only in the first one of a process Compose sees a change, and a dialog its direction. */
    private fun picturesOfTheLayoutEditor() {
        RuntimeEnvironment.setQualifiers("w800dp-h400dp-land-xhdpi")
        for (tag in PICTURE_TAGS) {
            Lang.set(tag)
            for ((name, at) in mapOf("all" to null, "stick" to (76f to 326f), "button" to (722f to 229f), "settings" to ((if (Lang.rtl) 256f else 544f) to 92f), "add" to ((if (Lang.rtl) 448f else 352f) to 92f))) {
                val a = Robolectric.buildActivity(TouchLayoutActivity::class.java, TouchLayoutActivity.intent(app, "preset:pad.json")).setup(); idle()
                val v = a.get().window.decorView
                at?.let { (x, y) -> tap(v, x, y) }
                draw("layout-$name-$tag", if (name == "add") ShadowDialog.getLatestDialog().window!!.decorView else v)
                a.pause().stop().destroy()
            }
        }
    }

    private fun tap(v: View, x: Float, y: Float) {
        val density = app.resources.displayMetrics.density
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) MotionEvent.obtain(0, 50, action, x * density, y * density, 0).let { v.dispatchTouchEvent(it); it.recycle() }
        idle()
    }

    private fun picture(name: String, mode: String, dialog: Boolean = false, tapAt: Int? = null, content: @Composable () -> Unit) {
        val a = show { PanvkTheme(mode, false) { Surface(Modifier.fillMaxSize()) { content() } } }
        val v = (if (dialog) ShadowDialog.getLatestDialog().window!! else a.get().window).decorView
        if (tapAt != null) {
            val width = v.width / app.resources.displayMetrics.density
            tap(v, if (!dialog) width / 2 else if (Lang.rtl) width - 40 else 40f, tapAt.toFloat())
            repeat(4) { Thread.sleep(25); idle() } // the menu reads the driver
        }
        draw(name, v)
        a.pause().stop().destroy()
    }

    private fun draw(name: String, v: View) {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        assertTrue("$name is not empty", IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }.toSet().size > 10)
        File("build/outputs/pictures/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
