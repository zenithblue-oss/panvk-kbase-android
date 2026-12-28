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
    private const val COPY_BUFFER_BYTES = 128 * 1024
    private const val ELF_CHECK_BYTES = 20
    private const val MIN_ELF64_HEADER_BYTES = 64L
    private val GLIBC_NEEDLE = "libc.so.6".toByteArray(Charsets.US_ASCII)

    sealed class Result {
        data class Ok(val displayName: String, val size: Long, val sha256: String) : Result()
        data class Error(val message: String) : Result()
    }

    fun isDebuggable(ctx: Context): Boolean =
        (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /** ELF64, little endian, ET_DYN, EM_AARCH64 (first 20 bytes). */
    private fun isAarch64ElfHeader(h: ByteArray): Boolean =
        h[0] == 0x7f.toByte() && h[1] == 'E'.code.toByte() && h[2] == 'L'.code.toByte() && h[3] == 'F'.code.toByte() &&
            h[4] == 2.toByte() && h[5] == 1.toByte() && h[16] == 3.toByte() && h[17] == 0.toByte() &&
            h[18] == 183.toByte() && h[19] == 0.toByte()

    /**
     * Streams [input] into an app-private temp file in a single 128 KiB pass while
     * checking the ELF64 LE ET_DYN EM_AARCH64 header fail-fast, scanning for "libc.so.6"
     * with zero extra heap allocation, and computing SHA-256, then atomically renames
     * to files/imported/libimported.so.
     */
    fun installFromStream(input: InputStream, filesDir: File, displayName: String = IMPORTED_SO): Result {
        val importedDir = File(filesDir, IMPORTED_DIR).apply { mkdirs() }
        val destFile = File(importedDir, IMPORTED_SO)
        val tmpFile = File(importedDir, IMPORTED_TMP)
        try {
            if (tmpFile.exists()) tmpFile.delete()
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(COPY_BUFFER_BYTES)
            val header = ByteArray(ELF_CHECK_BYTES)
            var headerRead = 0
            var headerChecked = false
            var glibcMatch = 0
            val firstNeedle = GLIBC_NEEDLE[0]
            var totalBytes = 0L
            FileOutputStream(tmpFile).use { output ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    totalBytes += n
                    if (totalBytes > MAX_DRIVER_BYTES) {
                        return Result.Error("Driver file exceeds maximum allowed size ($MAX_DRIVER_BYTES bytes).")
                    }
                    if (!headerChecked) {
                        val take = minOf(n, ELF_CHECK_BYTES - headerRead)
                        System.arraycopy(buf, 0, header, headerRead, take)
                        headerRead += take
                        if (headerRead == ELF_CHECK_BYTES) {
                            if (!isAarch64ElfHeader(header)) {
                                return Result.Error("Not an aarch64 ELF .so (expected ELF64 LE ET_DYN EM_AARCH64). Import rejected.")
                            }
                            headerChecked = true
                        }
                    }
                    // 'l' does not repeat in "libc.so.6", so mismatch fallback is always 0 or 1.
                    for (i in 0 until n) {
                        val b = buf[i]
                        glibcMatch = when {
                            b == GLIBC_NEEDLE[glibcMatch] -> glibcMatch + 1
                            b == firstNeedle -> 1
                            else -> 0
                        }
                        if (glibcMatch == GLIBC_NEEDLE.size) {
                            return Result.Error("${DriverUpdate.GLIBC_MSG} Import rejected.")
                        }
                    }
                    md.update(buf, 0, n)
                    output.write(buf, 0, n)
                }
                output.flush()
            }
            if (totalBytes < MIN_ELF64_HEADER_BYTES || !headerChecked) {
                return Result.Error("Not an aarch64 ELF .so (expected ELF64 LE ET_DYN EM_AARCH64). Import rejected.")
            }
            if (!tmpFile.renameTo(destFile)) {
                return Result.Error("Could not store imported driver atomically.")
            }
            val shaHex = md.digest().joinToString("") { "%02x".format(it) }
            return Result.Ok(displayName, totalBytes, shaHex)
        } catch (e: Exception) {
            return Result.Error("Import failed: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            tmpFile.delete()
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
            if (e.errno == OsConstants.ENOENT) {
                return Result.Error("import_so file not found: $canonical")
            }
            return Result.Error("import_so stat failed for $rawPath: ${e.message ?: e.javaClass.simpleName}")
        }
        if (!canonical.canRead()) {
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
