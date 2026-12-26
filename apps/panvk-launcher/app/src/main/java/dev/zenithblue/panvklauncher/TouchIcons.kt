// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.graphics.Path
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.unit.dp

/** Icons a touch control can show, by the name saved in the layout file. Drawn on the overlay as plain paths. */
object TouchIcons {
    const val VIEWPORT = 24f // all Material icons

    /** A mouse outline with [mark] on it: Material has no icon for a single button or a wheel step. */
    private fun mouse(mark: String) = ImageVector.Builder("mouse", 24.dp, 24.dp, VIEWPORT, VIEWPORT).addPath(
        PathParser().parsePathString("M12,2A6.5,6.5 0 0,0 5.5,8.5V15.5A6.5,6.5 0 0,0 18.5,15.5V8.5A6.5,6.5 0 0,0 12,2Z" +
            "M12,3.5A5,5 0 0,1 17,8.5V15.5A5,5 0 0,1 7,15.5V8.5A5,5 0 0,1 12,3.5Z$mark").toNodes(),
        PathFillType.EvenOdd, fill = SolidColor(Color.Black)
    ).build()

    private val auto = Icons.AutoMirrored.Rounded
    private val all: Map<String, () -> ImageVector> = with(Icons.Rounded) {
        linkedMapOf(
            "jump" to { KeyboardDoubleArrowUp }, "crouch" to { KeyboardDoubleArrowDown },
            "run" to { auto.DirectionsRun }, "walk" to { auto.DirectionsWalk }, "swim" to { Pool },
            "aim" to { GpsFixed }, "fire" to { LocalFireDepartment }, "reload" to { Refresh }, "swap" to { SwapHoriz },
            "melee" to { SportsMma }, "hammer" to { Hardware }, "shield" to { Shield }, "magic" to { AutoFixHigh }, "flash" to { FlashOn },
            "light" to { FlashlightOn }, "heart" to { Favorite }, "medkit" to { MedicalServices }, "food" to { Restaurant },
            "hand" to { PanTool }, "eye" to { Visibility }, "hide" to { VisibilityOff }, "search" to { Search },
            "bag" to { Backpack }, "map" to { Map }, "book" to { auto.MenuBook }, "build" to { Build }, "flag" to { Flag }, "star" to { Star },
            "car" to { DirectionsCar }, "bike" to { TwoWheeler }, "plane" to { Flight }, "speed" to { Speed },
            "up" to { KeyboardArrowUp }, "down" to { KeyboardArrowDown }, "left" to { auto.KeyboardArrowLeft }, "right" to { auto.KeyboardArrowRight },
            "add" to { Add }, "remove" to { Remove }, "check" to { Check }, "close" to { Close },
            "mouse" to { Mouse }, "mouse-left" to { mouse("M11.2,4.7V10.4H8.2V8.5A3.8,3.8 0 0,1 11.2,4.7Z") }, "mouse-right" to { mouse("M12.8,4.7V10.4H15.8V8.5A3.8,3.8 0 0,0 12.8,4.7Z") },
            "wheel-up" to { mouse("M12,6.5L14.8,11H9.2Z") }, "wheel-down" to { mouse("M12,11.5L9.2,7H14.8Z") }, "select" to { FilterNone }, "start" to { PlayArrow }, "keyboard" to { Keyboard }, "gamepad" to { SportsEsports },
            "menu" to { Menu }, "settings" to { Settings }, "home" to { Home }, "exit" to { auto.Logout },
            "play" to { PlayArrow }, "pause" to { Pause }, "save" to { Save }, "lock" to { Lock },
            "chat" to { auto.Chat }, "mic" to { Mic }, "camera" to { PhotoCamera }
        )
    }

    val names: List<String> = all.keys.toList()
    fun vector(name: String): ImageVector? = all[name]?.invoke()

    private val paths = HashMap<String, Path?>()

    /** The icon as an Android path in a [VIEWPORT] square, or null for an unknown name. UI thread. */
    fun path(name: String): Path? = paths.getOrPut(name) { vector(name)?.let { v -> Path().also { add(it, v.root) } } }

    private fun add(out: Path, g: VectorGroup) {
        for (n in g) when (n) {
            is VectorGroup -> add(out, n) // Material icons have no group transforms
            is VectorPath -> {
                val p = PathParser().addPathNodes(n.pathData).toPath().asAndroidPath()
                if (n.pathFillType == PathFillType.EvenOdd) out.fillType = Path.FillType.EVEN_ODD
                out.addPath(p)
            }
        }
    }
}
