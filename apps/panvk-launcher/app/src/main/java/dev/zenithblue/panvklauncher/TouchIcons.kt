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
    private class I(val title: Int, val image: () -> ImageVector)
    private val all: Map<String, I> = with(Icons.Rounded) {
        linkedMapOf(
            "jump" to I(R.string.icon_jump) { KeyboardDoubleArrowUp }, "crouch" to I(R.string.icon_crouch) { KeyboardDoubleArrowDown },
            "run" to I(R.string.icon_run) { auto.DirectionsRun }, "walk" to I(R.string.icon_walk) { auto.DirectionsWalk }, "swim" to I(R.string.icon_swim) { Pool },
            "aim" to I(R.string.icon_aim) { GpsFixed }, "fire" to I(R.string.icon_fire) { LocalFireDepartment }, "reload" to I(R.string.icon_reload) { Refresh }, "swap" to I(R.string.icon_swap) { SwapHoriz },
            "melee" to I(R.string.icon_melee) { SportsMma }, "hammer" to I(R.string.icon_hammer) { Hardware }, "shield" to I(R.string.icon_shield) { Shield }, "magic" to I(R.string.icon_magic) { AutoFixHigh }, "flash" to I(R.string.icon_flash) { FlashOn },
            "light" to I(R.string.icon_light) { FlashlightOn }, "heart" to I(R.string.icon_heart) { Favorite }, "medkit" to I(R.string.icon_medkit) { MedicalServices }, "food" to I(R.string.icon_food) { Restaurant },
            "hand" to I(R.string.icon_hand) { PanTool }, "eye" to I(R.string.icon_eye) { Visibility }, "hide" to I(R.string.icon_hide) { VisibilityOff }, "search" to I(R.string.icon_search) { Search },
            "bag" to I(R.string.icon_bag) { Backpack }, "map" to I(R.string.icon_map) { Map }, "book" to I(R.string.icon_book) { auto.MenuBook }, "build" to I(R.string.icon_build) { Build }, "flag" to I(R.string.icon_flag) { Flag }, "star" to I(R.string.icon_star) { Star },
            "car" to I(R.string.icon_car) { DirectionsCar }, "bike" to I(R.string.icon_bike) { TwoWheeler }, "plane" to I(R.string.icon_plane) { Flight }, "speed" to I(R.string.icon_speed) { Speed },
            "up" to I(R.string.icon_up) { KeyboardArrowUp }, "down" to I(R.string.icon_down) { KeyboardArrowDown }, "left" to I(R.string.icon_left) { auto.KeyboardArrowLeft }, "right" to I(R.string.icon_right) { auto.KeyboardArrowRight },
            "add" to I(R.string.icon_add) { Add }, "remove" to I(R.string.icon_remove) { Remove }, "check" to I(R.string.icon_check) { Check }, "close" to I(R.string.icon_close) { Close },
            "mouse" to I(R.string.icon_mouse) { Mouse }, "mouse-left" to I(R.string.icon_mouse_left) { mouse("M11.2,4.7V10.4H8.2V8.5A3.8,3.8 0 0,1 11.2,4.7Z") }, "mouse-right" to I(R.string.icon_mouse_right) { mouse("M12.8,4.7V10.4H15.8V8.5A3.8,3.8 0 0,0 12.8,4.7Z") },
            "wheel-up" to I(R.string.icon_wheel_up) { mouse("M12,6.5L14.8,11H9.2Z") }, "wheel-down" to I(R.string.icon_wheel_down) { mouse("M12,11.5L9.2,7H14.8Z") }, "select" to I(R.string.icon_select) { FilterNone }, "start" to I(R.string.icon_start) { PlayArrow }, "keyboard" to I(R.string.icon_keyboard) { Keyboard }, "gamepad" to I(R.string.icon_gamepad) { SportsEsports },
            "menu" to I(R.string.icon_menu) { Menu }, "settings" to I(R.string.icon_settings) { Settings }, "home" to I(R.string.icon_home) { Home }, "exit" to I(R.string.icon_exit) { auto.Logout },
            "play" to I(R.string.icon_play) { PlayArrow }, "pause" to I(R.string.icon_pause) { Pause }, "save" to I(R.string.icon_save) { Save }, "lock" to I(R.string.icon_lock) { Lock },
            "chat" to I(R.string.icon_chat) { auto.Chat }, "mic" to I(R.string.icon_mic) { Mic }, "camera" to I(R.string.icon_camera) { PhotoCamera }
        )
    }

    val names: List<String> = all.keys.toList()
    fun vector(name: String): ImageVector? = all[name]?.image?.invoke()
    /** What a person sees; the name in the file stays. */
    fun title(name: String) = all[name]?.let { Lang.s(it.title) } ?: name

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
