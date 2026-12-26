package dev.zenithblue.panvklauncher

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes

/**
 * Whether setup() may delete files/container and make it again: only when nobody has used it. It holds saves and installed
 * games, so when in doubt it is used. No Android imports: unit-tested on the JVM.
 */
object ContainerCheck {
    /** [UNUSED] is also a container that is not there. */
    enum class State { READY, UNUSED, DAMAGED, UNREADABLE }

    /**
     * [text]: what to tell the user when setup() must not touch the container. [tried]: a repair has been started before.
     * [unfinished]: nothing of the user was found, as after a first setup that an older version of PanPlay did not finish.
     */
    class Result(val state: State, val text: String = "", val tried: Boolean = false, val unfinished: Boolean = false)

    const val DONE = ".setup-ok"
    /** Setup makes it first and renames it to [DONE] last. With it, .wine comes from the Proton package and not from use. */
    const val STARTED = ".setting-up"
    /** In place of [DONE] from the start of a repair until it has succeeded. */
    const val REPAIRING = ".repairing"

    const val KEEP = "Do not uninstall PanPlay and do not clear its data: that deletes your games and saves."

    /** What the app, the Proton package and the first start of Wine put into each folder. Any other name is the user's. */
    private val PROGRAMS = setOf("Common Files", "Internet Explorer", "Windows Media Player", "Windows NT")
    private val KNOWN = mapOf(
        "" to setOf("container.json", "container.json.tmp", "panvk_icd.json", "vkinfo.json", "fb.bin", "vklayers", "mangohud",
            ".wine", ".cache", ".config", ".local", ".fontconfig"),
        ".wine/drive_c" to setOf("windows", "users", "Program Files", "Program Files (x86)", "ProgramData"),
        ".wine/drive_c/Program Files" to PROGRAMS,
        ".wine/drive_c/Program Files (x86)" to PROGRAMS,
        ".wine/drive_c/ProgramData" to setOf("Microsoft")
    )

    /** Null only when [f] is really not there. Any other error is thrown: "not readable" must not count as "missing". */
    private fun attributes(f: File): BasicFileAttributes? =
        try { Files.readAttributes(f.toPath(), BasicFileAttributes::class.java) } catch (_: NoSuchFileException) { null }

    private enum class Part(val text: String) {
        SYSTEM32("the Windows system folder (system32)"), REGISTRY("the registry (system.reg)"), MARK("the sign that the setup was finished ($DONE)"),
        WINE("Wine's own files in system32 (such as kernel32.dll)")
    }

    /** Wine writes it at the start of every registry file and reads no file without it. */
    const val REGISTRY_HEADER = "WINE REGISTRY"

    fun isRegistry(f: File): Boolean = f.inputStream().use { s ->
        val b = ByteArray(REGISTRY_HEADER.length)
        s.read(b) == b.size && String(b, Charsets.ISO_8859_1) == REGISTRY_HEADER
    }

    /** What Wine cannot start without. An empty folder and a registry file that Wine cannot read count as missing. */
    private fun missingFiles(c: File): List<Part> = listOfNotNull(
        Part.SYSTEM32.takeIf {
            val dir = File(c, ".wine/drive_c/windows/system32")
            attributes(dir)?.isDirectory != true || Files.newDirectoryStream(dir.toPath()).use { !it.iterator().hasNext() }
        },
        Part.REGISTRY.takeIf { File(c, ".wine/system.reg").let { attributes(it)?.isRegularFile != true || !isRegistry(it) } }
    )

    private fun missing(c: File): List<Part> = missingFiles(c) +
        listOfNotNull(Part.MARK.takeIf { attributes(File(c, DONE))?.isRegularFile != true },
            Part.WINE.takeIf { cannotStart(c) })

    /** Without these three no Wine process starts. While an update is not finished they can be missing: it writes them itself. */
    internal fun cannotStart(c: File): Boolean {
        val dir = File(c, ".wine/drive_c/windows/system32")
        fun whole(f: File) = attributes(f)?.let { it.isRegularFile && it.size() > 0 } == true
        return listOf("ntdll.dll", "kernel32.dll", "kernelbase.dll").any { n ->
            !whole(File(dir, n)) && dir.listFiles().orEmpty().none { it.name.equals(n, ignoreCase = true) && whole(it) }
        } && !ContainerManager.readJson(File(c, "container.json")).has("updating")
    }

    fun isReady(c: File): Boolean = try { missing(c).isEmpty() } catch (_: Exception) { false }

