// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

private const val FPS_MAX = 120

/** The right end of the slider: no limit. Far enough behind [FPS_MAX] for a finger and for both words. */
private const val FPS_OFF = 140f

private val FPS_MARKS = listOf(30, 60, FPS_MAX, 0)

/** Where a limit is on the slider, 0 = off. A stored one above [FPS_MAX] is there too. */
internal fun fpsPlace(fps: Int) = if (fps == 0) FPS_OFF else fps.coerceIn(1, FPS_MAX).toFloat()

/** The limit at a place of the slider, 0 = off. */
internal fun fpsAt(place: Float) = if (place > (FPS_MAX + FPS_OFF) / 2) 0 else place.roundToInt().coerceIn(1, FPS_MAX)

/** What a finger gets that lets go at [fps]: 30 and 60 are easy to hit. */
internal fun fpsSnap(fps: Int) = listOf(30, 60).firstOrNull { abs(it - fps) <= 2 } ?: fps

/** A key moves the limit [by] this much. Off comes after [FPS_MAX]. */
internal fun fpsStep(fps: Int, by: Int) = ((if (fps == 0) FPS_MAX + 1 else fps.coerceAtMost(FPS_MAX)) + by).let { if (it > FPS_MAX) 0 else it.coerceAtLeast(1) }

/** [Slider] with a lower thumb, so that a row of the menu and the numbers below it have room. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LowSlider(value: Float, onChange: (Float) -> Unit, range: ClosedFloatingPointRange<Float>, modifier: Modifier = Modifier, onDone: (() -> Unit)? = null) {
    val touch = remember { MutableInteractionSource() }
    Slider(
        value, onChange, modifier, onValueChangeFinished = onDone, valueRange = range, interactionSource = touch,
        thumb = { SliderDefaults.Thumb(touch, thumbSize = DpSize(THUMB, 28.dp)) }
    )
}

private val THUMB = 4.dp

/**
 * The FPS limit from 1 to 120, 0 = off, on the page of a game and in the in-game menu. [onValue] comes when the finger or the key
 * lets go: the game must not stutter meanwhile. Left and right move by 1, held by 5. [modifier]: of the slider with its numbers.
 * [header] shows the text it gets, with the name.
 */
@Composable
internal fun FpsSlider(value: Int, onValue: (Int) -> Unit, modifier: Modifier = Modifier, header: @Composable (String) -> Unit) = Column {
    var moving by remember { mutableStateOf<Float?>(null) }
    fun now() = moving?.let(::fpsAt) ?: value
    val text = if (now() == 0) Lang.s(R.string.common_off) else "${now()}"
    val way = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1 // the slider turns around, the keys must follow it
    header(text)
    Box(modifier) {
        LowSlider(
            moving ?: fpsPlace(value), { moving = it }, 1f..FPS_OFF,
            Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
                val by = when (e.key) { Key.DirectionLeft -> -way; Key.DirectionRight -> way; else -> return@onPreviewKeyEvent false }
                if (e.type == KeyEventType.KeyDown) moving = fpsPlace(fpsStep(now(), if (e.nativeKeyEvent.repeatCount > 0) 5 * by else by))
                else if (moving != null) { onValue(now()); moving = null }
                true
            }.semantics { contentDescription = Lang.s(R.string.fps_limit); stateDescription = if (now() == 0) text else Lang.s(R.string.fps_value, now()) },
            onDone = { if (moving != null) { onValue(fpsSnap(now())); moving = null } }
        )
        FpsMarks(Modifier.padding(top = 34.dp))
    }
}

/** A line and a number under the track at each of [FPS_MARKS]. */
@Composable
private fun FpsMarks(modifier: Modifier) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    // The middle of the thumb cannot reach the edge.
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    fun x(fps: Int, width: Float, thumb: Float) = thumb / 2 + (fpsPlace(fps) - 1) / (FPS_OFF - 1) * (width - thumb)
    Layout(
        { FPS_MARKS.forEach { Text(if (it == 0) Lang.s(R.string.common_off) else "$it", style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1) } },
        modifier.fillMaxWidth().clearAndSetSemantics {}.drawBehind {
            FPS_MARKS.forEach { val at = x(it, size.width, THUMB.toPx()).let { x -> if (rtl) size.width - x else x }; drawLine(color, Offset(at, 0f), Offset(at, 4.dp.toPx()), 1.5.dp.toPx()) }
        }
    ) { texts, constraints ->
        val placed = texts.map { it.measure(Constraints()) }
        val width = constraints.maxWidth
        layout(width, 4.dp.roundToPx() + placed.maxOf { it.height }) {
            var end = width
            for (i in placed.indices.reversed()) { // from the end: a long word for "Off" pushes the 120 aside
                val left = (x(FPS_MARKS[i], width.toFloat(), THUMB.toPx()) - placed[i].width / 2f).roundToInt().coerceAtMost(end - placed[i].width).coerceAtLeast(0)
                placed[i].placeRelative(left, 4.dp.roundToPx())
                end = left - 6.dp.roundToPx()
            }
        }
    }
}

/** [FpsSlider] for a page of settings. */
@Composable
fun FpsLimitField(value: Int, onValue: (Int) -> Unit) = FpsSlider(value, onValue) {
    Row { Text(Lang.s(R.string.fps_limit), Modifier.weight(1f)); Text(it, style = MaterialTheme.typography.labelLarge) }
}
