// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import java.util.function.Consumer

/** The height of the bar that lies over the content of a [GlassPage]. A list has it as space above its first item. */
val LocalBarHeight = compositionLocalOf { 0.dp }

/** Tint over the blurred content: text on it keeps a contrast of 4.5:1 above white and above black content (GlassPageTest). */
internal const val GLASS_TINT = 0.75f
private val BLUR = Build.VERSION.SDK_INT >= 31
/** The blur is drawn at a quarter of the size: much cheaper, and not visible after a blur. */
private const val SMALL = 4f
/** Radius of the blur, in the bar and behind a window. */
private val RADIUS = 24.dp

/** Page whose content scrolls below its top bar, which shows it blurred. Before Android 12, which cannot blur, the bar is nearly opaque. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GlassPage(bar: @Composable ColumnScope.() -> Unit, fab: @Composable () -> Unit = {}, content: @Composable BoxScope.() -> Unit) {
    val surface = MaterialTheme.colorScheme.surface
    val line = MaterialTheme.colorScheme.outlineVariant
    val page = rememberGraphicsLayer()
    val blurred = rememberGraphicsLayer()
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    Scaffold(
        topBar = {
            Column(
                Modifier.fillMaxWidth().pointerInput(Unit) {} // no touch goes through to the content
                    .drawBehind {
                        if (BLUR) {
                            val radius = RADIUS.toPx()
                            blurred.renderEffect = BlurEffect(radius / SMALL, radius / SMALL, TileMode.Clamp)
                            // Higher than the bar, so that its lower edge also gets the colors from below it.
                            blurred.record(size = IntSize((size.width / SMALL).toInt() + 1, ((size.height + 2 * radius) / SMALL).toInt())) {
                                scale(1 / SMALL, Offset.Zero) { drawLayer(page) }
                            }
                            clipRect { scale(SMALL, Offset.Zero) { drawLayer(blurred) } }
                        }
                        drawRect(surface, alpha = if (BLUR) GLASS_TINT else 0.97f)
                        drawRect(line, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx()))
                    }
                    .windowInsetsPadding(insets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
                content = bar
            )
        },
        floatingActionButton = fab, containerColor = surface, contentWindowInsets = insets
    ) { inner ->
        val top = inner.calculateTopPadding()
        var height by remember { mutableIntStateOf(0) }
        val covered = with(LocalDensity.current) { top.toPx() }
        val base = LocalBringIntoViewSpec.current
        // Without this, an item that gets the focus from a keyboard or a gamepad can stop below the bar.
        val spec = remember(base, covered) {
            object : BringIntoViewSpec {
                override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) =
                    if (containerSize.toInt() != height) base.calculateScrollDistance(offset, size, containerSize) // a row or a dialog on the page
                    else base.calculateScrollDistance(offset - covered, size, containerSize - covered)
            }
        }
        Box(
            Modifier.fillMaxSize().drawWithContent {
                if (!BLUR) return@drawWithContent drawContent()
                page.record { drawRect(surface); this@drawWithContent.drawContent() }
                drawLayer(page)
            }.padding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom).asPaddingValues())
                .consumeWindowInsets(inner).imePadding().onSizeChanged { height = it.height }
        ) {
            CompositionLocalProvider(LocalBarHeight provides top, LocalBringIntoViewSpec provides spec) { content() }
        }
    }
}

/** The page goes behind the bars of the system, whose icons fit the theme. */
@Composable
fun ComponentActivity.EdgeToEdge() {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    DisposableEffect(dark) {
        val bars = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0x66000000)
        enableEdgeToEdge(bars, bars)
        onDispose {}
    }
}

/** For a top bar on the glass of a [GlassPage]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun glassBarColors() = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent)

/** Tint of a [GlassWindow]: without blur, the background must hide more. */
internal fun windowTint(blur: Boolean) = if (blur) GLASS_TINT else 0.92f

/** Whether the system blurs behind windows now: not on every phone, and not while the battery saver is on. */
@Composable
private fun windowBlur(): Boolean {
    if (!BLUR) return false
    val wm = LocalContext.current.getSystemService(WindowManager::class.java)
    return produceState(wm.isCrossWindowBlurEnabled) {
        val listener = Consumer<Boolean> { value = it }
        wm.addCrossWindowBlurEnabledListener(listener)
        awaitDispose { wm.removeCrossWindowBlurEnabledListener(listener) }
    }.value
}

/**
 * Called in a dialog: its window gets the glass of a [GlassPage] as background, with round corners. The system draws the blur, so
 * it also works over a game. The window must be as large as the panel, and the theme of its context translucent.
 */
@Composable
fun GlassWindow(corner: Dp) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    val density = LocalDensity.current
    val blur = windowBlur()
    val color = MaterialTheme.colorScheme.surface.copy(alpha = windowTint(blur)).toArgb()
    DisposableEffect(window, blur, color, corner) {
        with(density) {
            window.setBackgroundDrawable(GradientDrawable().apply { setColor(color); cornerRadius = corner.toPx() })
            if (BLUR) window.setBackgroundBlurRadius(if (blur) RADIUS.roundToPx() else 0)
        }
        onDispose {}
    }
}

/** Dialog that fills the screen, also behind the bars of the system. */
@Composable
fun FullScreenDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) =
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        val surface = MaterialTheme.colorScheme.surface
        SideEffect {
            window?.let { WindowCompat.getInsetsController(it, it.decorView) }?.run {
                isAppearanceLightStatusBars = surface.luminance() > 0.5f
                isAppearanceLightNavigationBars = isAppearanceLightStatusBars
            }
        }
        Surface(Modifier.fillMaxSize(), color = surface, content = content)
    }