    /** For the end of a setup or repair, before it sets the mark. Without [cannotStart]: a Wine that was too slow goes on later. */
    fun hasWindowsFiles(c: File): Boolean = try { missingFiles(c).isEmpty() } catch (_: Exception) { false }

    fun of(c: File): Result = try {
        val missing = missing(c)
        when {
            missing.isEmpty() -> Result(State.READY)
            !isUsed(c) -> Result(State.UNUSED)
            else -> {
                val tried = attributes(File(c, REPAIRING)) != null
                val unfinished = !tried && attributes(File(c, DONE)) == null && !hasUserThings(c)
                Result(State.DAMAGED, damaged(missing, tried, unfinished, attributes(File(c, ".wine")) == null), tried, unfinished)
            }
        }
    } catch (e: Exception) {
        Result(State.UNREADABLE, "PanPlay cannot read its Windows files, so games do not start.\n\n" +
            "Your data is untouched. PanPlay has not changed or deleted anything. Restart the device and try again.\n\n$KEEP\n\n${e.message ?: e}")
    }

    private fun damaged(missing: List<Part>, tried: Boolean, unfinished: Boolean, noWine: Boolean) = when {
        unfinished -> "PanPlay's Windows files are not complete. Maybe their first setup was interrupted.\n\n" +
            "PanPlay found no games or saves in them. \"Set up again\" adds what is missing and deletes nothing."
        noWine -> "PanPlay's Windows files are not there: the folder \".wine\" of the Wine container is missing.\n\n" +
            "If you have renamed or moved it, choose \"Not now\". Then open the Wine container in the Files app (in Settings) and give the folder " +
            "its name \".wine\" back.\n\nA repair makes a new, empty folder \".wine\". It does not use the files of the old one, and does not delete them.\n\n$KEEP"
        else -> (if (tried) "The repair of PanPlay's Windows files did not finish. " +
            "If \"Try again\" does not help, choose \"Make new Windows files\": your saves are kept.\n\n"
            else "PanPlay's Windows files are damaged or incomplete. Missing: ${missing.joinToString(" and ") { it.text }}.\n\n") +
            "Your saves, settings and installed games are still in the Wine container. Games do not start in this state.\n\n" +
            "PanPlay can repair the Windows files in place: it adds what is missing and keeps your files." +
            (if (Part.REGISTRY in missing) " The registry starts again, so some installed games may have to be installed again." else "") +
            "\n\n$KEEP If you want a copy first: in Settings you can open the Wine container in the Files app."
    } + "\n\nThis can take some minutes and needs up to 1.2 GB of free storage."

    /** A first setup was killed here, and nobody has put anything into it since: a failed setup may delete it. */
    fun isHalfMade(c: File): Boolean = File(c, STARTED).isFile && of(c).state == State.UNUSED

    private fun isUsed(c: File): Boolean =
        attributes(File(c, DONE)) != null || attributes(File(c, REPAIRING)) != null ||
            (attributes(File(c, ".wine")) != null && attributes(File(c, STARTED)) == null) || hasUserThings(c)

    private fun hasUserThings(c: File): Boolean =
        KNOWN.any { (folder, known) -> hasForeignName(File(c, folder), known) } || hasUserFile(File(c, ".wine/drive_c/users"))

    /** Files with a dot in front are marks of the app, or "._" files of the package. A folder like ".wine.old" is the user's. */
    private fun hasForeignName(dir: File, known: Set<String>): Boolean = attributes(dir) != null &&
        Files.newDirectoryStream(dir.toPath()).use { s ->
            s.any { p -> p.fileName.toString().let { it !in known && (!it.startsWith(".") || Files.isDirectory(p)) } }
        }

    /** Wine itself writes shortcuts, desktop.ini, and files in its Microsoft and Temp folders, FEX its code cache in fex-emu. */
    internal fun hasUserFile(users: File): Boolean = attributes(users) != null && Files.walk(users.toPath()).use { s ->
        s.anyMatch { p ->
            val path = users.toPath().relativize(p).map { it.toString().lowercase() } // xuser/appdata/local/temp/...
            val name = path.last()
            Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS) && !name.startsWith("._") && name != "desktop.ini" && !name.endsWith(".lnk") &&
                path.getOrNull(1) != "temp" && !(path.getOrNull(1) == "appdata" && path.getOrNull(3) in setOf("microsoft", "temp", "fex-emu"))
        }
    }
}
