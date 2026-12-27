// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.Window
import android.view.WindowManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.function.Consumer
import kotlin.coroutines.resume

/** What is behind a [GlassWindow]: the live blur of the system, one blurred picture of the game, or only a dark background. */
internal enum class Glass { SYSTEM, PICTURE, DARK }

/** [supported]: the phone can blur behind windows. [on]: Android has it on. [picture]: there is one, see [glassPicture]. [less]: [UiPrefs.lessMemory]. */
internal fun glassWay(supported: Boolean, on: Boolean, picture: Boolean, less: Boolean) = when {
    less -> Glass.DARK
    supported && on -> Glass.SYSTEM
    picture -> Glass.PICTURE
    else -> Glass.DARK
}

/** Less than [GLASS_TINT], because the game is dimmed too, see [DIM]. Without blur, the background must hide more, as in [GlassPage]. */
internal fun windowTint(way: Glass) = if (way == Glass.DARK) 0.97f else 0.68f

/** Asked too, because some tablets (Lenovo TB336FU) say that window blur is on, but their SurfaceFlinger cannot draw it. */
@delegate:SuppressLint("PrivateApi")
private val blurSupported by lazy {
    Build.VERSION.SDK_INT >= 31 && runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "ro.surface_flinger.supports_background_blur")
    }.getOrNull() in listOf("1", "true")
}

private fun windowManager(c: Context) = c.getSystemService(WindowManager::class.java)

/** Whether the system blurs behind windows now: not on every phone, and not while the battery saver is on. */
internal fun systemBlurs(c: Context) = blurSupported && Build.VERSION.SDK_INT >= 31 && windowManager(c).isCrossWindowBlurEnabled

/** The game when the menu opened, from [glassPicture]; for phones that cannot blur behind windows. */
val LocalGlassPicture = compositionLocalOf<Bitmap?> { null }

/** For [LocalGlassPicture]. Null: the system blurs, nothing is to be blurred, or no picture came. */
internal suspend fun glassFor(c: Context, v: SurfaceView): Bitmap? = if (UiPrefs.lessMemory(c) || systemBlurs(c)) null else glassPicture(v)

/** The picture is this much smaller than the screen. */
private const val SMALL = 8

/** One small, blurred and dimmed picture of what [v] shows. Null: no picture came. */
suspend fun glassPicture(v: SurfaceView): Bitmap? {
    if (v.width < SMALL || v.height < SMALL) return null
    val b = Bitmap.createBitmap(v.width / SMALL, v.height / SMALL, Bitmap.Config.ARGB_8888)
    val ok = suspendCancellableCoroutine { c ->
        try { PixelCopy.request(v, b, { c.resume(it == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper())) }
        catch (_: IllegalArgumentException) { c.resume(false) } // the surface is gone
    }
    if (!ok) return null
    return withContext(Dispatchers.Default) {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        // Three box blurs look like the blur of the system with its radius.
        val r = (GLASS_RADIUS.value * v.resources.displayMetrics.density / SMALL / 2).toInt().coerceAtLeast(1)
        repeat(3) { boxBlur(px, b.width, b.height, r) }
        b.setPixels(px, 0, b.width, 0, 0, b.width, b.height)
        Canvas(b).drawColor((DIM * 255).toInt() shl 24) // the dim of the window is behind this picture
        b
    }
}

/** Dim of the game behind the menu. */
internal const val DIM = 0.2f

/** Each pixel becomes the mean of the pixels up to [r] away, first along the rows, then along the columns. The result is opaque. */
internal fun boxBlur(px: IntArray, w: Int, h: Int, r: Int) {
    fun line(start: Int, step: Int, n: Int) {
        val src = IntArray(n) { px[start + it * step] }
        var red = 0; var green = 0; var blue = 0
        fun add(i: Int, sign: Int) {
            val p = src[i.coerceIn(0, n - 1)]
            red += sign * (p shr 16 and 255); green += sign * (p shr 8 and 255); blue += sign * (p and 255)
        }
        for (i in -r..r) add(i, 1)
        val m = 2 * r + 1
        for (i in 0 until n) {
            px[start + i * step] = 0xFF000000.toInt() or (red / m shl 16) or (green / m shl 8) or (blue / m)
            add(i + r + 1, 1); add(i - r, -1)
        }
    }
    for (y in 0 until h) line(y * w, 1, w)
    for (x in 0 until w) line(x, w, h)
}

/** The part of [picture], which covers the screen, that is behind [window]. */
private class PictureGlass(private val window: Window, picture: Bitmap, private val corner: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
    private val at = IntArray(2)
    private val matrix = Matrix()

    override fun draw(canvas: Canvas) {
        window.decorView.getLocationOnScreen(at)
        matrix.setScale(SMALL.toFloat(), SMALL.toFloat())
        matrix.postTranslate(-at[0].toFloat(), -at[1].toFloat())
        paint.shader.setLocalMatrix(matrix)
        canvas.drawRoundRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(), corner, corner, paint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * Called in a dialog: its window gets the glass of a [GlassPage] as background, with round corners. The system draws the blur, so
 * it also works over a game; else [LocalGlassPicture] takes its place. The window must be as large as the panel, and the theme of
 * its context translucent.
 */
@Composable
fun GlassWindow(corner: Dp) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val picture = LocalGlassPicture.current
    val on by produceState(systemBlurs(ctx)) {
        if (Build.VERSION.SDK_INT < 31) return@produceState
        val listener = Consumer<Boolean> { value = it }
        windowManager(ctx).addCrossWindowBlurEnabledListener(listener)
        awaitDispose { windowManager(ctx).removeCrossWindowBlurEnabledListener(listener) }
    }
    val way = glassWay(blurSupported, on, picture != null, UiPrefs.lessMemory(ctx))
    val color = MaterialTheme.colorScheme.surface.copy(alpha = windowTint(way)).toArgb()
    DisposableEffect(window, way, picture, color, corner) {
        with(density) {
            val tint = GradientDrawable().apply { setColor(color); cornerRadius = corner.toPx() }
            window.setBackgroundDrawable(if (way == Glass.PICTURE) LayerDrawable(arrayOf(PictureGlass(window, picture!!, corner.toPx()), tint)) else tint)
            if (Build.VERSION.SDK_INT >= 31) window.setBackgroundBlurRadius(if (way == Glass.SYSTEM) GLASS_RADIUS.roundToPx() else 0)
        }
        onDispose {}
    }
}
