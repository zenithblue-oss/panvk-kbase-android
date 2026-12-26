// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** [expiresAt]: end of [access] in milliseconds since 1970. [name]: shown name of the account, "" if the store did not send it. */
class Tokens(val access: String, val refresh: String, val expiresAt: Long, val userId: String, val name: String = "")

/**
 * The sign-in tokens of the stores, encrypted with a key from the Android Keystore. In noBackupFilesDir: Android does not back
 * it up, and ContainerDocumentsProvider does not show it to other apps. There is no unencrypted fallback.
 */
object StoreTokens {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "panplay-stores"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val IV = 12

    private fun dir(ctx: Context) = File(ctx.noBackupFilesDir, "stores")
    private fun file(ctx: Context, store: String) = File(dir(ctx), "$store.bin")

    private fun key(): SecretKey? = KeyStore.getInstance(KEYSTORE).apply { load(null) }.getKey(ALIAS, null) as SecretKey?

    private fun newKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
        // No user authentication: a download may need a new token while the screen is off.
        init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
        )
    }.generateKey()

    /** Null: signed out, or the file cannot be opened. Such a file is deleted, and the user signs in again. */
    @Synchronized
    fun load(ctx: Context, store: String): Tokens? {
        val f = file(ctx, store)
        if (!f.isFile) return null
        return try {
            val j = JSONObject(String(open(key()!!, f.readBytes())))
            Tokens(j.getString("access"), j.getString("refresh"), j.getLong("expiresAt"), j.getString("userId"), j.optString("name"))
        } catch (_: Exception) { f.delete(); null }
    }

    @Synchronized
    fun save(ctx: Context, store: String, t: Tokens) {
        val plain = JSONObject().put("access", t.access).put("refresh", t.refresh).put("expiresAt", t.expiresAt).put("userId", t.userId).put("name", t.name)
        val sealed = seal(key() ?: newKey(), plain.toString().toByteArray())
        dir(ctx).mkdirs()
        val f = file(ctx, store)
        val tmp = File(f.path + ".tmp")
        FileOutputStream(tmp).use { it.write(sealed); it.fd.sync() }
        if (!tmp.renameTo(f)) { tmp.delete(); throw IOException("The sign-in could not be stored") }
    }

    @Synchronized
    fun delete(ctx: Context, store: String) {
        file(ctx, store).delete()
        File(file(ctx, store).path + ".tmp").delete() // left when the app died in save()
    }

    /** Tokens, account numbers and names of all stores, and what the last game got from Epic, for [Redact]. Never throws: an error here must not stop the session report. */
    fun secrets(ctx: Context): List<String> = try {
        (dir(ctx).listFiles { f -> f.name.endsWith(".bin") } ?: emptyArray())
            .mapNotNull { load(ctx, it.name.removeSuffix(".bin")) }.flatMap { listOf(it.access, it.refresh, it.userId, it.name) }
    } catch (_: Throwable) { emptyList<String>() } + EpicStart.last

    /** 12 bytes IV, then the AES/GCM text. The Keystore wants to make the IV itself. */
    internal fun seal(key: SecretKey, plain: ByteArray): ByteArray {
        val c = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key) }
        check(c.iv.size == IV)
        return c.iv + c.doFinal(plain)
    }

    internal fun open(key: SecretKey, sealed: ByteArray): ByteArray {
        val c = Cipher.getInstance(CIPHER).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, IV)) }
        return c.doFinal(sealed, IV, sealed.size - IV)
    }
}
