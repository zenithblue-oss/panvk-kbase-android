package dev.zenithblue.panvklauncher

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption

/**
 * What the user can choose for a damaged container ([ContainerCheck.State.DAMAGED]). Nothing here deletes a file of the user.
 *
 * Repair, in place: [startRepair], [fill] with a fresh copy of the package, Wine's own update, [repaired].
 *
 * New Windows files: every step is one rename, and [isReady] stays false until the last one, so a killed app goes on at the next start:
 * 1. files/container becomes files/container.old-1, then setup() makes a new files/container
 * 2. the new, empty users folder goes to the old container, and the old users folder with the saves takes its place
 * 3. files/container.old-1 becomes files/container/old-1, where the Files app can show it
 * No Android imports: unit-tested on the JVM.
 */
object ContainerRescue {
    /** What is told about an old container: the folder [name] with what stayed behind. [taken]: the saves came along. [own]: it still has files of the user. */
    data class Note(val name: String, val taken: Boolean, val own: Boolean) {
        val text get() = text(name, taken, own)
        /** Stored on the device: never change the names. */
        fun toJson(): JSONObject = JSONObject().put("name", name).put("taken", taken).put("own", own)
    }

    /** One stored note for the user. Up to PanPlay 1.4.0 it is a finished sentence and no JSON. */
    internal fun noteText(saved: String) = try { JSONObject(saved).run { Note(getString("name"), getBoolean("taken"), getBoolean("own")).text } } catch (_: JSONException) { saved }

    private const val ASIDE = "container.old-"
    private const val OLD = "old-"
    private const val NEW_USERS = "users.new-"
    /** A new container has 834 MB after its setup (Proton 11.0-2). */
    const val SPACE = 1_200_000_000L
    private val REGISTRY = listOf("system.reg", "user.reg", "userdef.reg")

    fun noSpace(bytes: Long) = "PanPlay needs ${(bytes + 99_999_999) / 100_000_000 / 10.0} GB of free storage for its Windows files. " +
        "Nothing was changed. Free some space, then try again.\n\n${ContainerCheck.KEEP}"

    /** [own]: version of PanPlay's Proton, when it can be used instead. */
    fun protonMissing(name: String, own: String?) = "These Windows files belong to Proton $name, which is missing or damaged. Nothing was deleted.\n\n" +
        "Install Proton $name again, then try again." +
        (if (own != null) "\n\nOr go on with PanPlay's Proton $own: from then on it uses these Windows files. Your games, saves and settings stay." else "") +
        "\n\n${ContainerCheck.KEEP}"

