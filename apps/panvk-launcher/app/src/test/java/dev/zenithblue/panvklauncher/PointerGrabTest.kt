package dev.zenithblue.panvklauncher

import com.winlator.xconnector.XOutputStream
import com.winlator.xconnector.XStreamLock
import com.winlator.xserver.Bitmask
import com.winlator.xserver.EventListener
import com.winlator.xserver.GrabManager
import com.winlator.xserver.InputDeviceManager
import com.winlator.xserver.Keyboard
import com.winlator.xserver.Pointer
import com.winlator.xserver.Window
import com.winlator.xserver.WindowManager
import com.winlator.xserver.XClient
import com.winlator.xserver.XResourceManager
import com.winlator.xserver.XServer
import com.winlator.xserver.events.Event
import com.winlator.xserver.extensions.XInput2Extension
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.EnumMap
import java.util.concurrent.locks.ReentrantLock

/** Which client gets a button press, and on which window. Built without constructors: those need native code and Android classes. */
class PointerGrabTest {
    private val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
    @Suppress("UNCHECKED_CAST")
    private fun <T> raw(c: Class<T>) = unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, c) as T
    private fun Any.set(f: String, v: Any, c: Class<*> = javaClass) = c.getDeclaredField(f).apply { isAccessible = true }.set(this, v)

    private val got = mutableListOf<String>()
    private inner class Out(val name: String) : XOutputStream(64) {
        val bytes = mutableListOf<Byte>(); val shorts = mutableListOf<Short>(); val ints = mutableListOf<Int>()
        override fun writeByte(value: Byte) { bytes += value }
        override fun writeShort(value: Short) { shorts += value }
        override fun writeInt(value: Int) { ints += value }
        override fun writePad(length: Int) {}
        override fun lock(): XStreamLock {
            bytes.clear(); shorts.clear(); ints.clear()
            return XStreamLock {
                if (bytes[0] == 4.toByte()) got += "$name on ${ints[2]}"
                if (bytes[0] == 35.toByte()) got += "$name raw ${shorts[1]} button ${ints[2]} source ${shorts[3]} length ${ints[0]}"
            }
        }
    }

    private val xs = raw(XServer::class.java)
    private fun client(n: String) = raw(XClient::class.java).apply { set("outputStream", Out(n)) }
    private val game = client("game"); private val other = client("other")
    private fun window(id: Int, parent: Window?) = Window(id, null, 0, 0, 100, 100, null).apply { attributes.isMapped = true; parent?.addChild(this) }
    private fun Window.listen(c: XClient, mask: Int) = addEventListener(EventListener(c, Bitmask(mask)))
    private val root = window(1, null)
    private val clip = window(2, root) // Wine's clip window: no listener for buttons
    private val win = window(3, root)  // on top, under the pointer

    init {
        val wm = raw(WindowManager::class.java)
        wm.set("rootWindow", root); wm.set("onWindowModificationListeners", ArrayList<Any>())
        wm.set("onResourceLifecycleListeners", ArrayList<Any>(), XResourceManager::class.java)
        xs.set("windowManager", wm); xs.set("pointer", Pointer(xs)); xs.set("keyboard", Keyboard(xs))
        xs.set("inputDeviceManager", InputDeviceManager(xs)); xs.set("grabManager", GrabManager(xs))
        xs.set("screenInfo", com.winlator.xserver.ScreenInfo(100, 100))
        xs.set("xInput2", XInput2Extension())
        xs.set("locks", XServer.Lockable.values().associateWithTo(EnumMap(XServer.Lockable::class.java)) { ReentrantLock() })
        xs.pointer.setPosition(50, 50)
    }

    private fun press(b: Pointer.Button = Pointer.Button.BUTTON_LEFT): List<String> { got.clear(); xs.pointer.setButton(b, true); return got.toList() }
    private val mask = Bitmask(Event.BUTTON_PRESS or Event.BUTTON_RELEASE or Event.POINTER_MOTION)

    @Test fun clientGrabReportsOnGrabWindow() {
        win.listen(other, Event.BUTTON_PRESS)
        xs.grabManager.activatePointerGrab(clip, false, mask, game)
        assertEquals(listOf("game on 2"), press())
    }

    @Test fun clientGrabWithoutPressInItsMask() {
        win.listen(game, Event.BUTTON_PRESS)
        xs.grabManager.activatePointerGrab(clip, false, Bitmask(Event.POINTER_MOTION), game)
        assertEquals(emptyList<String>(), press())
    }

    @Test fun ownerEventsReportOnTheClientsWindow() {
        win.listen(game, Event.BUTTON_PRESS)
        xs.grabManager.activatePointerGrab(clip, true, mask, game)
        assertEquals(listOf("game on 3"), press())
    }

    @Test fun ownerEventsOverAnotherClientsWindow() {
        win.listen(other, Event.BUTTON_PRESS)
        xs.grabManager.activatePointerGrab(clip, true, mask, game)
        assertEquals(listOf("game on 2"), press())
        xs.pointer.setButton(Pointer.Button.BUTTON_LEFT, false)
        root.listen(game, Event.BUTTON_PRESS)
        assertEquals(listOf("game on 1"), press())
    }

    @Test fun passiveGrabGoesToTheListenersOfItsWindow() {
        win.listen(game, Event.BUTTON_PRESS)
        assertEquals(listOf("game on 3"), press())
        assertEquals(win, xs.grabManager.window)
        assertEquals(listOf("game on 3"), press(Pointer.Button.BUTTON_RIGHT)) // second button during that grab
        for (b in listOf(Pointer.Button.BUTTON_LEFT, Pointer.Button.BUTTON_RIGHT)) xs.pointer.setButton(b, false)
        assertEquals(null, xs.grabManager.window)
    }

    /** DirectInput and raw input get buttons only from these; one event per change of state, to the clients that selected it. */
    @Test fun rawButtons() {
        win.listen(game, Event.BUTTON_PRESS)
        val f = XInput2Extension::class.java.getDeclaredField("rawClients").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") val raw = f.get(xs.xInput2) as MutableMap<XClient, Int>
        raw[game] = 7 shl 15; raw[other] = 1 shl 17 // other: motion only
        val b = Pointer.Button.BUTTON_RIGHT
        repeat(2) { xs.injectPointerButtonPress(b) }
        assertEquals(listOf("game raw 15 button 3 source 0 length 0", "game on 3"), got)
        got.clear(); repeat(2) { xs.injectPointerButtonRelease(b) }
        assertEquals(listOf("game raw 16 button 3 source 0 length 0"), got)
    }

    @Test fun nobodyListens() {
        assertEquals(emptyList<String>(), press())
        assertEquals(null, xs.grabManager.window)
    }
}
