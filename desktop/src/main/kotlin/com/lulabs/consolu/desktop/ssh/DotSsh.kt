package com.lulabs.consolu.desktop.ssh

import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.lulabs.consolu.core.keys.KeyImportError
import com.lulabs.consolu.core.keys.KeyImportResult
import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.data.SshKeyStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64

/**
 * The user's own OpenSSH folder (`%USERPROFILE%\.ssh` on Windows, `~/.ssh` elsewhere) as a key source.
 *
 * Before 0.1.15 the app only knew the keys in its own store, and nothing ever looked at this folder, so a PC that
 * already had keys showed "No keys". [scan] lists the private keys in it (no secrets kept, nothing written);
 * [importInto] copies them into the app's encrypted key store through the same [SshKeys.import] path as Keys → Import
 * (a passphrase-protected file is decrypted once, with the passphrase the user types; the passphrase is never kept).
 * Duplicates are found by public-key fingerprint, against the store and within the folder.
 */
object DotSsh {
    const val MAX_FILE = 64 * 1024
    /** A folder with more entries than this is only read this far (a .ssh folder holds a handful). */
    const val MAX_ENTRIES = 400

    /** `%USERPROFILE%\.ssh` (Windows; falls back to user.home) or `$HOME/.ssh`. A test may point it elsewhere. */
    fun dir(): File {
        System.getProperty("consolu.sshDir")?.takeIf { it.isNotBlank() }?.let { return File(it) }
        val home = (if (isWindows()) System.getenv("USERPROFILE") else System.getenv("HOME"))?.takeIf { it.isNotBlank() }
            ?: System.getProperty("user.home")
        return File(home, ".ssh")
    }

