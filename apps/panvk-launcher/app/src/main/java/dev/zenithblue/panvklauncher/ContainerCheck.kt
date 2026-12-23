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

    /** [text]: what to tell the user when setup() must not touch the container. */
    class Result(val state: State, val text: String = "")

    const val DONE = ".setup-ok"
    /** Setup makes it first and renames it to [DONE] last. With it, .wine comes from the Proton package and not from use. */
    const val STARTED = ".setting-up"

    private const val KEEP = "Do not uninstall PanPlay and do not clear its data: that deletes your games and saves."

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

    private fun missing(c: File): List<String> = listOfNotNull(
        "the Windows system folder (system32)".takeIf { attributes(File(c, ".wine/drive_c/windows/system32"))?.isDirectory != true },
        "the registry (system.reg)".takeIf { attributes(File(c, ".wine/system.reg"))?.isRegularFile != true },
        "the sign that the setup was finished ($DONE)".takeIf { attributes(File(c, DONE))?.isRegularFile != true }
    )

    fun isReady(c: File): Boolean = try { missing(c).isEmpty() } catch (_: Exception) { false }

    fun of(c: File): Result = try {
        val missing = missing(c)
        when {
            missing.isEmpty() -> Result(State.READY)
            !isUsed(c) -> Result(State.UNUSED)
            else -> Result(State.DAMAGED, "PanPlay's Windows files are damaged or incomplete. Missing: ${missing.joinToString(" and ")}.\n\n" +
                "Your data is untouched. PanPlay has not changed or deleted anything, and games do not start in this state.\n\n" +
                "$KEEP\n\n" +
                "They are in the Wine container. In Settings you can open it in the Files app and copy out what you want to keep. " +
                "A later version of PanPlay will be able to repair the Windows files.")
        }
    } catch (e: Exception) {
        Result(State.UNREADABLE, "PanPlay cannot read its Windows files, so games do not start.\n\n" +
            "Your data is untouched. PanPlay has not changed or deleted anything. Restart the device and try again.\n\n$KEEP\n\n${e.message ?: e}")
    }

    private fun isUsed(c: File): Boolean =
        attributes(File(c, DONE)) != null ||
            (attributes(File(c, ".wine")) != null && attributes(File(c, STARTED)) == null) ||
            KNOWN.any { (folder, known) -> hasForeignName(File(c, folder), known) } ||
            hasUserFile(File(c, ".wine/drive_c/users"))

    /** Files with a dot in front are marks of the app, or "._" files of the package. A folder like ".wine.old" is the user's. */
    private fun hasForeignName(dir: File, known: Set<String>): Boolean = attributes(dir) != null &&
        Files.newDirectoryStream(dir.toPath()).use { s ->
            s.any { p -> p.fileName.toString().let { it !in known && (!it.startsWith(".") || Files.isDirectory(p)) } }
        }

    /** Wine itself writes shortcuts, desktop.ini, and files in its Microsoft and Temp folders. */
    private fun hasUserFile(users: File): Boolean = attributes(users) != null && Files.walk(users.toPath()).use { s ->
        s.anyMatch { p ->
            val path = users.toPath().relativize(p).map { it.toString().lowercase() } // xuser/appdata/local/temp/...
            val name = path.last()
            Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS) && !name.startsWith("._") && name != "desktop.ini" && !name.endsWith(".lnk") &&
                path.getOrNull(1) != "temp" && !(path.getOrNull(1) == "appdata" && path.getOrNull(3) in setOf("microsoft", "temp"))
        }
    }
}
