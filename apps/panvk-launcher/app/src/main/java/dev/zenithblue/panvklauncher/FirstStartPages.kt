// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.winlator.renderer.FrameGen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** What the pages ask the phone, and what they change on it. The debug build and the tests have their own answers. */
open class FirstPhone(private val ctx: Context) {
    open fun mali() = hasMali()
    /** Like "Mali-G615 MC6", empty if not known. Not on the main thread: loads the driver of the phone. */
    open fun gpu(): String = FrameGen.gpu()
    /** Not on the main thread. */
    open fun space(): Space = ContentManager.space(ctx)
    open fun files() = StorageAccess.granted(ctx)
    open fun askFiles(legacy: () -> Unit) = StorageAccess.request(ctx, legacy)
    open fun openAppDetails() { runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) } }
    /** Null: this Android shows them without a question. */
    open fun notifications(): Boolean? = if (Build.VERSION.SDK_INT < 33) null else manager().areNotificationsEnabled()
    /** Android asks once, with the first channel. After that only its settings can change the answer. */
    open fun askNotifications() {
        val ask = manager().let { wouldAsk(Build.VERSION.SDK_INT, it.areNotificationsEnabled(), it.notificationChannels.size) }
        GameService.channel(ctx)
        if (!ask) ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
    }
    open fun language(choice: String) = Lang.set(choice)
    open fun openStorage() {
        if (runCatching { ctx.startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)) }.isFailure) runCatching { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }

    private fun manager() = ctx.getSystemService(NotificationManager::class.java)
}

/** PanVK drives the kernel driver of Mali GPUs only. */
fun hasMali() = File("/dev/mali0").exists() || File("/dev/mali").exists()

/** The pages of a new installation, see [FirstStart]. [logs]: the launcher log, for a set-up that fails. */
@Composable
fun FirstStartPages(first: FirstStart, phone: FirstPhone, logs: List<String>, onFinish: () -> Unit) {
    val now = first.page ?: return
    BackHandler(enabled = first.running || first.canGoBack) { first.back() } // a running set-up is not left by accident
    GlassPage(bar = { Dots(now, first.canGoBack, onFinish.takeIf { first.again }) { first.back() } }) {
        AnimatedContent(
            now, Modifier.fillMaxSize(),
            transitionSpec = { // Compose skips this when the animations of the phone are off
                val way = if (targetState > initialState) SlideDirection.Start else SlideDirection.End
                (fadeIn(tween(220, 60)) + slideIntoContainer(way, tween(280)) { it / 8 }) togetherWith (fadeOut(tween(120)) + slideOutOfContainer(way, tween(280)) { it / 8 })
            }
        ) { page ->
            val zoom = if (roomy()) 1.25f else 1f
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density * zoom, density.fontScale), LocalBarHeight provides LocalBarHeight.current / zoom) { when (page) {
                FirstPage.LANGUAGE -> LanguagePage(phone) { first.go(FirstPage.WELCOME) }
                FirstPage.WELCOME -> WelcomePage(phone) { first.go(FirstPage.SETUP) }
                FirstPage.SETUP -> if (first.again) ReadyPage { first.go(FirstPage.ACCESS) } else SetupPage(first, phone, logs, onFinish)
                FirstPage.ACCESS -> AccessPage(phone) { first.go(FirstPage.DONE) }
                FirstPage.DONE -> Page({ Badge(Icons.Rounded.Check) }, Lang.s(R.string.first_done_title), Lang.s(R.string.first_done_text), Lang.s(if (first.again) R.string.common_done else R.string.first_open), onMain = onFinish)
            } }
        }
    }
}