    private fun isWindows() = System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)

    enum class Kind { KEY, ENCRYPTED, SKIPPED }

    /** Why a key-looking file wasn't imported. */
    enum class Skip { DSA, UNSUPPORTED, DUPLICATE, ALREADY_SAVED, WRONG_FORMAT }

    /**
     * One private-key file. [publicFingerprint] = known without decrypting (from the `.pub` twin or the openssh-key-v1
     * header); null when only the key itself can tell. [comment] = the `.pub` comment when there is one.
     */
    class Candidate(val file: File, val kind: Kind, val format: String, val publicFingerprint: String?, val comment: String, val skip: Skip? = null) {
        val name: String get() = file.name
        override fun toString() = "Candidate($name $kind $format${skip?.let { " $it" } ?: ""})"
    }

    /** Names never read (config, known hosts, public halves …). */
    fun ignoredName(n: String): Boolean {
        val l = n.lowercase()
        return l == "config" || l.startsWith("known_hosts") || l.startsWith("authorized_keys") || l.endsWith(".pub") ||
            l == "environment" || l.startsWith(".") || l.endsWith(".bak") || l.endsWith(".old") || l.endsWith(".tmp") || l.endsWith(".lock")
    }

    /** The private keys in [dir], in a stable order (id_ed25519, id_ecdsa, id_rsa first, then by name). Never throws. */
    fun scan(dir: File = dir()): List<Candidate> {
        val files = try { dir.listFiles()?.take(MAX_ENTRIES) } catch (_: Exception) { null } ?: return emptyList()
        val out = ArrayList<Candidate>()
        for (f in files) {
            try {
                if (!f.isFile || ignoredName(f.name)) continue
                val len = f.length()
                if (len <= 0 || len > MAX_FILE) continue
                val bytes = f.readBytes()
                try { classify(f, bytes)?.let { out.add(it) } } finally { bytes.fill(0) }
            } catch (_: Exception) { }
        }
        val order = listOf("id_ed25519", "id_ecdsa", "id_rsa")
        return out.sortedWith(compareBy({ order.indexOf(it.name).let { i -> if (i < 0) 99 else i } }, { it.name.lowercase() }))
    }

    /** null = not a private key file at all (random text, a script …): never mentioned. */
    internal fun classify(f: File, bytes: ByteArray): Candidate? {
        val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1)
        val text = head.trimStart()
        val ppk = text.startsWith("PuTTY-User-Key-File-")
        val pem = Regex("-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----").containsMatchIn(head)
        if (!ppk && !pem) return null
        val pub = pubOf(f)
        if (text.contains("BEGIN DSA PRIVATE KEY") || (ppk && text.lineSequence().first().contains("ssh-dss"))) {
            return Candidate(f, Kind.SKIPPED, "dsa", pub?.first, pub?.second ?: "", Skip.DSA)
        }
        val format = if (ppk) "putty" else SshKeys.detectFormatPublic(String(bytes, Charsets.ISO_8859_1)) ?: "pem"
        val encrypted = when {
            ppk -> Regex("(?m)^Encryption:\\s*(\\S+)").find(head)?.groupValues?.get(1)?.lowercase()?.let { it != "none" } ?: false
            format == "openssh-v1" -> opensshCipher(bytes)?.let { it != "none" } ?: false
            else -> format.endsWith("-enc")
        }
        val fp = pub?.first ?: (if (format == "openssh-v1") opensshPublicBlob(bytes)?.let { SshKeys.fingerprint(it) } else null)
        return Candidate(f, if (encrypted) Kind.ENCRYPTED else Kind.KEY, format, fp, pub?.second ?: "")
    }

    /** `name.pub` next to the key: fingerprint + comment. */
    private fun pubOf(f: File): Pair<String, String>? = try {
        val p = File(f.parentFile, f.name + ".pub")
        if (p.isFile && p.length() in 1..MAX_FILE) {
            SshKeys.parsePublicLine(p.readText().lineSequence().firstOrNull { it.isNotBlank() } ?: "")?.let { SshKeys.fingerprint(it.second) to it.third.trim() }
        } else null
    } catch (_: Exception) { null }

    /** The openssh-key-v1 body (after base64), or null. */
    private fun opensshBody(bytes: ByteArray): ByteArray? {
        val s = String(bytes, Charsets.ISO_8859_1)
        val b = s.substringAfter("-----BEGIN OPENSSH PRIVATE KEY-----", "").substringBefore("-----END", "")
        if (b.isBlank()) return null
        val raw = try { Base64.getMimeDecoder().decode(b.trim()) } catch (_: Exception) { return null }
        val magic = "openssh-key-v1\u0000".toByteArray(Charsets.ISO_8859_1)
        if (raw.size < magic.size || !raw.copyOfRange(0, magic.size).contentEquals(magic)) return null
        return raw
    }

    private class Rd(val b: ByteArray, var o: Int) {
        fun u32(): Int { require(o + 4 <= b.size); val v = ((b[o].toInt() and 0xff) shl 24) or ((b[o + 1].toInt() and 0xff) shl 16) or ((b[o + 2].toInt() and 0xff) shl 8) or (b[o + 3].toInt() and 0xff); o += 4; return v }
        fun str(): ByteArray { val n = u32(); require(n in 0..(b.size - o)); val r = b.copyOfRange(o, o + n); o += n; return r }
    }

    /** "none" / "aes256-ctr" … of an openssh-key-v1 file. */
    internal fun opensshCipher(bytes: ByteArray): String? = try {
        val raw = opensshBody(bytes) ?: null
        raw?.let { String(Rd(it, 15).str(), Charsets.US_ASCII) }
    } catch (_: Exception) { null }

    /** The (always unencrypted) public key blob in an openssh-key-v1 header. */
    internal fun opensshPublicBlob(bytes: ByteArray): ByteArray? = try {
        val raw = opensshBody(bytes)
        if (raw == null) null else {
            val r = Rd(raw, 15)
            r.str(); r.str(); r.str() // cipher, kdf, kdf options
            if (r.u32() < 1) null else r.str().takeIf { it.size > 8 }
        }
    } catch (_: Exception) { null }

    // ------------------------------------------------------------------------------------------------ import

    /** What one run did, for the notice / the Keys screen card. Names only, never key material. */
    class Report(
        val added: List<String>,
        /** Passphrase-protected files not imported yet (the UI asks for each passphrase). */
        val locked: List<Candidate>,
        /** name → why. */
        val skipped: List<Pair<String, Skip>>,
    ) {
        val foundAny: Boolean get() = added.isNotEmpty() || locked.isNotEmpty() || skipped.isNotEmpty()
    }

    /**
     * Imports every unencrypted key of [candidates] that isn't saved yet (by fingerprint). Encrypted ones are returned
     * in [Report.locked] unless already saved. Each key is saved under its file name, so an ssh_config `IdentityFile`
     * matches it ([com.lulabs.consolu.core.power.SshConfigImport]).
     */
    fun importInto(keys: SshKeyStore, candidates: List<Candidate> = scan()): Report {
        val added = ArrayList<String>()
        val locked = ArrayList<Candidate>()
        val skipped = ArrayList<Pair<String, Skip>>()
        val seen = HashSet<String>()
        for (c in candidates) {
            if (c.kind == Kind.SKIPPED) { skipped += c.name to (c.skip ?: Skip.UNSUPPORTED); continue }
            val fp = c.publicFingerprint
            if (fp != null) {
                if (!seen.add(fp)) { skipped += c.name to Skip.DUPLICATE; continue }
                if (keys.byFingerprint(fp) != null) { skipped += c.name to Skip.ALREADY_SAVED; continue }
            }
            if (c.kind == Kind.ENCRYPTED) { locked += c; continue }
            when (val r = importOne(keys, c, null)) {
                is One.Added -> { if (r.existed) skipped += c.name to Skip.ALREADY_SAVED else { added += r.name; seen.add(r.fingerprint) } }
                is One.Duplicate -> skipped += c.name to Skip.DUPLICATE
                One.NeedsPassphrase -> locked += c
                One.WrongPassphrase -> locked += c
                is One.Failed -> skipped += c.name to r.skip
            }
        }
        return Report(added, locked, skipped)
    }

    sealed class One {
        class Added(val name: String, val fingerprint: String, val existed: Boolean) : One()
        class Duplicate(val name: String) : One()
        object NeedsPassphrase : One()
        object WrongPassphrase : One()
        class Failed(val skip: Skip, val error: KeyImportError?) : One()
    }

    /** Reads [c] again and imports it ([passphrase] for an encrypted file; zeroed here). */
    fun importOne(keys: SshKeyStore, c: Candidate, passphrase: CharArray?): One {
        val bytes = try { c.file.readBytes() } catch (_: Exception) { passphrase?.fill('\u0000'); return One.Failed(Skip.UNSUPPORTED, null) }
        try {
            return importBytes(keys, c.name, bytes, c.format == "putty", passphrase)
        } finally { bytes.fill(0); passphrase?.fill('\u0000') }
    }

    internal fun importBytes(keys: SshKeyStore, name: String, bytes: ByteArray, putty: Boolean, passphrase: CharArray?): One {
        val openssh: ByteArray = if (putty) when (val p = puttyToOpenSsh(bytes, passphrase)) {
            is Ppk.Ok -> p.bytes
            Ppk.NeedsPassphrase -> return One.NeedsPassphrase
            Ppk.Wrong -> return One.WrongPassphrase
            Ppk.Failed -> return One.Failed(Skip.UNSUPPORTED, null)
        } else bytes
        try {
            return when (val r = SshKeys.import(openssh, if (putty) null else passphrase)) {
                is KeyImportResult.Ok -> {
                    val fp = r.material.fingerprint
                    val before = keys.byFingerprint(fp)
                    val e = keys.add(r.material, name, "imported", r.hadPassphrase || putty && passphrase != null)
                    One.Added(e.name, fp, before != null)
                }
                is KeyImportResult.NeedsPassphrase -> One.NeedsPassphrase
                KeyImportResult.WrongPassphrase -> One.WrongPassphrase
                is KeyImportResult.Unsupported -> One.Failed(
                    when (r.error) { KeyImportError.DSA_UNSUPPORTED -> Skip.DSA; KeyImportError.UNKNOWN_FORMAT, KeyImportError.PUBLIC_KEY_ONLY -> Skip.WRONG_FORMAT; else -> Skip.UNSUPPORTED },
                    r.error,
                )
            }
        } finally { if (putty) openssh.fill(0) }
    }

    private sealed class Ppk {
        class Ok(val bytes: ByteArray) : Ppk()
        object NeedsPassphrase : Ppk()
        object Wrong : Ppk()
        object Failed : Ppk()
    }

    /** PuTTY .ppk (v2 / v3) → an unencrypted openssh-key-v1 file, through JSch's own PuTTY reader. */
    private fun puttyToOpenSsh(bytes: ByteArray, passphrase: CharArray?): Ppk {
        val kp = try { KeyPair.load(JSch(), bytes, null) } catch (_: Exception) { return Ppk.Failed } catch (_: OutOfMemoryError) { return Ppk.Failed }
        try {
            if (kp.isEncrypted) {
                if (passphrase == null || passphrase.isEmpty()) return Ppk.NeedsPassphrase
                val pb = String(passphrase).toByteArray(Charsets.UTF_8)
                val ok = try { kp.decrypt(pb) } catch (_: Exception) { false } finally { pb.fill(0) }
                if (!ok) return Ppk.Wrong
            }
            val out = ByteArrayOutputStream()
            kp.writeOpenSSHv1PrivateKey(out, null)
            return Ppk.Ok(out.toByteArray())
        } catch (_: Exception) {
            return Ppk.Failed
        } finally { kp.dispose() }
    }

    /** The key a new host should use by default: `id_ed25519` from .ssh, else the only key, else null. */
    fun defaultKeyId(keys: SshKeyStore): String? {
        val all = keys.all()
        return (all.firstOrNull { it.name.equals("id_ed25519", ignoreCase = true) } ?: all.singleOrNull())?.id
    }

    /**
     * The key for a host form that is filled for you (Hosts -> Found on your network -> Add): `id_ed25519` when it's
     * saved, else the newest key, else null. Same first pick as [defaultKeyId], so both forms agree when id_ed25519 exists.
     */
    fun preferredKeyId(keys: SshKeyStore): String? {
        val all = keys.all()
        return (all.firstOrNull { it.name.equals("id_ed25519", ignoreCase = true) } ?: keys.newest().firstOrNull())?.id
    }
}

/** [SshKeys.detectFormat] is internal to the shared module; the same markers, for the scanner. */
private fun SshKeys.detectFormatPublic(text: String): String? = when {
    text.contains("-----BEGIN OPENSSH PRIVATE KEY-----") -> "openssh-v1"
    text.contains("-----BEGIN RSA PRIVATE KEY-----") -> if (text.contains("Proc-Type: 4,ENCRYPTED")) "pkcs1-rsa-enc" else "pkcs1-rsa"
    text.contains("-----BEGIN EC PRIVATE KEY-----") -> if (text.contains("Proc-Type: 4,ENCRYPTED")) "sec1-ec-enc" else "sec1-ec"
    text.contains("-----BEGIN ENCRYPTED PRIVATE KEY-----") -> "pkcs8-enc"
    text.contains("-----BEGIN PRIVATE KEY-----") -> "pkcs8"
    else -> null
}
