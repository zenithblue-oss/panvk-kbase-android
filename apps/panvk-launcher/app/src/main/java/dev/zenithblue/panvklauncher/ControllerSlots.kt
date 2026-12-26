// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.hardware.input.InputManager
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Vibrator
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

const val PLAYERS = 4

/** A controller. [key]: its descriptor, the same after it was unplugged. [id]: of the connected device. The key of [TOUCH] decides its [name], also in a saved list; [stored] stays English. */
class Pad(val key: String, val stored: String, val id: Int = -1) {
    val name get() = if (key == "touch") Lang.s(R.string.menu_touch) else stored
}

val TOUCH = Pad("touch", "Touch controls")

/**
 * Which controller is which player; slot 0 is player 1. A controller stays in its slot while a game runs, also when it is
 * unplugged. Slots without a [fixed] controller fill up in the order the controllers connect.
 */
class SlotTable {
    /** Chosen by the user. */
    val fixed = arrayOfNulls<Pad>(PLAYERS)
    /** Keys of controllers that the user took out. */
    val off = LinkedHashSet<String>()
    val live = arrayOfNulls<Pad>(PLAYERS)
    private val auto = arrayOfNulls<Pad>(PLAYERS)
    /** Connected, but no player. */
    var waiting = emptyList<Pad>()
        private set
    private val slots = 0 until PLAYERS

    val custom get() = fixed.any { it != null } || off.isNotEmpty()

    private fun touch(s: Int) = fixed[s] === TOUCH || auto[s] === TOUCH

    /** Who plays in slot [s], connected or not. Without a slot of their own the touch controls are player 1. */
    fun owner(s: Int): Pad? = live[s] ?: fixed[s] ?: auto[s] ?: TOUCH.takeIf { s == 0 && slots.none(::touch) }

    /** [pads]: all connected ones, in the order they connected. [game]: nobody moves. */
    fun refresh(pads: List<Pad>, game: Boolean) {
        for (s in slots) {
            if (!game) auto[s] = null
            if (!game || pads.none { it.id == live[s]?.id }) live[s] = null
        }
        fun open(p: Pad) = p.key !in off && live.none { it?.id == p.id }
        // Those that have a slot first, so that a new one does not take it.
        for (p in pads.filter(::open)) slots.firstOrNull { live[it] == null && (fixed[it]?.key == p.key || auto[it]?.key == p.key) }?.let { live[it] = p }
        for (p in pads.filter(::open)) {
            // The only controller is player 1, whoever had that slot before.
            val s = if (live.all { it == null }) slots.firstOrNull { !touch(it) } else slots.firstOrNull { fixed[it] == null && auto[it] == null }
            if (s != null) { live[s] = p; auto[s] = p }
        }
        waiting = pads.filter { p -> live.none { it?.id == p.id } }
    }

    /** The slot of a connected controller, -1 if it has none, null if it is not known. */
    fun slotOf(id: Int): Int? = slots.firstOrNull { live[it]?.id == id } ?: if (waiting.any { it.id == id }) -1 else null

    /** The slot the touch controls play in: with two or more controllers the next free one, from the first [press] on. */
    fun touchSlot(press: Boolean = false): Int {
        slots.firstOrNull(::touch)?.let { return it }
        if (!press || live[0] == null || live.count { it != null } < 2) return 0
        val s = slots.firstOrNull { live[it] == null && fixed[it] == null && auto[it] == null } ?: return 0
        auto[s] = TOUCH
        return s
    }

    /** How many players the game has to see at least. */
    fun players() = (slots.lastOrNull { live[it] != null || touch(it) } ?: 0) + 1

    /** After a choice of the user the others stay where they are too. */
    private fun pin() { for (s in slots) live[s]?.let { fixed[s] = it } }

    /** [p] plays in slot [s] from now on; who was there gets the slot of [p]. Needs a [refresh], as [clear] and [reset] do. */
    fun put(s: Int, p: Pad) {
        pin()
        val from = slots.firstOrNull { if (p === TOUCH) owner(it) === TOUCH else live[it]?.id == p.id }
        if (from != null && from != s) return swap(s, from)
        off -= p.key
        fixed[s] = p; auto[s] = null
        live[s] = p.takeIf { it !== TOUCH }
    }

