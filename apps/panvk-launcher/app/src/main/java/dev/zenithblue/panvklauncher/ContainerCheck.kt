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
     * [why]: what to tell the user when setup() must not touch the container, in paragraphs as of [UserMessage]. [tried]: a repair has been started before.
     * [unfinished]: nothing of the user was found, as after a first setup that an older version of PanPlay did not finish.
     */
    class Result(val state: State, private val why: List<Any> = emptyList(), val tried: Boolean = false, val unfinished: Boolean = false) {
        val message get() = UserMessage(why)
    }

    const val DONE = ".setup-ok"
    /** Setup makes it first and renames it to [DONE] last. With it, .wine comes from the Proton package and not from use. */
    const val STARTED = ".setting-up"
    /** In place of [DONE] from the start of a repair until it has succeeded. */
    const val REPAIRING = ".repairing"

    val KEEP = Words(R.string.windows_keep)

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

    private enum class Part(val text: Words) {
        SYSTEM32(Words(R.string.windows_part_system32)), REGISTRY(Words(R.string.windows_part_registry)), MARK(Words(R.string.windows_part_mark, DONE)),
        WINE(Words(R.string.windows_part_wine))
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
        Result(State.UNREADABLE, listOf(Words(R.string.windows_unreadable), Words(R.string.windows_unreadable_restart), KEEP, e.message ?: "$e"))
    }

    private fun damaged(missing: List<Part>, tried: Boolean, unfinished: Boolean, noWine: Boolean): List<Words> = when {
        unfinished -> listOf(Words(R.string.windows_unfinished), Words(R.string.windows_unfinished_about, Words(R.string.windows_set_up_again)))
        noWine -> listOf(Words(R.string.windows_no_folder), Words(R.string.windows_no_folder_renamed, Words(R.string.common_not_now)),
            Words(R.string.windows_no_folder_repair), KEEP)
        else -> listOf(
            if (tried) Words(R.string.windows_repair_unfinished, Words(R.string.common_try_again), Words(R.string.windows_renew))
            else Words(R.string.windows_damaged, missing.map { it.text }.reduce { all, next -> Words(R.string.windows_part_and, all, next) }),
            Words(R.string.windows_saves_there),
            Words(if (Part.REGISTRY in missing) R.string.windows_repair_about_registry else R.string.windows_repair_about),
            Words(R.string.windows_keep_copy))
    } + Words(R.string.windows_repair_space)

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