    /** Never copies: ATOMIC_MOVE fails instead. var: tests stop here, as a kill does. */
    internal var rename: (File, File) -> Unit = { from, to -> Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE) }

    private fun container(filesDir: File) = File(filesDir, "container")
    private fun users(c: File) = File(c, ".wine/drive_c/users")
    private fun exists(f: File) = Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS)
    /** [prefix] and a number, nothing else: a folder "old-saves" is the user's. */
    private fun folders(dir: File, prefix: String): List<File> {
        val name = Regex(Regex.escape(prefix) + "\\d+")
        return (dir.listFiles() ?: emptyArray()).filter { name.matches(it.name) && it.isDirectory }.sortedWith(compareBy({ it.name.length }, { it.name }))
    }
    private fun unused(dir: File, prefix: String) = generateSequence(1) { it + 1 }.map { File(dir, prefix + it) }.first { !exists(it) }

    /** New Windows files were chosen and are not finished. */
    fun isPending(filesDir: File) = folders(filesDir, ASIDE).isNotEmpty()

    fun isReady(filesDir: File) = ContainerCheck.isReady(container(filesDir)) && !isPending(filesDir)

    /** container.json of the container that is repaired or made again. After a kill it is in the one that was put aside last. */
    fun settings(filesDir: File): List<File> =
        (listOf(container(filesDir)) + folders(filesDir, ASIDE).reversed()).map { File(it, "container.json") }

    /** What a repair of [c] with the Proton in [wine] can add at most: the unpacked package, every DLL that is not there, and 100 MB. */
    fun repairSpace(wine: File, c: File): Long {
        // prefixPack.txz has 22 MB and unpacks to 159 MB (Proton 11.0-2 and 11.0-3).
        val pack = File(wine, "prefixPack.txz").length() * 10
        return pack + 100_000_000L + listOf("aarch64-windows" to "system32", "i386-windows" to "syswow64").sumOf { (from, to) ->
            val dir = File(c, ".wine/drive_c/windows/$to")
            File(wine, "lib/wine/$from").listFiles().orEmpty().filter { File(dir, it.name).length() == 0L }.sumOf { it.length() }
        }
    }

    /** What to tell the user when [free] bytes are not enough for a repair, or for new Windows files, else null. */
    fun spaceProblem(free: Long, repair: Boolean, wine: File, c: File): String? {
        val space = if (repair) repairSpace(wine, c) else SPACE
        return if (free < space) noSpace(space) else null
    }

    /** True when setup() would do more than make a first container. */
    fun needsUser(filesDir: File) = isPending(filesDir) ||
        ContainerCheck.of(container(filesDir)).state.let { it == ContainerCheck.State.DAMAGED || it == ContainerCheck.State.UNREADABLE }

    /** Copies the registry and sets the mark that means: used, and not ready. A second try keeps the copies from before the first one. */
    fun startRepair(c: File) {
        // Without it, Wine's first process writes every missing DLL, as for a new container. The next one needs kernel32.dll in system32 to start.
        File(c, ".wine/.update-timestamp").delete()
        val mark = File(c, ContainerCheck.REPAIRING)
        val done = File(c, ContainerCheck.DONE)
        if (exists(mark)) {
            done.delete() // with both marks a half repaired container would count as ready
            return
        }
        for (name in REGISTRY) {
            val reg = File(c, ".wine/$name")
            val copy = File(c, ".$name.before-repair")
            if (reg.length() == 0L || (exists(copy) && !ContainerCheck.isRegistry(reg))) continue
            val tmp = File(c, ".$name.tmp")
            reg.copyTo(tmp, overwrite = true)
            rename(tmp, copy)
        }
        if (exists(done)) rename(done, mark) else if (!mark.createNewFile()) throw IOException("Could not write ${mark.path}")
    }

    /** Before [fill], or an empty DLL stays: Wine cannot load it, and nothing else notices. */
    fun removeEmptyDlls(c: File) {
        for (dir in listOf("system32", "syswow64")) File(c, ".wine/drive_c/windows/$dir").listFiles().orEmpty()
            .filter { it.isFile && it.length() == 0L && it.extension.lowercase() in ContainerManager.WOW64_EXT }.forEach { it.delete() }
    }

    /** Moves what [to] does not have from [from] into it. Existing files stay, apart from a registry file that Wine cannot read. Links are not followed. */
    fun fill(from: File, to: File) {
        for (f in from.listFiles() ?: throw IOException("Could not read ${from.path}")) {
            if (f.name.startsWith("._")) continue
            val dest = File(to, f.name)
            when {
                !exists(dest) || (f.name in REGISTRY && dest.isFile && !ContainerCheck.isRegistry(dest)) -> rename(f, dest)
                Files.isDirectory(f.toPath(), LinkOption.NOFOLLOW_LINKS) && Files.isDirectory(dest.toPath(), LinkOption.NOFOLLOW_LINKS) -> fill(f, dest)
            }
        }
    }

    fun repaired(c: File) {
        // With DONE it would be damaged again at once, and the dialog would no longer offer new Windows files.
        if (ContainerCheck.cannotStart(c)) throw IOException("Wine did not write all Windows files.")
        File(c, ContainerCheck.STARTED).delete()
        rename(File(c, ContainerCheck.REPAIRING), File(c, ContainerCheck.DONE))
    }

    /** Step 1. The highest number is always the newest. */
    fun putAside(filesDir: File) {
        val last = folders(filesDir, ASIDE).lastOrNull()?.name?.removePrefix(ASIDE)?.toInt() ?: 0
        rename(container(filesDir), File(filesDir, ASIDE + (last + 1)))
    }

    /** Undoes [putAside], also the one of a run that was killed. Fails when there is none, or files/container is there again and not empty. */
    fun putBack(filesDir: File) = rename(folders(filesDir, ASIDE).last(), container(filesDir))

    /** [finishNotes] with the finished sentences. */
    fun finish(filesDir: File, note: (String) -> Unit) = finishNotes(filesDir) { note(it.text) }

    /** Steps 2 and 3, once files/container is ready. [note] gets what the user has to know before the last rename of each old container. */
    fun finishNotes(filesDir: File, note: (Note) -> Unit) {
        val c = container(filesDir)
        val all = folders(filesDir, ASIDE)
        val saved = all.firstOrNull { ContainerCheck.hasUserFile(users(it)) } ?: all.firstOrNull { users(it).isDirectory }
        // The one with the saves last: after a kill nothing else can then take the place of its users folder.
        for (old in all - setOfNotNull(saved) + listOfNotNull(saved)) {
            val drive = File(old, ".wine/drive_c")
            if (old == saved) {
                if (exists(users(c))) rename(users(c), unused(drive, NEW_USERS))
                rename(users(old), users(c))
            }
            folders(old, OLD).forEach { rename(it, unused(c, OLD)) } // from an earlier time
            // Users folders that were moved out of other prefixes, users-from-<Proton version>.
            old.listFiles().orEmpty().filter { it.name.startsWith(ProtonPrefix.USERS_FROM) }
                .forEach { f -> rename(f, File(c, f.name).takeUnless { exists(it) } ?: unused(c, f.name + "-")) }
            val to = unused(c, OLD)
            note(Note(to.name, folders(drive, NEW_USERS).isNotEmpty(), hasOwnUserFiles(old)))
            rename(old, to)
        }
    }

    private fun text(name: String, taken: Boolean, ownFiles: Boolean) = "PanPlay has made new Windows files. " +
        (if (taken) "Your saves and settings in Documents and AppData came along." else "") + "\n\n" +
        "The folder \"$name\" of the Wine container holds what stayed behind: games and programs on C: with the saves in their own folders, saves in " +
        "ProgramData, and registry settings.\n\n" +
        (if (ownFiles) "\"$name\" also has files of its own in Documents or AppData, on its C: drive in \"users\" or \"users.new\" with a number. " +
            "They were not mixed with the ones in use.\n\n" else "") +
        "In Settings you can open the container in the file manager, or delete this folder."

    /** Old containers that were put aside, for the user to look at or delete. */
    fun old(filesDir: File): List<File> = folders(container(filesDir), OLD)

    /** [old] still has files in Documents or AppData that the container in use does not have. */
    fun hasOwnUserFiles(old: File): Boolean = try {
        (folders(File(old, ".wine/drive_c"), NEW_USERS) + users(old)).any { ContainerCheck.hasUserFile(it) }
    } catch (_: Exception) { true }

    fun deleteOld(filesDir: File, f: File) {
        require(f in old(filesDir)) { "not an old container: ${f.path}" }
        ContentManager.deleteTree(f)
    }
}
