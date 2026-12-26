// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import java.io.File

/** Diagnosis, not for a release: while files/smaps.on exists on the shared storage, the mappings of the game every 40 s, sums in kB. */
internal object MemDump {
    private var last = 0L

    fun tick(ctx: Context) {
        val dir = ctx.getExternalFilesDir(null) ?: return
        val now = System.nanoTime()
        if (now - last < 40_000_000_000L || !File(dir, "smaps.on").exists()) return
        last = now
        try {
            val pid = File("/proc").list()!!.filter { it.toIntOrNull() != null }.maxByOrNull { p ->
                try { if (File("/proc/$p/comm").readText().contains("allout4", true)) File("/proc/$p/statm").readText().split(' ')[1].toLong() else -1L } catch (_: Exception) { -1L }
            } ?: return
            class M(val head: String) { val v = HashMap<String, Long>() }
            val all = ArrayList<M>()
            File("/proc/$pid/smaps").forEachLine { l ->
                val key = l.substringBefore(' ')
                if (key.endsWith(":") ) { if (key in WANT) all.last().v[key] = l.filter(Char::isDigit).toLong() } else all += M(l)
            }
            fun M.n(k: String) = v[k] ?: 0
            fun M.use() = n("Rss:") + n("Swap:")
            File(dir, "smaps-$pid-${android.text.format.DateFormat.format("HHmmss", System.currentTimeMillis())}.txt").printWriter().use { w ->
                fun group(title: String, by: (M) -> String) {
                    w.println("## $title: count size rss swap")
                    for ((k, m) in all.groupBy(by).entries.sortedByDescending { it.value.sumOf { m -> m.use() } }.take(40))
                        w.println("${m.size} ${m.sumOf { it.n("Size:") }} ${m.sumOf { it.n("Rss:") }} ${m.sumOf { it.n("Swap:") }} $k")
                }
                fun name(m: M) = m.head.trim().split(Regex("\\s+"), 6).let { it[1] + " " + (it.getOrNull(5) ?: "anon") }
                group("name") { name(it) }
                group("anonymous by size") { m -> if (name(m).endsWith("anon")) "2^" + (63 - java.lang.Long.numberOfLeadingZeros(m.n("Size:").coerceAtLeast(1))) + " kB " + name(m) else "named" }
                w.println("## content, one page of 64: pages read, all zero, one repeated word, address, first other bytes")
                try {
                    java.io.RandomAccessFile("/proc/$pid/mem", "r").use { mem ->
                        for (m in all.filter { it.head.contains(" rw-p ") }.sortedByDescending { it.use() }.take(12)) {
                            val (a, b) = m.head.substringBefore(' ').split('-').map { it.toLong(16) }
                            var read = 0; var zero = 0; var same = 0; var seen = ""
                            val buf = ByteArray(4096); val q = java.nio.ByteBuffer.wrap(buf).asLongBuffer()
                            var at = a
                            while (at < b) {
                                try {
                                    mem.seek(at); mem.readFully(buf); read++
                                    val first = q.get(0)
                                    if ((1 until 512).all { q.get(it) == first }) { if (first == 0L) zero++ else same++ }
                                    else if (seen.length < 400) seen += " " + (at - a).toString(16) + ":" + buf.take(24).joinToString("") { "%02x".format(it) }
                                } catch (_: java.io.IOException) {}
                                at += 64 * 4096
                            }
                            w.println("$read $zero $same ${m.head.substringBefore(' ')}$seen")
                        }
                    }
                } catch (e: Exception) { w.println("$e") }
                w.println("## shims: " + all.filter { "shim" in it.head || "filereads" in it.head }.joinToString { it.head.takeLast(24) })
                w.println("## largest: size rss swap")
                for (m in all.sortedByDescending { it.use() }.take(150)) w.println("${m.n("Size:")} ${m.n("Rss:")} ${m.n("Swap:")} ${m.head}")
            }
        } catch (_: Exception) {}
    }

    private val WANT = setOf("Size:", "Rss:", "Swap:")
}
