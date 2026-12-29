package com.lulabs.consolu.desktop.ssh

import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.data.Notifier
import com.lulabs.consolu.data.Sealed
import com.lulabs.consolu.data.VaultCipher
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Test helpers: an in-memory vault cipher and ssh-keygen (the reference tool; tests skip where it's missing). */
internal object KeyFixtures {
    const val PASS = "fixture-pass-1"

    class MemCipher : VaultCipher {
        override val keyAlias = "k15_memory_key"
        private var key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        override fun seal(plain: ByteArray, aad: ByteArray): Sealed {
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv)); c.updateAAD(aad)
            return Sealed(iv, c.doFinal(plain))
        }
        override fun open(sealed: Sealed, aad: ByteArray): ByteArray {
            val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed.iv)); c.updateAAD(aad)
            return c.doFinal(sealed.ciphertext)
        }
        override fun destroyKey() { key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() }
    }

    fun stores(dir: File) = AppStores(dir, Notifier { it.run() }, MemCipher(), "test")

    fun run(vararg cmd: String): Pair<Int, String> = try {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(60, TimeUnit.SECONDS)) { p.destroyForcibly(); -1 to "timeout" } else p.exitValue() to out
    } catch (e: Exception) { -1 to (e.message ?: "") }

    val hasKeygen: Boolean by lazy { keygenWorks() }

    private fun keygenWorks(): Boolean {
        val d = java.nio.file.Files.createTempDirectory("kg").toFile()
        return try { run("ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", File(d, "k").path).first == 0 } finally { d.deleteRecursively() }
    }

    /** ssh-keygen a key at [f] (with f.pub); [pass] "" = unencrypted; [pem] = classic PEM format. */
    fun keygen(f: File, type: String = "ed25519", pass: String = "", bits: Int? = null, pem: Boolean = false, comment: String = "fixture@test") {
        val args = arrayListOf("ssh-keygen", "-q", "-t", type)
        bits?.let { args += listOf("-b", it.toString()) }
        if (pem) args += listOf("-m", "PEM")
        args += listOf("-N", pass, "-C", comment, "-f", f.path)
        val (rc, out) = run(*args.toTypedArray())
        check(rc == 0) { "ssh-keygen failed: ${out.take(200)}" }
    }

    /** `ssh-keygen -l -E sha256` fingerprint of a key file. */
    fun fingerprint(f: File): String {
        val (rc, out) = run("ssh-keygen", "-l", "-E", "sha256", "-f", f.path)
        check(rc == 0)
        return out.trim().split(Regex("\\s+"))[1]
    }
}
