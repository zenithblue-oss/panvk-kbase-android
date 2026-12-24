// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator

/** With a normal AES key: the Android Keystore does not exist in JVM tests. */
class StoreTokensTest {
    private fun newKey() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val key = newKey()
    private val plain = "{\"access\":\"made up\"}".toByteArray()

    @Test fun opensWhatItSealed() = assertArrayEquals(plain, StoreTokens.open(key, StoreTokens.seal(key, plain)))

    @Test fun neverTheSameBytes() {
        val a = StoreTokens.seal(key, plain)
        assertFalse(a.contentEquals(StoreTokens.seal(key, plain)))
        assertFalse("made up" in String(a, Charsets.ISO_8859_1))
    }

    @Test fun damagedOrForeign() {
        val sealed = StoreTokens.seal(key, plain)
        for (i in sealed.indices) {
            val bad = sealed.clone().also { it[i] = (it[i] + 1).toByte() }
            assertThrows("byte $i", GeneralSecurityException::class.java) { StoreTokens.open(key, bad) }
        }
        assertThrows(GeneralSecurityException::class.java) { StoreTokens.open(newKey(), sealed) }
        assertThrows(Exception::class.java) { StoreTokens.open(key, ByteArray(3)) }
    }
}
