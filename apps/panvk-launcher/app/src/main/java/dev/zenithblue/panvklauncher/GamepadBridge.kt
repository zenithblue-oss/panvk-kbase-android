// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.media.AudioAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.abs
import kotlin.math.max

/**
 * Android gamepad state -> shared file -> libpadshim.so (LD_PRELOAD in Wine) -> up to four SDL virtual
 * Xbox 360 pads -> winebus -> XInput. Which device is which player: [ControllerSlots].
 * The file has 64 bytes per player. Layout (little endian) must match cpp/padshim.c:
 *  0 u32 seq | 4 u32 connected | 8 i16 lx,ly,rx,ry (down/right positive) | 16 i16 lt,rt (0..32767)
 * 20 u16 buttons (bit = BTN_*) | 22 u8 hat (HAT_*) | 24 u16 rumble_low | 26 u16 rumble_high | 28 u32 rumble_seq
 * Env for the Wine launch: [env]. The shim polls every 4 ms, no JNI.
 */
object GamepadBridge {
    const val BTN_A = 0; const val BTN_B = 1; const val BTN_X = 2; const val BTN_Y = 3
    const val BTN_BACK = 4; const val BTN_GUIDE = 5; const val BTN_START = 6
    const val BTN_LSTICK = 7; const val BTN_RSTICK = 8; const val BTN_LB = 9; const val BTN_RB = 10
    const val HAT_UP = 1; const val HAT_RIGHT = 2; const val HAT_DOWN = 4; const val HAT_LEFT = 8
    /** Mapping ids by BTN_* bit, and by HAT_* bit. */
    val BTN_IDS = listOf("A", "B", "X", "Y", "BACK", "GUIDE", "START", "L3", "R3", "LB", "RB")
    val HAT_IDS = listOf(HAT_UP to "DPAD_UP", HAT_DOWN to "DPAD_DOWN", HAT_LEFT to "DPAD_LEFT", HAT_RIGHT to "DPAD_RIGHT")
    private const val DEADZONE = 0.1f
    private const val BLOCK = 64

    private val lock = Any()
    private var buf: ByteBuffer? = null
    private var active = false
    /** Virtual pads the game has. Only grows: if one went away, Wine would give its number to the next one that comes. */
    private var joined = 1

    /** What the hardware pad of a player holds. [id]: its device. */
    private class Held(val id: Int?) {
        var btn = 0; var keyHat = 0; var axisHat = 0
        var stick = FloatArray(4); var ltAxis = 0f; var rtAxis = 0f
        var ltKey = false; var rtKey = false
    }
    private var held = Array(PLAYERS) { Held(null) }
    private var lastKeyPad: Held? = null
    private var virt = PadState.REST // the touch controls

    private fun map(ctx: Context): File {
        val f = File(File(ctx.filesDir, "gamepad_shm").apply { mkdirs() }, "gamepad.mem")
        synchronized(lock) {
            if (buf == null) {
                RandomAccessFile(f, "rw").use { raf ->
                    raf.setLength(PLAYERS * BLOCK.toLong())
                    raf.write(ByteArray(PLAYERS * BLOCK)) // zeroed (also resets seq/connected from a previous run)
                    buf = raf.channel.map(FileChannel.MapMode.READ_WRITE, 0, PLAYERS * BLOCK.toLong()).order(ByteOrder.LITTLE_ENDIAN)
                }
            }
        }
        return f
    }

    /** Env vars to add to the Wine process environment; empty if libpadshim.so is not installed. */
    fun env(ctx: Context): Map<String, String> {
        padLoaded = false
        if (!ControllerInput.padNeeded) return emptyMap() // all keys/mouse: no virtual XInput pad for the game to see
        val so = File(ctx.applicationInfo.nativeLibraryDir, "libpadshim.so")
        if (!so.exists()) return emptyMap()
        padLoaded = true
        return mapOf("LD_PRELOAD" to so.path, "PANVK_PAD_SHM" to map(ctx).path)
    }

    /** libpadshim was preloaded into the running game: gamepad bindings can change live. */
    @Volatile var padLoaded = false
        private set

    fun start(ctx: Context) {
        ControllerSlots.begin(ctx)
        if (ControllerInput.padNeeded) map(ctx)
        for (p in 0 until PLAYERS) lastRumble[p] = rumbleSeq(p)
        synchronized(lock) {
            buf?.let { for (p in 0 until PLAYERS) it.putInt(p * BLOCK + 4, 0) } // players of the last game
            joined = 1; active = true; flush()
        }
    }

    fun stop() {
        synchronized(lock) { active = false; clearInput() }
        ControllerSlots.end()
    }

    /** Release every held input (keys, mouse, pad), e.g. while the in-game menu has focus. */
    fun clearInput() = synchronized(lock) {
        held = Array(PLAYERS) { Held(ControllerSlots.liveId(it)) }
        virt = PadState.REST
        flush()
    }

