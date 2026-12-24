// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import java.io.File
import kotlin.concurrent.thread

/** Older versions wrote every pressed key into xserver.log. Removes these logs and the report copies of them, once. */
object OldKeyLogs {
    fun clean(ctx: Context) {
        val p = ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE)
        if (p.getBoolean("old_key_logs_removed", false)) return
        // Not on the main thread: ten logcat.txt of 4 MB.
        thread { if (clean(ctx.filesDir, ctx.cacheDir, ctx.getExternalFilesDir(null))) p.edit().putBoolean("old_key_logs_removed", true).apply() }
    }

    /** False when something could not be removed: the next start tries again. */
    fun clean(files: File, cache: File, external: File?): Boolean {
        var ok = true
        fun delete(f: File) { if (f.exists() && !f.deleteRecursively()) ok = false }
        delete(File(files, "xserver.log"))
        // The game loop copies a session folder below gameloop/<run>/<pass>/.
        val reports = listOfNotNull(File(files, "sessions"), File(files, "external/gameloop"), external?.let { File(it, "gameloop") })
        val old = reports.flatMap { r -> r.walkTopDown().filter { it.isFile }.toList() }
        old.filter { it.name == "xserver.log" }.forEach { delete(it) }
        // Made again from the session folder at the next share or upload. perf-*.zip has no logs.
        File(cache, "session-zips").listFiles()?.filter { !it.name.startsWith("perf-") }?.forEach { delete(it) }
        for (f in old.filter { it.name == "logcat.txt" }) try {
            val text = f.readText()
            val new = Redact.keys(text)
            if (new != text) f.writeText(new)
        } catch (_: Exception) { delete(f) }
        return ok
    }
}
