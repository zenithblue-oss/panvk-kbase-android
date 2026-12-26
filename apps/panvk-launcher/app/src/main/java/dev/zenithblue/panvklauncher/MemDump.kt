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
                w.println("## largest: size rss swap")
                for (m in all.sortedByDescending { it.use() }.take(150)) w.println("${m.n("Size:")} ${m.n("Rss:")} ${m.n("Swap:")} ${m.head}")
            }
        } catch (_: Exception) {}
    }

    private val WANT = setOf("Size:", "Rss:", "Swap:")
}