    /** Controllers came, went or changed places: lets go of what the ones that left a slot held. */
    fun slotsChanged() = synchronized(lock) {
        for (p in 0 until PLAYERS) {
            val id = ControllerSlots.liveId(p)
            if (held[p].id != id) { held[p] = Held(id); shaking[p]?.cancel(); shaking[p] = null }
        }
        flush()
    }

    /** Held buttons (BTN_* bits) of the hardware pad that sent the last key. */
    fun physicalButtons(): Int = synchronized(lock) { lastKeyPad?.btn ?: 0 }

    fun physicalConnected(): Boolean = physicalName() != null

    /** Name of the first attached hardware pad, or null. */
    fun physicalName(): String? = ControllerSlots.connected().firstOrNull()?.name

    /** Low 16 bits = low-frequency rumble, high 16 = high-frequency (0..65535), as requested by Wine. */
    private fun rumble(player: Int): Int = synchronized(lock) { buf?.getInt(player * BLOCK + 24) ?: 0 }
    private fun rumbleSeq(player: Int): Int = synchronized(lock) { buf?.getInt(player * BLOCK + 28) ?: 0 }

    private val shaking = arrayOfNulls<Vibrator>(PLAYERS)
    private val lastRumble = IntArray(PLAYERS)
    /** Game rumble shakes the controllers, or the phone: true while the game screen is in front and the setting is on. */
    @Volatile var rumbleOn = false
        set(v) { field = v; if (!v) shaking.forEach { it?.cancel() } }

