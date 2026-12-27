package dev.zenithblue.panvklauncher

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption

/** Document ids and files of [base] (canonical). Nothing here leaves [base] through a link. */
internal class ContainerFiles(private val base: File) {
    fun file(id: String): File {
        val f = if (id == "root") base else File(base, id).canonicalFile
        if (f != base && !f.path.startsWith(base.path + File.separator)) throw SecurityException("outside container: $id")
        if (!f.exists() && f != base) throw FileNotFoundException(id)
        return f
    }

    fun id(f: File) = if (f == base) "root" else f.path.removePrefix(base.path + File.separator)

    fun children(id: String): List<File> = file(id).listFiles()?.sortedBy { it.name }.orEmpty()

    /** For delete and rename. file() gives the target of a link: for "c:" that is drive_c. */
    private fun own(id: String): File {
        if (Files.isSymbolicLink(File(base, id).toPath())) throw SecurityException("link: $id")
        return file(id).also { if (it == base) throw SecurityException("root") }
    }

    /** Does not follow links: dosdevices has links to Download, the shared storage and /. */
    fun delete(id: String) {
        val f = own(id)
        // The only error that Android passes on to the Files app. Files.walk() also throws UncheckedIOException.
        try { ContentManager.deleteTree(f) } catch (e: Exception) { throw FileNotFoundException(e.message) }
    }

    /** Never uses a file that is there already: takes the next free name, "save (1).dat", as Android's own providers do. */
    fun create(parentId: String, name: String, folder: Boolean): String {
        val parent = file(parentId)
        val want = name.substringAfterLast('/')
        val dot = if (folder) -1 else want.lastIndexOf('.')
        val end = if (dot > 0) dot else want.length
        var n = 0
        while (true) {
            val f = File(parent, if (n == 0) want else want.substring(0, end) + " ($n)" + want.substring(end))
            val made = try { if (folder) f.mkdir() else f.createNewFile() } catch (e: IOException) { throw FileNotFoundException(e.message) }
            if (made) return this.id(f)
            if (!Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS)) throw FileNotFoundException("$want could not be created")
            n++
        }
    }

    fun rename(id: String, name: String): String {
        val f = own(id)
        val n = File(f.parentFile, name.substringAfterLast('/'))
        // renameTo() would overwrite a file without a word.
        if (Files.exists(n.toPath(), LinkOption.NOFOLLOW_LINKS)) throw FileNotFoundException("$name is there already")
        if (!f.renameTo(n)) throw FileNotFoundException(name)
        return this.id(n.canonicalFile)
    }
}

/** Exposes filesDir/container (Wine prefix etc.) to the system Files app via SAF. Root doc id = "root". */
class ContainerDocumentsProvider : DocumentsProvider() {
    private val base: File by lazy { File(context!!.filesDir, "container").also { it.mkdirs() }.canonicalFile }

    private val files by lazy { ContainerFiles(base) }
    private fun file(id: String) = files.file(id)
    private fun id(f: File) = files.id(f)

    private fun row(c: MatrixCursor, f: File) {
        val dir = f.isDirectory
        var flags = Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
        if (dir) flags = flags or Document.FLAG_DIR_SUPPORTS_CREATE else flags = flags or Document.FLAG_SUPPORTS_WRITE
        c.newRow().add(Document.COLUMN_DOCUMENT_ID, id(f))
            .add(Document.COLUMN_DISPLAY_NAME, if (f == base) Lang.s(R.string.files_root) else f.name)
            .add(Document.COLUMN_SIZE, if (dir) null else f.length())
            .add(Document.COLUMN_LAST_MODIFIED, f.lastModified())
            .add(Document.COLUMN_FLAGS, flags)
            .add(Document.COLUMN_MIME_TYPE, if (dir) Document.MIME_TYPE_DIR else mime(f))
    }

    private fun mime(f: File) =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream"

    override fun onCreate(): Boolean {
        Lang.init(context!!)
        return true
    }

    /** Here because the app has no Application class of its own, and a provider lives as long as the process. */
    override fun onTrimMemory(level: Int) = Covers.trim()

    override fun queryRoots(projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_TITLE, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_FLAGS, Root.COLUMN_ICON)).apply {
            newRow().add(Root.COLUMN_ROOT_ID, "container").add(Root.COLUMN_TITLE, Lang.s(R.string.files_root))
                .add(Root.COLUMN_DOCUMENT_ID, "root")
                .add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE or Root.FLAG_LOCAL_ONLY)
                .add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
        }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: DOC_COLS).also { row(it, file(documentId)) }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor =
        MatrixCursor(projection ?: DOC_COLS).also { c ->
            files.children(parentDocumentId).forEach { row(c, it) }
        }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(documentId), ParcelFileDescriptor.parseMode(mode))

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String =
        files.create(parentDocumentId, displayName, mimeType == Document.MIME_TYPE_DIR)

    override fun deleteDocument(documentId: String) = files.delete(documentId)

    override fun renameDocument(documentId: String, displayName: String): String = files.rename(documentId, displayName)

    override fun isChildDocument(parentDocumentId: String, documentId: String) =
        runCatching { file(documentId).path.startsWith(file(parentDocumentId).path) }.getOrDefault(false)

    companion object {
        const val AUTHORITY = "dev.zenithblue.panvklauncher.documents" // as in the manifest
        private val DOC_COLS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS, Document.COLUMN_MIME_TYPE
        )
    }
}
