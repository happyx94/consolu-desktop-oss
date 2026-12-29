package com.lulabs.consolu.desktop.ssh

import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.KeyEntry
import com.lulabs.consolu.core.model.KeyType
import com.lulabs.consolu.data.VaultKind
import com.lulabs.consolu.desktop.i18n.I18n
import com.lulabs.consolu.desktop.ui.keys.keyInstallMessage
import com.lulabs.consolu.service.ConnectFailure
import com.lulabs.consolu.service.ExecOutput
import com.lulabs.consolu.service.FailureCause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** Keys → Install on host: outcome parsing, messages, the host switch, and the real script under a local sh. */
class KeyInstallTest {
    private fun out(stdout: String, code: Int?, stderr: String = "", timedOut: Boolean = false) =
        ExecOutput(stdout.toByteArray(), stderr.toByteArray(), code, null, timedOut, false)

    private fun key(id: String = "k1"): KeyEntry {
        val m = SshKeys.generate(KeyType.ED25519, "unit@test", null)
        return KeyEntry(id = id, name = "unit", type = KeyType.ED25519, bits = 256, publicKeyOpenSsh = m.publicLine,
            fingerprint = "SHA256:x", createdAt = 1, vaultRef = "v")
    }

    @Test fun parsesOutcomes() {
        assertEquals(KeyInstall.Outcome.Added, KeyInstall.parse(out("consolu: key installed\n", 0), null))
        assertEquals(KeyInstall.Outcome.AlreadyThere, KeyInstall.parse(out("consolu: key already installed\n", 0), null))
        // a motd / profile line before the mark doesn't matter
        assertEquals(KeyInstall.Outcome.Added, KeyInstall.parse(out("Welcome!\nconsolu: key installed\n", 0), null))
        assertEquals(KeyInstall.Reason.NO_SHELL, (KeyInstall.parse(out("", 127, "bash: sh: command not found"), null) as KeyInstall.Outcome.Failed).reason)
        assertEquals(KeyInstall.Reason.NO_SHELL, (KeyInstall.parse(out("", 1, "'sh' is not recognized as an internal or external command,\r\noperable program"), null) as KeyInstall.Outcome.Failed).reason)
        val w = KeyInstall.parse(out("", 1, "mkdir: can't create directory '/home/u/.ssh': Permission denied\n"), null) as KeyInstall.Outcome.Failed
        assertEquals(KeyInstall.Reason.WRITE_FAILED, w.reason)
        assertTrue(w.detail.contains("Permission denied"))
        assertEquals(KeyInstall.Reason.TIMEOUT, (KeyInstall.parse(out("", null, timedOut = true), null) as KeyInstall.Outcome.Failed).reason)
        assertEquals(KeyInstall.Reason.LOST, (KeyInstall.parse(null, ConnectFailure(FailureCause.CONNECTION_DROPPED, "gone")) as KeyInstall.Outcome.Failed).reason)
        // "installed" with a failing exit (the append half-failed) is not a success
        assertTrue(KeyInstall.parse(out("consolu: key installed\n", 1), null) is KeyInstall.Outcome.Failed)
    }

    @Test fun commandForGoodAndBadKeys() {
        assertTrue(KeyInstall.command(key())!!.startsWith("sh -c '"))
        assertNull(KeyInstall.command(key().copy(publicKeyOpenSsh = "not a key")))
    }

    @Test fun messagesBothLanguages() {
        val prev = I18n.lang
        try {
            I18n.lang = I18n.Lang.EN
            assertEquals("Key added on web-1.", keyInstallMessage(KeyInstall.Outcome.Added, "web-1", false))
            assertEquals("web-1 already has this key. It signs in with this key from now on.", keyInstallMessage(KeyInstall.Outcome.AlreadyThere, "web-1", true))
            for (r in KeyInstall.Reason.values()) assertTrue(r.name, keyInstallMessage(KeyInstall.Outcome.Failed(r), "web-1", false).isNotBlank())
            I18n.lang = I18n.Lang.ZH_TW
            assertEquals("已把金鑰加到 web-1。", keyInstallMessage(KeyInstall.Outcome.Added, "web-1", false))
            for (r in KeyInstall.Reason.values()) assertFalse(r.name, keyInstallMessage(KeyInstall.Outcome.Failed(r), "web-1", false).startsWith("ui."))
        } finally { I18n.lang = prev }
    }

    @Test fun switchesHostToKeyAndDropsItsSavedPassword() {
        val dir = Files.createTempDirectory("c18a-ki").toFile()
        try {
            val stores = KeyFixtures.stores(dir)
            val ref = stores.vault.putChars(VaultKind.PASSWORD, "pw-123".toCharArray(), label = "x")
            val h = stores.hosts.save(Host(id = "h1", name = "web-1", hostname = "10.0.0.5", port = 22, username = "u", auth = HostAuth.Password(ref)))
            val k = key("kx")
            assertTrue(KeyInstall.offerSwitch(h, k))
            val saved = KeyInstall.useKeyFor(stores, h, k)
            assertEquals(HostAuth.Key("kx"), saved.auth)
            assertEquals(HostAuth.Key("kx"), stores.hosts.get("h1")!!.auth)
            assertFalse(stores.vault.contains(ref))
            assertFalse(KeyInstall.offerSwitch(saved, k))
            // already on the key: nothing changes
            assertEquals(saved.updatedAt, KeyInstall.useKeyFor(stores, saved, k).updatedAt)
        } finally { dir.deleteRecursively() }
    }

    private fun runLocal(cmd: String, home: File): ExecOutput {
        val pb = ProcessBuilder("sh", "-c", cmd)
        pb.environment()["HOME"] = home.path
        val p = pb.start()
        val so = p.inputStream.readBytes(); val se = p.errorStream.readBytes()
        assertTrue(p.waitFor(20, TimeUnit.SECONDS))
        return ExecOutput(so, se, p.exitValue(), null, false, false)
    }

    @Test fun realScriptUnderLocalShell() {
        assumeTrue("POSIX sh needed", File("/bin/sh").exists())
        val home = Files.createTempDirectory("c18a-home").toFile()
        try {
            val k = key()
            val cmd = KeyInstall.command(k)!!
            assertEquals(KeyInstall.Outcome.Added, KeyInstall.parse(runLocal(cmd, home), null))
            val ssh = File(home, ".ssh"); val ak = File(ssh, "authorized_keys")
            assertEquals("rwx------", Files.getPosixFilePermissions(ssh.toPath()).let { java.nio.file.attribute.PosixFilePermissions.toString(it) })
            assertEquals("rw-------", Files.getPosixFilePermissions(ak.toPath()).let { java.nio.file.attribute.PosixFilePermissions.toString(it) })
            assertEquals(KeyInstall.Outcome.AlreadyThere, KeyInstall.parse(runLocal(cmd, home), null))
            assertEquals(1, ak.readLines().count { it.isNotBlank() })
            // a file without a final newline gets one before the new line
            ak.writeText("ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOtherKeyOtherKeyOtherKeyOtherKeyOtherKe other")
            assertEquals(KeyInstall.Outcome.Added, KeyInstall.parse(runLocal(cmd, home), null))
            assertEquals(2, ak.readLines().count { it.isNotBlank() })
            // ~/.ssh can't be made (a file is in its place): a write failure, reported as such
            ssh.deleteRecursively(); ssh.writeText("not a folder")
            val o = KeyInstall.parse(runLocal(cmd, home), null)
            assertTrue("$o", o is KeyInstall.Outcome.Failed && o.reason == KeyInstall.Reason.WRITE_FAILED)
        } finally { home.deleteRecursively() }
    }
}
