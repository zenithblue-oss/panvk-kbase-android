// SPDX-License-Identifier: MIT
package dev.zenithblue.panvktest

import android.content.Context
import android.content.pm.ApplicationInfo
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest

/**
 * Shared atomic installer for the "Imported .so" slot (files/imported/libimported.so)
 * and debug-only intent import helper (`--es import_so <path>`).
 */
object DriverImport {
    const val IMPORTED_DIR = "imported"
    const val IMPORTED_SO = "libimported.so"
    const val IMPORTED_TMP = "libimported.so.tmp"
    const val MAX_DRIVER_BYTES = 256L * 1024 * 1024
    private const val MIN_ELF64_HEADER_BYTES = 64L

    sealed class Result {
        data class Ok(val destFile: File, val displayName: String, val size: Long, val sha256: String) : Result()
        data class Error(val message: String) : Result()
    }

    fun isDebuggable(ctx: Context): Boolean =
        (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /**
     * Copies [input] to a temporary file under app-private files/imported/, validates
     * ELF64 LE ET_DYN EM_AARCH64 and non-glibc on that private copy (avoiding TOCTOU),
     * then atomically replaces libimported.so.
     */
    fun installFromStream(input: InputStream, filesDir: File, displayName: String = IMPORTED_SO): Result {
        val importedDir = File(filesDir, IMPORTED_DIR).apply { mkdirs() }
        val destFile = File(importedDir, IMPORTED_SO)
        val tmpFile = File(importedDir, IMPORTED_TMP)
        try {
            if (tmpFile.exists()) tmpFile.delete()
            val md = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L
            FileOutputStream(tmpFile).use { output ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    totalBytes += n
                    if (totalBytes > MAX_DRIVER_BYTES) {
                        tmpFile.delete()
                        return Result.Error("Driver file exceeds maximum allowed size ($MAX_DRIVER_BYTES bytes).")
                    }
                    md.update(buf, 0, n)
                    output.write(buf, 0, n)
                }
                output.flush()
                output.fd.sync()
            }
            if (totalBytes < MIN_ELF64_HEADER_BYTES || !DriverUpdate.isAarch64So(tmpFile)) {
                tmpFile.delete()
                return Result.Error("Not an aarch64 ELF .so (expected ELF64 LE ET_DYN EM_AARCH64). Import rejected.")
            }
            if (DriverUpdate.isGlibcSo(tmpFile)) {
                tmpFile.delete()
                return Result.Error("${DriverUpdate.GLIBC_MSG} Import rejected.")
            }
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.delete()
                return Result.Error("Could not store imported driver atomically.")
            }
            val shaHex = md.digest().joinToString("") { "%02x".format(it) }
            return Result.Ok(destFile, displayName, totalBytes, shaHex)
        } catch (e: Exception) {
            tmpFile.delete()
            return Result.Error("Import failed: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            if (tmpFile.exists()) tmpFile.delete()
        }
    }

    /**
     * Imports a driver `.so` referenced by the debug-only `import_so` intent extra.
     * Only regular, non-symlink files inside the app's external files directory are accepted.
     */
    fun importFromExternal(ctx: Context, rawPath: String?): Result {
        if (!isDebuggable(ctx)) {
            return Result.Error("import_so is only allowed in debuggable builds.")
        }
        if (rawPath.isNullOrBlank()) {
            return Result.Error("import_so path is missing or empty")
        }
        if (rawPath.any { it == '\u0000' || it == '\n' || it == '\r' }) {
            return Result.Error("import_so path contains invalid characters")
        }
        if (rawPath.split('/', '\\').any { it == ".." }) {
            return Result.Error("import_so path must not contain '..'")
        }
        val extDir = ctx.getExternalFilesDir(null)
            ?: return Result.Error("App external files directory is unavailable")
        val extCanonical = try {
            extDir.canonicalFile
        } catch (e: Exception) {
            return Result.Error("Could not resolve external files directory: ${e.message ?: e.javaClass.simpleName}")
        }
        val extPrefix = extCanonical.path.trimEnd(File.separatorChar) + File.separator
        val candidate = if (File(rawPath).isAbsolute) File(rawPath) else File(extDir, rawPath)
        val canonical = try {
            candidate.canonicalFile
        } catch (e: Exception) {
            return Result.Error("Could not resolve import_so path '$rawPath': ${e.message ?: e.javaClass.simpleName}")
        }
        if (!canonical.path.startsWith(extPrefix)) {
            return Result.Error("import_so path must be inside $extCanonical (got $rawPath)")
        }
        if (!candidate.exists()) {
            return Result.Error("import_so file not found: $canonical")
        }
        try {
            val st = Os.lstat(candidate.path)
            if (OsConstants.S_ISLNK(st.st_mode)) {
                return Result.Error("import_so target must not be a symlink: $rawPath")
            }
            if (!OsConstants.S_ISREG(st.st_mode)) {
                return Result.Error("import_so target is not a regular file: $rawPath")
            }
            var dir = candidate.parentFile
            while (dir != null && dir.canonicalFile.path.startsWith(extPrefix)) {
                val dst = Os.lstat(dir.path)
                if (OsConstants.S_ISLNK(dst.st_mode)) {
                    return Result.Error("import_so path must not traverse a symlink: ${dir.path}")
                }
                dir = dir.parentFile
            }
        } catch (e: ErrnoException) {
            return Result.Error("import_so stat failed for $rawPath: ${e.message ?: e.javaClass.simpleName}")
        }
        if (!canonical.isFile || !canonical.canRead()) {
            return Result.Error("import_so file is not readable: $canonical")
        }
        return try {
            canonical.inputStream().use { input ->
                installFromStream(input, ctx.filesDir, canonical.name)
            }
        } catch (e: Exception) {
            Result.Error("Could not open import_so file '$canonical': ${e.message ?: e.javaClass.simpleName}")
        }
    }
}