    fun swap(a: Int, b: Int) {
        pin()
        val x = owner(a); val y = owner(b)
        fixed[a] = y; fixed[b] = x
        live[a] = live[b].also { live[b] = live[a] }
        auto[a] = null; auto[b] = null
    }

    /** Takes out who is in slot [s]; a connected controller stays out until the user gives it a slot. */
    fun clear(s: Int) {
        pin()
        live[s]?.let { off += it.key }
        live[s] = null; fixed[s] = null; auto[s] = null
    }

    fun reset() {
        off.clear()
        live.fill(null); fixed.fill(null); auto.fill(null)
    }

    fun toJson(): JSONObject = JSONObject().put("off", JSONArray(off.toList()))
        .put("fixed", JSONArray(fixed.map { p -> p?.let { JSONObject().put("key", it.key).put("name", it.stored) } ?: JSONObject.NULL }))

    fun load(j: JSONObject) {
        reset()
        j.optJSONArray("off")?.let { a -> for (i in 0 until a.length()) off += a.optString(i) }
        j.optJSONArray("fixed")?.let { a ->
            for (s in slots) a.optJSONObject(s)?.let { fixed[s] = if (it.optString("key") == TOUCH.key) TOUCH else Pad(it.optString("key"), it.optString("name")) }
        }
    }
}

/** The players of all games: [SlotTable] with the controllers of this device, and the settings of each slot. */
object ControllerSlots {
    private val table = SlotTable()
    private val refs = Array(PLAYERS) { "" } // of the controller library, "": the config of the game
    private val configs = arrayOfNulls<ControllerConfig>(PLAYERS)
    private val vibrate = BooleanArray(PLAYERS) { true }
    private var app: Context? = null
    private var game = false

