// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.io.IOException

/** Puts the DLLs of a chosen component into the Wine prefix. No Android imports: unit-tested on the JVM. */
object ComponentPrefix {
    /** The only files a package may put into system32 (64-bit) and syswow64 (32-bit). */
    val DLLS = mapOf(
        "DXVK" to listOf("d3d8.dll", "d3d9.dll", "d3d10core.dll", "d3d11.dll", "dxgi.dll"),
        "VKD3D" to listOf("d3d12.dll", "d3d12core.dll"),
        "FEXCore" to listOf("libarm64ecfex.dll", "libwow64fex.dll"),
        "Box64" to listOf("wowbox64.dll")
    )
    val DIRS = listOf("system32", "syswow64")
    private val TARGET = Regex("""\$\{(system32|syswow64)\}/([^/]+)""")

    /** "system32/d3d11.dll" to the file in package [dir]: its own system32 and syswow64 folders, then what profile.json maps. */
    fun files(type: String, dir: File): Map<String, File> {
        val names = DLLS[type] ?: return emptyMap()
        val out = LinkedHashMap<String, File>()
        for (d in DIRS) for (n in names) File(dir, "$d/$n").takeIf { it.isFile }?.let { out["$d/$n"] = it }
        val root = dir.canonicalPath + File.separator
        val list = try { JSONObject(File(dir, "profile.json").readText()).optJSONArray("files") } catch (_: Exception) { null }
        for (i in 0 until (list?.length() ?: 0)) {
            val e = list!!.optJSONObject(i) ?: continue
            val (d, n) = TARGET.matchEntire(e.optString("target"))?.destructured ?: continue
            val src = File(dir, e.optString("source"))
            if (n.lowercase() in names && src.isFile && src.canonicalPath.startsWith(root)) out["$d/${n.lowercase()}"] = src
        }
        return out
    }

    private fun same(a: File, b: File): Boolean {
        if (!b.isFile || a.length() != b.length()) return false
        val x = ByteArray(1 shl 16)
        val y = ByteArray(1 shl 16)
        DataInputStream(a.inputStream()).use { i ->
            DataInputStream(b.inputStream()).use { j ->
                var left = a.length()
                while (left > 0) {
                    val n = minOf(left, x.size.toLong()).toInt()
                    i.readFully(x, 0, n); j.readFully(y, 0, n)
                    if (!x.contentEquals(y)) return false
                    left -= n
                }
            }
        }
        return true
    }

    /** A process that still runs keeps the old file, and an interrupted copy never leaves half a DLL. */
    private fun replace(src: File, dst: File) {
        dst.parentFile?.mkdirs()
        val tmp = File(dst.path + ".panplay-tmp")
        try {
            src.copyTo(tmp, overwrite = true)
            if (!same(src, tmp)) throw IOException("${dst.name} was not copied completely")
            if (src.canExecute()) tmp.setExecutable(true, false)
            if (!tmp.renameTo(dst)) throw IOException("Could not replace ${dst.path}")
        } finally { tmp.delete() }
    }

    /**
     * Makes [windows] (drive_c/windows) use package [dir] of [type]. A DLL that the package lacks goes back to the one of
     * [wine] (Proton folder), so two versions never mix. Compares the content each time, so an interrupted swap is completed
     * by the next one and nothing has to be remembered: until then Wine does not start. Changes nothing when the copies do not
     * fit into [free] bytes. Returns the number of changed files.
     */
    fun apply(
        type: String, dir: File, windows: File, wine: File,
        free: Long = generateSequence(windows) { it.parentFile }.first { it.exists() }.usableSpace
    ): Int {
        val files = files(type, dir)
        if (files.isEmpty()) throw IOException("${ComponentChoice.title(type)}: the package ${dir.name} has no usable DLLs")
        val change = ArrayList<Pair<File?, File>>()
        for (d in DIRS) for (n in DLLS.getValue(type)) {
            val dst = File(windows, "$d/$n")
            val src = files["$d/$n"] ?: File(wine, "lib/wine/${if (d == "system32") "aarch64" else "i386"}-windows/$n").takeIf { it.isFile }
            if (if (src == null) dst.exists() else !same(src, dst)) change += src to dst
        }
        val need = change.sumOf { it.first?.length() ?: 0L }
        if (need > free) throw IOException("${mib(need)} of free storage are needed, ${mib(free)} are free")
        for ((src, dst) in change) {
            if (src != null) replace(src, dst)
            else if (!dst.delete()) throw IOException("Could not delete ${dst.path}")
        }
        return change.size
    }
}