@Composable
private fun Dots(page: FirstPage, back: Boolean, onClose: (() -> Unit)?, onBack: () -> Unit) = Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp)) {
    if (back) Box(Modifier.align(Alignment.CenterStart)) { BackButton(onBack) }
    if (onClose != null) TextButton(onClose, Modifier.align(Alignment.CenterEnd).heightIn(min = 48.dp).focusOutline(CircleShape)) { Text(Lang.s(R.string.common_close), maxLines = 1) }
    val spoken = Lang.s(R.string.first_page_of, page.ordinal + 1, FirstPage.entries.size)
    Row(Modifier.align(Alignment.Center).clearAndSetSemantics { contentDescription = spoken }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        for (p in FirstPage.entries) {
            val color = if (p <= page) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
            Box(Modifier.animateContentSize().size(if (p == page) 24.dp else 8.dp, 8.dp).clip(CircleShape).background(color))
        }
    }
}

/**
 * One page: picture, [title] and [text] above the [content], or beside it on a wide screen. All of it scrolls, the button [main] is always at the bottom.
 * No [main]: nothing to press now. [quiet]: other buttons of the page matter more. [leave]: a way into the app without this page.
 */
@Composable
private fun Page(
    picture: @Composable () -> Unit, title: String, text: String, main: String?, enabled: Boolean = true, quiet: Boolean = false, leave: (() -> Unit)? = null, onMain: () -> Unit, content: (@Composable ColumnScope.() -> Unit)? = null
) = BoxWithConstraints(Modifier.fillMaxSize().semantics { paneTitle = title }) {
    val head: @Composable () -> Unit = {
        Column(Modifier.widthIn(max = 440.dp).fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            picture()
            Text(title, Modifier.padding(top = 4.dp).semantics { heading() }, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
    val roomy = roomy()
    if (content != null && maxWidth > maxHeight && maxWidth >= 560.dp) Row(Modifier.fillMaxHeight().widthIn(max = 1080.dp).align(Alignment.Center).padding(horizontal = 24.dp), Arrangement.spacedBy(32.dp)) {
        Scrolling(Modifier.weight(0.8f)) { head() }
        Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.Center) {
            Scrolling(Modifier.weight(1f, fill = !roomy), fill = !roomy) { content() }
            MainButton(main, enabled, quiet, onMain)
            LeaveButton(leave)
        }
    } else Column(Modifier.fillMaxHeight().widthIn(max = 560.dp).align(Alignment.Center).padding(horizontal = 24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Scrolling(Modifier.weight(1f, fill = !roomy), fill = !roomy) {
            head()
            if (content != null) { Spacer(Modifier.size(16.dp)); content() }
        }
        MainButton(main, enabled, quiet, onMain)
        LeaveButton(leave)
    }
}

@Composable
private fun LeaveButton(onClick: (() -> Unit)?) {
    if (onClick != null) TextButton(onClick, Modifier.fillMaxWidth().padding(bottom = 8.dp).heightIn(min = 48.dp).focusOutline(CircleShape)) { Text(Lang.s(R.string.first_open_anyway), textAlign = TextAlign.Center) }
}

/** A tablet. There the pages are larger, and the button follows the content: at the bottom it would be far away. */
@Composable
private fun roomy() = LocalConfiguration.current.run { minOf(screenWidthDp, screenHeightDp) >= 600 }

/** In the middle when there is room. The bar lies over it. Without [fill] only as high as the content. */
@Composable
private fun Scrolling(modifier: Modifier, fill: Boolean = true, content: @Composable ColumnScope.() -> Unit) = BoxWithConstraints(modifier.fillMaxWidth()) {
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxWidth().verticalScroll(scroll).heightIn(min = if (fill) maxHeight else 0.dp).padding(top = LocalBarHeight.current + 8.dp, bottom = 16.dp),
        Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally, content
    )
    if (scroll.canScrollForward && scroll.maxValue != Int.MAX_VALUE) HorizontalDivider(Modifier.align(Alignment.BottomCenter))
}

@Composable
private fun MainButton(text: String?, enabled: Boolean, quiet: Boolean, onClick: () -> Unit) {
    if (text == null) return
    val focus = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    LaunchedEffect(Unit) { if (GamepadBridge.physicalConnected()) input.requestInputMode(InputMode.Keyboard) } // shows the focus at once
    LaunchedEffect(input.inputMode, enabled) { runCatching { focus.requestFocus() } }
    Button(onClick, Modifier.padding(vertical = 12.dp).fillMaxWidth().heightIn(min = 56.dp).focusRequester(focus).focusOutline(CircleShape), enabled, colors = if (quiet) ButtonDefaults.filledTonalButtonColors() else ButtonDefaults.buttonColors()) {
        Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Badge(icon: ImageVector) = Box(Modifier.size(88.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
    Icon(icon, contentDescription = null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
}

/** [warn]: something that the person has to know. [below]: a button that belongs to it. */
@Composable
private fun Info(icon: ImageVector, title: String, text: String, warn: Boolean = false, below: (@Composable () -> Unit)? = null) {
    val colors = if (warn) statusColors().let { CardDefaults.cardColors(it.warn, it.onWarn) } else CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerLow)
    Card(Modifier.fillMaxWidth(), colors = colors) {
        Row(Modifier.padding(16.dp), Arrangement.spacedBy(16.dp)) {
            Icon(icon, contentDescription = null, Modifier.padding(top = 2.dp), tint = if (warn) statusColors().onWarn else MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Column(Modifier.semantics(mergeDescendants = true) { if (warn) liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(text, style = MaterialTheme.typography.bodyMedium, color = if (warn) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                below?.let { Spacer(Modifier.size(4.dp)); it() }
            }
        }
    }
}

/** The title and the globe are for a person who cannot read the present language. */
@Composable
private fun LanguagePage(phone: FirstPhone, onNext: () -> Unit) = Page(
    { Badge(Icons.Rounded.Language) }, Lang.s(R.string.settings_language_title), if (Lang.tag == "en") "" else Lang.s(R.string.first_language_note), Lang.s(R.string.first_next), onMain = onNext
) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 8.dp).selectableGroup()) {
            for (l in Lang.ALL.sortedBy { it.tag != Lang.ofPhone }) LanguageRow(
                AnnotatedString(l.name, SpanStyle(localeList = LocaleList(l.tag))), l.nameIn(Lang.dates).takeIf { !it.equals(l.name, true) }.orEmpty(),
                selected = l.tag == Lang.tag, Modifier.focusOutline().padding(horizontal = 8.dp)
            ) { phone.language(if (l.tag == Lang.ofPhone) "" else l.tag) } // the language of the phone: also when that changes later
        }
    }
}

@Composable
private fun WelcomePage(phone: FirstPhone, onNext: () -> Unit) {
    // Null: not known yet. The name can take a moment longer.
    val gpu by produceState<Pair<Boolean, String>?>(null) {
        withContext(Dispatchers.IO) {
            val mali = phone.mali()
            value = mali to ""
            if (mali) value = true to phone.gpu().takeIf { "Mali" in it || "Immortalis" in it }.orEmpty()
        }
    }
    Page({ AppLogo(88.dp) }, Lang.s(R.string.first_welcome_title), Lang.s(R.string.first_welcome_text), Lang.s(R.string.first_next), onMain = onNext) {
        val g = gpu
        if (g?.first == false) Info(Icons.Rounded.WarningAmber, Lang.s(R.string.first_gpu_none_title), Lang.s(R.string.first_gpu_none), warn = true)
        else Info(Icons.Rounded.Memory, Lang.s(R.string.first_gpu_title), if (g == null) Lang.s(R.string.first_gpu_looking) else if (g.second.isEmpty()) Lang.s(R.string.first_gpu_found) else Lang.s(R.string.first_gpu_name, g.second))
        Text(Lang.s(R.string.first_gpu_fits), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Starts with a button: it takes minutes and cannot be left, so the person first reads what it needs and chooses the moment. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SetupPage(first: FirstStart, phone: FirstPhone, logs: List<String>, onLeave: () -> Unit) {
    var checks by remember { mutableIntStateOf(0) }
    var space by remember { mutableStateOf<Space?>(null) }
    var showLog by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { checks++; onPauseOrDispose {} } // back from the settings of the storage
    LaunchedEffect(checks, first.running) { if (!first.running) space = withContext(Dispatchers.IO) { phone.space() } }
    val s = space
    val short = !first.running && s?.short == true
    val failed = first.failed
    val main = if (first.running) null else Lang.s(if (short) R.string.first_check_again else if (failed != null) R.string.common_try_again else R.string.first_setup_start)
    Page({ Badge(Icons.Rounded.Inventory2) }, Lang.s(R.string.first_setup_title), Lang.s(R.string.first_setup_text), main, s != null, leave = onLeave.takeIf { failed != null }, onMain = { if (short) checks++ else first.begin() }) {
        if (short) Info(Icons.Rounded.SdStorage, Lang.s(R.string.first_space_short_title), Lang.s(R.string.first_space_short_text, s!!.needText, s.freeText), warn = true) {
            OutlinedButton({ phone.openStorage() }, Modifier.heightIn(min = 48.dp).focusOutline(CircleShape), colors = ButtonDefaults.outlinedButtonColors(contentColor = statusColors().onWarn), border = BorderStroke(1.dp, statusColors().onWarn)) { Text(Lang.s(R.string.first_storage)) }
        } else if (failed != null) Info(Icons.Rounded.ErrorOutline, Lang.s(R.string.first_failed_title), failed() + "\n\n" + Lang.s(R.string.first_failed_text), warn = true) {
            OutlinedButton({ showLog = true }, Modifier.heightIn(min = 48.dp).focusOutline(CircleShape), colors = ButtonDefaults.outlinedButtonColors(contentColor = statusColors().onWarn), border = BorderStroke(1.dp, statusColors().onWarn)) { Text(Lang.s(R.string.first_log)) }
        }
        Card(Modifier.fillMaxWidth().then(if (first.running) Modifier.keepScreenOn() else Modifier), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(20.dp)) {
                val unpacking = first.running && first.unpacked < 1
                val preparing = first.running && !unpacking
                Step(1, Lang.s(R.string.first_step_unpack), unpacking, preparing, first.unpacked, first.part?.let { Lang.s(R.string.first_unpack_part, it) })
                val part by produceState(ContainerManager.part) { while (true) { value = ContainerManager.part; delay(500) } }
                Step(2, Lang.s(R.string.first_step_prepare), preparing, false, null, part?.text ?: Lang.s(R.string.first_prepare_copy))
                if (first.running) {
                    val seconds by produceState(0L) { while (true) { value = (System.nanoTime() - first.since) / 1_000_000_000; delay(1000) } }
                    Text(Lang.s(R.string.first_elapsed, duration(seconds, seconds = true)), Modifier.padding(start = 48.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        val small = MaterialTheme.typography.bodySmall
        val dim = MaterialTheme.colorScheme.onSurfaceVariant
        if (!first.running && !short && s != null) Text(Lang.s(R.string.first_space, s.needText, s.freeText), Modifier.fillMaxWidth().padding(horizontal = 16.dp), style = small, color = dim)
        Text(Lang.s(R.string.first_keep_open), Modifier.fillMaxWidth().padding(horizontal = 16.dp), style = small, color = dim)
    }
    if (showLog) FullScreenDialog({ showLog = false }) {
        GlassPage(bar = {
            TopAppBar(title = { Text(Lang.s(R.string.settings_log_title)) }, navigationIcon = { BackButton { showLog = false } }, colors = glassBarColors())
        }) { LogsScreen(logs) }
    }
}

/** In place of [SetupPage] when the pages are shown again. It does not even look at the storage, because that look deletes what a killed set-up has left. */
@Composable
private fun ReadyPage(onNext: () -> Unit) = Page({ Badge(Icons.Rounded.Inventory2) }, Lang.s(R.string.first_setup_title), Lang.s(R.string.first_setup_ready), Lang.s(R.string.first_next), onMain = onNext) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(20.dp)) {
            Step(1, Lang.s(R.string.first_step_unpack), false, true, null, null)
            Step(2, Lang.s(R.string.first_step_prepare), false, true, null, null)
        }
    }
}

/** [part]: 0 to 1, null when nobody knows how much is left. */
@Composable
private fun Step(number: Int, title: String, active: Boolean, done: Boolean, part: Float?, detail: String?) {
    val cs = MaterialTheme.colorScheme
    val finished = Lang.s(R.string.first_step_done)
    val spoken = Modifier.semantics(mergeDescendants = true) { // the percent as a part of the step, not as a stop of its own
        if (done) stateDescription = finished
        else if (active) progressBarRangeInfo = part?.let { ProgressBarRangeInfo(it, 0f..1f) } ?: ProgressBarRangeInfo.Indeterminate
    }
    Row(spoken.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
        val circle = if (done) Modifier.background(cs.primary, CircleShape) else if (active) Modifier.background(cs.primaryContainer, CircleShape) else Modifier.border(1.dp, cs.outline, CircleShape)
        Box(circle.size(32.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            if (done) Icon(Icons.Rounded.Check, contentDescription = null, Modifier.size(20.dp), tint = cs.onPrimary)
            else Text("$number", style = MaterialTheme.typography.labelLarge, color = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant)
        }
        Column(Modifier.weight(1f).heightIn(min = 32.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = if (active || done) cs.onSurface else cs.onSurfaceVariant)
                if (active && part != null) Text(Lang.s(R.string.unit_percent, (part * 100).toInt()), Modifier.padding(start = 8.dp).clearAndSetSemantics {}, style = MaterialTheme.typography.titleMedium, color = cs.primary)
            }
            if (active) {
                val bar = Modifier.fillMaxWidth().clearAndSetSemantics {}
                if (part != null) LinearProgressIndicator({ part }, bar) else LinearProgressIndicator(bar)
                detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant) }
            }
        }
    }
}

@Composable
private fun AccessPage(phone: FirstPhone, onNext: () -> Unit) {
    var files by remember { mutableStateOf(phone.files()) }
    var notes by remember { mutableStateOf(phone.notifications()) }
    fun read() { files = phone.files(); notes = phone.notifications() }
    LifecycleResumeEffect(Unit) { read(); onPauseOrDispose {} } // Android asks on a page of its own
    val activity = LocalActivity.current
    var asked by remember { mutableStateOf(false) } // whether Android had a reason to ask before the last tap
    fun mayAsk() = activity != null && StorageAccess.legacyPerms.any { activity.shouldShowRequestPermissionRationale(it) }
    val legacy = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (StorageAccess.refusedForGood(asked, mayAsk(), r)) phone.openAppDetails()
        read()
    }
    val all = files && notes != false
    Page(
        { Badge(Icons.Rounded.Tune) }, Lang.s(if (notes == null) R.string.first_access_title_one else R.string.first_access_title),
        Lang.s(if (notes == null) R.string.first_access_text_one else R.string.first_access_text), Lang.s(if (all) R.string.first_next else R.string.first_later), quiet = !all, onMain = onNext
    ) {
        Info(Icons.Rounded.Folder, Lang.s(R.string.first_files_title), Lang.s(R.string.first_files_text)) { Allow(files) { phone.askFiles { asked = mayAsk(); legacy.launch(StorageAccess.legacyPerms) }; read() } }
        notes?.let { on -> Info(Icons.Rounded.Notifications, Lang.s(R.string.first_notes_title), Lang.s(R.string.first_notes_text)) { Allow(on) { phone.askNotifications(); read() } } }
    }
}

@Composable
private fun Allow(allowed: Boolean, onAllow: () -> Unit) {
    if (allowed) StatusPill(Lang.s(R.string.first_allowed), Tone.Ok)
    else Button(onAllow, Modifier.width(IntrinsicSize.Max).heightIn(min = 48.dp).focusOutline(CircleShape)) { Text(Lang.s(R.string.common_allow)) }
}
