package com.lulabs.consolu.desktop.platform

import com.lulabs.consolu.data.AtomicFiles
import com.lulabs.consolu.data.Sealed
import com.lulabs.consolu.data.VaultCipher
import com.sun.jna.platform.win32.Crypt32Util
import com.sun.jna.platform.win32.WinCrypt
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The Vault's cipher on the desktop. Same contract as Android's KeystoreVaultCipher: AES-256-GCM, a fresh 12-byte IV per
 * item, 128-bit tag appended, the caller's AAD bound in. The 32-byte AES key itself never sits on disk in the clear:
 * [KeyWrap] protects it (Windows: DPAPI, current-user scope, with an app-specific entropy; dev hosts: a 0600 file).
 * The wrapped key lives next to vault.json (`vault.key`); [destroyKey] deletes it (Erase all / Reset Vault).
 */
abstract class AesGcmVaultCipher(private val keyFile: File, private val wrap: KeyWrap) : VaultCipher {
    interface KeyWrap {
        fun protect(key: ByteArray): ByteArray
        fun unprotect(blob: ByteArray): ByteArray
    }

    private val rnd = SecureRandom()
    private val lock = Any()
    private var key: ByteArray? = null

    private fun key(): ByteArray = synchronized(lock) {
        key?.let { return it }
        val k = if (keyFile.exists()) { val blob = keyFile.readBytes(); try { wrap.unprotect(blob) } finally { blob.fill(0) } } else {
            val fresh = ByteArray(32).also { rnd.nextBytes(it) }
            val blob = wrap.protect(fresh)
            AtomicFiles.write(keyFile, blob)
            restrict(keyFile)
            fresh
        }
        if (k.size != 32) { k.fill(0); throw IllegalStateException("vault key has the wrong size") }
        key = k
        k
    }

    override fun seal(plain: ByteArray, aad: ByteArray): Sealed {
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key(), "AES"), GCMParameterSpec(128, iv))
        c.updateAAD(aad)
        return Sealed(iv, c.doFinal(plain))
    }

    override fun open(sealed: Sealed, aad: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key(), "AES"), GCMParameterSpec(128, sealed.iv))
        c.updateAAD(aad)
        return c.doFinal(sealed.ciphertext)
    }

    override fun destroyKey() {
        synchronized(lock) {
            key?.fill(0)
            key = null
            if (keyFile.exists()) keyFile.delete()
        }
    }

    private fun restrict(f: File) {
        try { Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString("rw-------")) } catch (_: Throwable) { }
    }
}

/** Windows: the vault key is wrapped with DPAPI (CryptProtectData, current user, app entropy). */
class DpapiVaultCipher(dir: File) : AesGcmVaultCipher(File(dir, "vault.key"), Dpapi) {
    override val keyAlias: String = "dpapi:consolu_vault_v1"

    object Dpapi : KeyWrap {
        /** App-specific entropy: another app running as the same user can't unwrap the key without knowing it. */
        private val ENTROPY = "Lu Labs/Consolu/vault-key/v1".toByteArray(Charsets.UTF_8)
        /** Never let DPAPI show a prompt (a background unwrap must fail, not block on a dialog). */
        private val FLAGS: Int = WinCrypt.CRYPTPROTECT_UI_FORBIDDEN
        override fun protect(key: ByteArray): ByteArray = Crypt32Util.cryptProtectData(key, ENTROPY, FLAGS, "Consolu vault key", null)
        override fun unprotect(blob: ByteArray): ByteArray = Crypt32Util.cryptUnprotectData(blob, ENTROPY, FLAGS, null)
    }
}

/**
 * DEV ONLY (Linux / macOS dev hosts and JVM tests): the vault key is a plain 0600 file. Never used on Windows
 * ([VaultCiphers.forThisOs]).
 */
class DevFileVaultCipher(dir: File) : AesGcmVaultCipher(File(dir, "vault.devkey"), Plain) {
    override val keyAlias: String = "devfile:consolu_vault_v1"

    object Plain : KeyWrap {
        override fun protect(key: ByteArray): ByteArray = key.copyOf()
        override fun unprotect(blob: ByteArray): ByteArray = blob.copyOf()
    }
}

object VaultCiphers {
    fun forThisOs(dir: File): VaultCipher = if (Platform.isWindows) DpapiVaultCipher(dir) else DevFileVaultCipher(dir)
}
