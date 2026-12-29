package com.lulabs.consolu.desktop.platform

import com.lulabs.consolu.data.Sealed
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.nio.file.Files

class VaultCipherTest {
    private fun tmp() = Files.createTempDirectory("consolu-vc").toFile().also { it.deleteOnExit() }

    @Test fun devCipherRoundTripAndKeyReuse() {
        val dir = tmp()
        val c = DevFileVaultCipher(dir)
        val s = c.seal("secret".toByteArray(), "aad".toByteArray())
        assertEquals(12, s.iv.size)
        assertArrayEquals("secret".toByteArray(), c.open(s, "aad".toByteArray()))
        // A new instance on the same dir reads the same key.
        assertArrayEquals("secret".toByteArray(), DevFileVaultCipher(dir).open(s, "aad".toByteArray()))
        assertTrue(c.keyAlias.startsWith("devfile:"))
    }

    @Test fun wrongAadOrTamperFails() {
        val c = DevFileVaultCipher(tmp())
        val s = c.seal("secret".toByteArray(), "a".toByteArray())
        try { c.open(s, "b".toByteArray()); fail() } catch (_: Exception) { }
        val bad = Sealed(s.iv, s.ciphertext.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() })
        try { c.open(bad, "a".toByteArray()); fail() } catch (_: Exception) { }
    }

    @Test fun destroyKeyMakesOldItemsUnreadable() {
        val dir = tmp()
        val c = DevFileVaultCipher(dir)
        val s = c.seal("x".toByteArray(), ByteArray(0))
        c.destroyKey()
        try { DevFileVaultCipher(dir).open(s, ByteArray(0)); fail() } catch (_: Exception) { }
    }

    @Test fun nonWindowsUsesDevCipher() {
        assumeTrue(!Platform.isWindows)
        assertTrue(VaultCiphers.forThisOs(tmp()) is DevFileVaultCipher)
    }

    @Test fun dpapiRoundTripOnWindows() {
        assumeTrue(Platform.isWindows)
        val dir = tmp()
        val c = VaultCiphers.forThisOs(dir)
        assertTrue(c is DpapiVaultCipher)
        val s = c.seal("secret".toByteArray(), "aad".toByteArray())
        assertArrayEquals("secret".toByteArray(), DpapiVaultCipher(dir).open(s, "aad".toByteArray()))
    }
}
