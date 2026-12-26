package dev.zenithblue.panvklauncher

import android.util.SparseArray
import com.winlator.xconnector.Client
import com.winlator.xconnector.XInputStream
import com.winlator.xconnector.XOutputStream
import com.winlator.xconnector.XStreamLock
import com.winlator.xserver.ClientOpcodes
import com.winlator.xserver.CursorManager
import com.winlator.xserver.FramePacer
import com.winlator.xserver.GraphicsContextManager
import com.winlator.xserver.PixmapManager
import com.winlator.xserver.XClient
import com.winlator.xserver.XClientRequestHandler
import com.winlator.xserver.XResourceManager
import com.winlator.xserver.XServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.EnumMap
import java.util.concurrent.locks.ReentrantLock

/** A request that the X server cannot carry out gets an error, and the next one is read. Built without constructors, see [PointerGrabTest]. */
class XRequestFaultTest {
    private val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
    @Suppress("UNCHECKED_CAST")
    private fun <T> raw(c: Class<T>) = unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, c) as T
    private fun Any.set(f: String, v: Any?, c: Class<*> = javaClass) = c.getDeclaredField(f).apply { isAccessible = true }.set(this, v)

    private val errors = mutableListOf<Pair<Int, Int>>() // code, ID
    private val out = object : XOutputStream(64) {
        val bytes = mutableListOf<Byte>(); val ints = mutableListOf<Int>()
        override fun writeByte(value: Byte) { bytes += value }
        override fun writeShort(value: Short) {}
        override fun writeInt(value: Int) { ints += value }
        override fun writePad(length: Int) {}
        override fun lock(): XStreamLock {
            bytes.clear(); ints.clear()
            return XStreamLock { if (bytes[0] == XClientRequestHandler.RESPONSE_CODE_ERROR) errors += bytes[1].toInt() to ints[0] }
        }
    }
    private val input = XInputStream(64)
    private val xs = raw(XServer::class.java)
    private val client = raw(XClient::class.java)
    private val connection = Client(null, null)

    init {
        val graphics = GraphicsContextManager()
        val pixmaps = raw(PixmapManager::class.java).apply { set("pixmaps", SparseArray<Any>()) }
        val cursors = raw(CursorManager::class.java).apply { set("cursors", SparseArray<Any>()) }
        for (m in listOf(graphics, pixmaps, cursors)) {
            m.set("onResourceLifecycleListeners", ArrayList<Any>(), XResourceManager::class.java)
            m.addOnResourceLifecycleListener(client)
        }
        xs.set("graphicsContextManager", graphics); xs.set("pixmapManager", pixmaps); xs.set("cursorManager", cursors)
        xs.set("locks", XServer.Lockable.values().associateWithTo(EnumMap(XServer.Lockable::class.java)) { ReentrantLock() })
        client.set("xServer", xs); client.set("inputStream", input); client.set("outputStream", out)
        client.set("pacer", FramePacer()); client.set("resources", ArrayList<Any>()); client.set("authenticated", true)
        connection.set("inputStream", input); connection.set("outputStream", out); connection.tag = client
    }

    /** Sends the requests in one go, each with one ID, and returns the errors. All must have been read at the end. */
    private fun send(vararg requests: Pair<Byte, Int>): List<Pair<Int, Int>> {
        val b = ByteBuffer.allocate(8 * requests.size).order(ByteOrder.LITTLE_ENDIAN)
        for ((opcode, id) in requests) b.put(opcode).put(0).putShort(2).putInt(id)
        b.flip()
        input.set("activeBuffer", b)
        val handler = XClientRequestHandler()
        repeat(requests.size) { assertTrue(handler.handleRequest(connection)) }
        assertEquals(0, b.remaining())
        return errors
    }

    /** Fallout 4's launcher, on Options: Wine frees a graphics context that the server refused to create. */
    @Test fun freeingWhatIsUnknown() = assertEquals(
        listOf(13 to 0x71, 4 to 0x72, 6 to 0x73),
        send(ClientOpcodes.FREE_GC to 0x71, ClientOpcodes.FREE_PIXMAP to 0x72, ClientOpcodes.FREE_CURSOR to 0x73)
    )

    @Test fun faultOfTheServer() {
        xs.set("graphicsContextManager", null)
        assertEquals(listOf(17 to 0, 4 to 0x72), send(ClientOpcodes.FREE_GC to 0x71, ClientOpcodes.FREE_PIXMAP to 0x72))
        assertTrue(XServer.Lockable.values().none { xs.locked(it) })
    }

    private fun XServer.locked(l: XServer.Lockable) =
        (javaClass.getDeclaredField("locks").apply { isAccessible = true }.get(this) as Map<*, *>)[l].let { (it as ReentrantLock).isLocked }
}