    /** Called from the pad ticker: passes new rumble requests on to the pad of the player, or to the phone for the touch controls. */
    fun pollRumble() = repeat(PLAYERS) { player ->
        val seq = rumbleSeq(player)
        if (seq == lastRumble[player]) return@repeat
        lastRumble[player] = seq
        if (!rumbleOn) return@repeat
        val v = ControllerSlots.vibrator(player) ?: return@repeat
        shaking[player] = v
        val r = rumble(player)
        // shortcut: one strength for both motors, use CombinedVibration (Android 12) if the difference matters.
        val amp = max(r and 0xFFFF, r ushr 16) / 257 // 0..65535 to 0..255
        // A motor without amplitude control would run at full power for the faintest rumble.
        if (amp < (if (v.hasAmplitudeControl()) 1 else 64)) return@repeat v.cancel()
        // shortcut: a rumble the game holds longer than 60 s stops, repeat the effect if a game needs more.
        v.vibrate(VibrationEffect.createOneShot(60_000, amp), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).build())
        if (!rumbleOn) v.cancel() // switched off on the UI thread meanwhile
    }

    // ---- physical input ----
    private fun isPad(src: Int) = (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
        (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK

    fun onKeyEvent(e: KeyEvent): Boolean {
        if (!isPad(e.source)) return false
        val down = e.action == KeyEvent.ACTION_DOWN
        if (!down && e.action != KeyEvent.ACTION_UP) return false
        val btn = when (e.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> BTN_A
            KeyEvent.KEYCODE_BUTTON_B -> BTN_B
            KeyEvent.KEYCODE_BUTTON_X -> BTN_X
            KeyEvent.KEYCODE_BUTTON_Y -> BTN_Y
            KeyEvent.KEYCODE_BUTTON_L1 -> BTN_LB
            KeyEvent.KEYCODE_BUTTON_R1 -> BTN_RB
            KeyEvent.KEYCODE_BUTTON_THUMBL -> BTN_LSTICK
            KeyEvent.KEYCODE_BUTTON_THUMBR -> BTN_RSTICK
            KeyEvent.KEYCODE_BUTTON_START -> BTN_START
            KeyEvent.KEYCODE_BUTTON_SELECT -> BTN_BACK
            KeyEvent.KEYCODE_BUTTON_MODE -> BTN_GUIDE
            else -> -1
        }
        val hat = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> HAT_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> HAT_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> HAT_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> HAT_RIGHT
            else -> 0
        }
        val slot = ControllerSlots.slotOf(e.deviceId)
        synchronized(lock) {
            val h = held.getOrNull(slot) ?: Held(null) // no player: what it sends goes nowhere
            lastKeyPad = h
            when {
                btn >= 0 -> h.btn = if (down) h.btn or (1 shl btn) else h.btn and (1 shl btn).inv()
                hat != 0 -> h.keyHat = if (down) h.keyHat or hat else h.keyHat and hat.inv()
                e.keyCode == KeyEvent.KEYCODE_BUTTON_L2 -> h.ltKey = down
                e.keyCode == KeyEvent.KEYCODE_BUTTON_R2 -> h.rtKey = down
                else -> return false
            }
            flush()
        }
        return true
    }

    fun onMotionEvent(e: MotionEvent): Boolean {
        if ((e.source and InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK ||
            e.action != MotionEvent.ACTION_MOVE) return false
        val d = e.device
        fun has(axis: Int) = d?.getMotionRange(axis, e.source) != null
        val (rxA, ryA) = if (has(MotionEvent.AXIS_Z) && has(MotionEvent.AXIS_RZ)) MotionEvent.AXIS_Z to MotionEvent.AXIS_RZ
            else MotionEvent.AXIS_RX to MotionEvent.AXIS_RY
        val (ltA, rtA) = if (has(MotionEvent.AXIS_LTRIGGER) || has(MotionEvent.AXIS_RTRIGGER)) MotionEvent.AXIS_LTRIGGER to MotionEvent.AXIS_RTRIGGER
            else MotionEvent.AXIS_BRAKE to MotionEvent.AXIS_GAS
        val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X); val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
        val slot = ControllerSlots.slotOf(e.deviceId)
        synchronized(lock) {
            val h = held.getOrNull(slot) ?: return true
            h.stick = floatArrayOf(e.getAxisValue(MotionEvent.AXIS_X), e.getAxisValue(MotionEvent.AXIS_Y),
                e.getAxisValue(rxA), e.getAxisValue(ryA))
            h.ltAxis = e.getAxisValue(ltA); h.rtAxis = e.getAxisValue(rtA)
            h.axisHat = (if (hx < -0.5f) HAT_LEFT else if (hx > 0.5f) HAT_RIGHT else 0) or
                (if (hy < -0.5f) HAT_UP else if (hy > 0.5f) HAT_DOWN else 0)
            flush()
        }
        return true
    }

    // ---- virtual (overlay) input ----
    /** Everything the touch controls hold now. */
    fun setVirtual(s: PadState) = synchronized(lock) { virt = s; flush() }

    // ---- merge + write (lock held) ----
    private fun s16(v: Float) = (v.coerceIn(-1f, 1f) * 32767f).toInt().toShort()

    /** Per-stick: whichever source deflects further wins; physical gets a deadzone. */
    private fun stick(h: Held, o: Int, vx: Float, vy: Float): Pair<Float, Float> {
        var px = h.stick[o]; var py = h.stick[o + 1]
        if (px * px + py * py < DEADZONE * DEADZONE) { px = 0f; py = 0f }
        return if (vx * vx + vy * vy > px * px + py * py) vx to vy else px to py
    }

    private fun trig(axis: Float, key: Boolean, virt: Float): Float {
        val p = if (axis < DEADZONE) 0f else axis
        return max(max(p, if (key) 1f else 0f), abs(virt))
    }

    /** Something of the virtual pad is pressed in [s]. */
    private fun pressed(s: PadState) = s.btn or s.hat != 0 || maxOf(s.lt, s.rt) > DEADZONE || floatArrayOf(s.lx, s.ly, s.rx, s.ry).any { abs(it) > DEADZONE }

    private fun flush() {
        val touch = ControllerSlots.touchSlot(active && pressed(ControllerInput.padOut(ControllerInput.config, virt)))
        if (active) joined = max(joined, ControllerSlots.players())
        val states = List(joined) { player ->
            val h = held[player]; val v = if (player == touch) virt else PadState.REST
            val (lx, ly) = stick(h, 0, v.lx, v.ly); val (rx, ry) = stick(h, 2, v.rx, v.ry)
            ControllerSlots.config(player) to PadState(lx, ly, rx, ry, trig(h.ltAxis, h.ltKey, v.lt), trig(h.rtAxis, h.rtKey, v.rt),
                h.btn or v.btn, h.keyHat or h.axisHat or v.hat, v.direct)
        }
        // Keys / mouse per the config; inputs bound to "gamepad" go to the virtual pad of the player below.
        ControllerInput.update(states)
        val b = buf ?: return
        if (!ControllerInput.padNeeded) return
        states.forEachIndexed { player, (c, s) -> write(b, player, ControllerInput.padOut(c, s), active) }
    }

    /** Writes the block of [player] (0 = XInput user index 0). */
    internal fun write(b: ByteBuffer, player: Int, p: PadState, connected: Boolean) {
        val o = player * BLOCK
        b.putShort(o + 8, s16(p.lx)); b.putShort(o + 10, s16(p.ly)); b.putShort(o + 12, s16(p.rx)); b.putShort(o + 14, s16(p.ry))
        b.putShort(o + 16, s16(p.lt)); b.putShort(o + 18, s16(p.rt))
        b.putShort(o + 20, p.btn.toShort())
        b.put(o + 22, p.hat.toByte())
        b.putInt(o + 4, if (connected) 1 else 0)
        b.putInt(o, b.getInt(o) + 1) // seq last
    }
}
