// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.IOException
import java.net.URL

/** Valve's own Windows client, unchanged: PanPlay loads the installer, runs it, and starts steam.exe like any other game. */
object SteamClient {
    /** The button "Install Steam" on https://store.steampowered.com/about/ has this address. */
    private const val INSTALLER = "https://cdn.fastly.steamstatic.com/client/installer/SteamSetup.exe"
    private const val FOLDER = "Program Files (x86)/Steam"
    /** Preferences "launcher": the user has accepted the warning. */
    const val ACCEPTED = "steam_accepted"

    val task = DownloadTask()

    fun isValve(url: URL) = url.protocol == "https" &&
        listOf("steamstatic.com", "steampowered.com").any { url.host.equals(it, true) || url.host.endsWith(".$it", true) }

    fun setup(ctx: Context) = File(ctx.cacheDir, "steam/SteamSetup.exe")

    /** Loads the installer to [setup]. Without an error and without a cancel the file is there when [task] ends. */
    fun download(ctx: Context) {
        val text = "Downloading Steam…"
        val exe = setup(ctx)
        exe.delete()
        task.start(text) {
            val part = File(exe.path + ".part")
            var total = 0L
            try {
                HttpLoad.load(URL(INSTALLER), part, null, onSize = { total = it },
                    onProgress = { task.progress = text to if (total > 0) it.toFloat() / total else null })
                if (PeInfo.arch(part.path) == null) {
                    part.delete()
                    throw UserMessage("The downloaded file is not a Windows program, so it was deleted. Try again later.")
                }
                if (!part.renameTo(exe)) throw UserMessage("Could not save the Steam installer.")
            } catch (e: CancellationException) { throw e }
            catch (e: UserMessage) { throw e }
            catch (e: IOException) { throw UserMessage("The connection to Valve failed. Check your internet connection and try again. (${e.message})") }
        }
    }

    /** steam.exe in the first of [prefixes] that has it. Android tells "Steam.exe" from "steam.exe", Windows does not. */
    internal fun installed(prefixes: List<File>): File? = prefixes.firstNotNullOfOrNull { p ->
        File(p, ".wine/drive_c/$FOLDER").listFiles { f -> f.isFile && f.name.equals("steam.exe", true) }?.firstOrNull()
    }

    fun installed(ctx: Context) = installed(ContainerManager.prefixesOf(ctx, emptyMap()))

    /** The entry on the Games tab, made if it is not there. Null: Steam is not installed. */
    fun entry(ctx: Context): Shortcut? {
        val exe = "C:\\" + FOLDER.replace('/', '\\') + "\\" + (installed(ctx) ?: return null).name
        val old = ShortcutStore.list(ctx).filter { it.exe.equals(exe, true) && it.store.isEmpty() }.minByOrNull { it.created }
        if (old?.exe == exe) return old
        return (old?.copy(exe = exe) ?: Shortcut(id = ShortcutStore.newId(), name = "Steam", exe = exe)).also { ShortcutStore.save(ctx, it) }
    }

    /**
     * The installer (it can start Steam at its end), Steam, or a game in a Steam library. The output of such a run can name the
     * account, and an account name has no pattern that [Redact] could find: so there is no session report.
     */
    fun isSteam(exePath: String): Boolean {
        val p = exePath.replace('\\', '/').lowercase()
        val name = p.substringAfterLast('/')
        return "/${FOLDER.lowercase()}/" in p || "/steamapps/" in p || name == "steam.exe" || name.startsWith("steamsetup")
    }
}
