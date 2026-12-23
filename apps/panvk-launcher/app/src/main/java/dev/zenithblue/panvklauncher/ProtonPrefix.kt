// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * One Wine prefix per Proton. files/container is the original one and owns drive_c/users with the saves; every other
 * prefix is files/containers/<version> and only links to that folder. No Android imports: unit-tested on the JVM.
 */
object ProtonPrefix {
    const val USERS_FROM = "users-from-"
    private val NAME = Regex("[A-Za-z0-9_-][A-Za-z0-9._-]*")

    private fun original(filesDir: File) = File(filesDir, "container")
    private fun users(folder: File) = File(folder, ".wine/drive_c/users")

    /** Folder for Proton [use] ("panplay" or a version). [originalUse]: the one that files/container belongs to. */
    fun folder(filesDir: File, use: String, originalUse: String): File {
        if (use == originalUse) return original(filesDir)
        require(NAME.matches(use)) { "bad Proton version '$use'" }
        return File(filesDir, "containers/$use")
    }

    /**
     * Makes drive_c/users of [folder] a link to the one of the original prefix. Call it before Wine creates the prefix, and
     * before each start. Throws [UserMessage] when that is not possible; a real folder in its place is never touched.
     */
    fun linkUsers(filesDir: File, folder: File) {
        val owner = users(original(filesDir))
        val link = users(folder)
        if (link == owner) return
        if (!owner.isDirectory) throw UserMessage("The original Windows folder with your saves is missing. Start a game with the original Proton first.")
        val path = link.toPath()
        if (Files.isSymbolicLink(path)) {
            if (link.canonicalPath == owner.canonicalPath) return
            Files.delete(path) // only the link itself
        } else if (link.exists()) throw UserMessage(
            "This Proton has its own folder with user files, so PanPlay cannot use the shared saves. Nothing was changed. " +
                "Start a game with this Proton in PanPlay: it then offers to move the folder.")
        link.parentFile!!.mkdirs()
        // Relative, so that it still fits when Android moves the app data to another path.
        Files.createSymbolicLink(path, path.parent.relativize(owner.toPath()))
    }

    /** The users folder that [folder] has in place of the link, or null. It can hold saves. */
    fun ownUsers(folder: File): File? = users(folder).takeIf { it.isDirectory && !Files.isSymbolicLink(it.toPath()) }

    /** Moves [ownUsers] to files/container/users-from-<version>, by rename, and returns the new place. */
    fun moveOwnUsers(filesDir: File, folder: File): File? {
        val own = ownUsers(folder)
        if (own == null || folder == original(filesDir)) return null
        if (!original(filesDir).isDirectory) throw UserMessage("The original Windows folder is missing. Start a game with the original Proton first.")
        val to = generateSequence(1) { it + 1 }
            .map { File(original(filesDir), USERS_FROM + folder.name + if (it == 1) "" else "-$it") }.first { !it.exists() }
        Files.move(own.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
        return to
    }

    /** Deletes a prefix under files/containers without following links. Refuses one that has user files of its own. */
    fun delete(filesDir: File, folder: File) {
        require(folder.parentFile == File(filesDir, "containers") && NAME.matches(folder.name)) { "not an extra prefix: ${folder.path}" }
        val users = users(folder)
        if (users.exists() && !Files.isSymbolicLink(users.toPath())) throw UserMessage(
            "This Proton has its own folder with user files, maybe also saves. Nothing was deleted.")
        ContentManager.deleteTree(folder)
    }
}