    /** Changes with every change of the slots. The functions for the settings read it, so that the page draws itself again. */
    private var rev by mutableStateOf(0)
    /** When a button of a controller (device id) was pressed last, while the launcher is in front. */
    val presses = mutableStateMapOf<Int, Long>()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    fun init(ctx: Context) {
        val c = ctx.applicationContext
        synchronized(this) {
            if (app != null) return
            app = c
            try {
                val j = JSONObject(prefs(c).getString("controller_slots", null) ?: "{}")
                table.load(j)
                for (s in 0 until PLAYERS) { refs[s] = j.optJSONArray("config")?.optString(s) ?: ""; vibrate[s] = j.optJSONArray("vibration")?.optBoolean(s, true) ?: true }
            } catch (_: org.json.JSONException) {}
            loadConfigs(c)
        }
        c.getSystemService(InputManager::class.java).registerInputDeviceListener(object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(id: Int) = refresh()
            override fun onInputDeviceRemoved(id: Int) = refresh()
            override fun onInputDeviceChanged(id: Int) = refresh()
        }, Handler(Looper.getMainLooper()))
        refresh()
    }

    private fun loadConfigs(ctx: Context) { for (s in 0 until PLAYERS) configs[s] = refs[s].ifEmpty { null }?.let { ControllerLibrary.load(ctx, it) } }

    fun reloadConfigs() = synchronized(this) { app?.let(::loadConfigs) }

    /** A game starts: from now on no controller moves by itself. */
    fun begin(ctx: Context) {
        init(ctx)
        synchronized(this) { game = false; loadConfigs(ctx) }
        refresh()
        synchronized(this) { game = true }
    }

    fun end() {
        synchronized(this) { game = false }
        refresh()
    }

    /** Some devices of a phone (fingerprint reader, keys) claim to be a gamepad: those have no button A and no stick. */
    private fun isPad(d: InputDevice) = !d.isVirtual &&
        (d.supportsSource(InputDevice.SOURCE_GAMEPAD) && d.hasKeys(KeyEvent.KEYCODE_BUTTON_A)[0] || d.getMotionRange(MotionEvent.AXIS_X, InputDevice.SOURCE_JOYSTICK) != null)

    private fun refresh() {
        val pads = InputDevice.getDeviceIds().sorted().mapNotNull { InputDevice.getDevice(it) }.filter(::isPad).map { Pad(it.descriptor, it.name, it.id) }
        synchronized(this) { table.refresh(pads, game) }
        rev++
        GamepadBridge.slotsChanged()
    }

    private fun change(edit: SlotTable.() -> Unit) {
        synchronized(this) { table.edit() }
        save(); refresh()
    }

    private fun save() {
        val j = synchronized(this) { table.toJson().put("config", JSONArray(refs.toList())).put("vibration", JSONArray(vibrate.toList())) }
        app?.let { prefs(it).edit().putString("controller_slots", j.toString()).apply() }
    }

    fun put(s: Int, p: Pad) = change { put(s, p) }
    fun swap(a: Int, b: Int) = change { swap(a, b) }
    fun clear(s: Int) = change { clear(s) }
    fun reset() = change { reset() }

    fun setConfig(s: Int, ref: String) {
        synchronized(this) { refs[s] = ref; app?.let(::loadConfigs) }
        save(); rev++
    }

    fun setVibration(s: Int, on: Boolean) {
        synchronized(this) { vibrate[s] = on }
        save(); rev++
    }

    // ---- for the game ----
    /** The slot of the device that sent an event, -1: it has none. Injected events (adb) and unknown devices play as player 1. */
    fun slotOf(id: Int): Int {
        synchronized(this) { table.slotOf(id) }?.let { return it }
        if (app == null || InputDevice.getDevice(id)?.let(::isPad) != true) return 0
        refresh() // its first event came before the news that it is connected
        return synchronized(this) { table.slotOf(id) } ?: 0
    }

    fun touchSlot(press: Boolean = false): Int = synchronized(this) { table.touchSlot(press) }
    fun players(): Int = synchronized(this) { table.players() }
    fun liveId(s: Int): Int? = synchronized(this) { table.live[s]?.id }
    fun config(s: Int): ControllerConfig = synchronized(this) { configs[s] } ?: ControllerInput.config
    val usesPad: Boolean get() = synchronized(this) { configs.any { it?.usesPad == true } }
    /** The user gave the touch controls a slot. */
    val touchFixed: Boolean get() = synchronized(this) { table.fixed.any { it === TOUCH } }

    /** What shakes for player [s]: the controller, or the phone for the touch controls. Null: nothing, or switched off. */
    fun vibrator(s: Int, always: Boolean = false): Vibrator? {
        val (id, touch) = synchronized(this) {
            if (!vibrate[s] && !always) return null
            table.live[s]?.id to (table.touchSlot() == s)
        }
        val v = if (id != null) @Suppress("DEPRECATION") InputDevice.getDevice(id)?.vibrator
            else if (touch) app?.getSystemService(Vibrator::class.java) else null
        return v?.takeIf { it.hasVibrator() }
    }

    // ---- for the settings ----
    class Slot(val owner: Pad?, val connected: Boolean, val config: String, val vibration: Boolean)

    private inline fun <T> read(get: SlotTable.() -> T): T { rev; return synchronized(this) { table.get() } }

    fun slot(s: Int): Slot = read { owner(s).let { Slot(it, it === TOUCH || live[s] != null, refs[s], vibrate[s]) } }
    fun waiting(): List<Pad> = read { waiting }
    fun connected(): List<Pad> = read { live.filterNotNull() + waiting }
    val custom: Boolean get() = read { custom }

    fun pressed(e: KeyEvent) {
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 && synchronized(this) { table.slotOf(e.deviceId) } != null) presses[e.deviceId] = e.eventTime
    }

    /** "USB, 80%", as far as Android knows it. */
    fun about(id: Int): String {
        val d = InputDevice.getDevice(id) ?: return ""
        val usb = app?.getSystemService(UsbManager::class.java)?.deviceList?.values.orEmpty().count { it.vendorId == d.vendorId && it.productId == d.productId }
        val same = InputDevice.getDeviceIds().count { i -> InputDevice.getDevice(i)?.let { isPad(it) && it.vendorId == d.vendorId && it.productId == d.productId } == true }
        val link = when {
            Build.VERSION.SDK_INT >= 29 && !d.isExternal -> Lang.s(R.string.players_built_in)
            d.vendorId == 0 -> null
            usb >= same -> "USB"
            usb == 0 -> "Bluetooth"
            else -> null // the same model by USB and by Bluetooth: Android does not tell which one this is
        }
        val battery = if (Build.VERSION.SDK_INT >= 31) d.batteryState.takeIf { it.isPresent && it.capacity >= 0 }?.let { Lang.s(R.string.unit_percent, (it.capacity * 100).toInt()) } else null
        return Lang.line(listOfNotNull(link, battery), Lang.s(R.string.common_comma))
    }
}
