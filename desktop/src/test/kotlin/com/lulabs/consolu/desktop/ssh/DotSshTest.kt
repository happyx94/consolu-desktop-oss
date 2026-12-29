package com.lulabs.consolu.desktop.ssh

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The .ssh folder scanner + import, on a temp folder of freshly generated keys (never a real ~/.ssh). */
class DotSshTest {
    private lateinit var root: File
    private lateinit var ssh: File

    @Before fun setUp() {
        root = Files.createTempDirectory("k15-dotssh").toFile()
        ssh = File(root, ".ssh").apply { mkdirs() }
    }

    @After fun tearDown() { root.deleteRecursively() }

    private fun fixtureFolder() {
        KeyFixtures.keygen(File(ssh, "id_ed25519"))
        KeyFixtures.keygen(File(ssh, "id_rsa"), "rsa", bits = 3072)
        File(ssh, "id_rsa.pub").delete() // a key without its .pub: still found, fingerprint from the key
        KeyFixtures.keygen(File(ssh, "id_work"), pass = KeyFixtures.PASS) // encrypted, with .pub
        KeyFixtures.keygen(File(ssh, "deploy_key"), pass = KeyFixtures.PASS)
        File(ssh, "deploy_key.pub").delete() // encrypted, no .pub: fingerprint from the openssh-key-v1 header
        KeyFixtures.keygen(File(ssh, "legacy.pem"), "rsa", bits = 2048, pem = true)
        File(ssh, "id_ed25519").copyTo(File(ssh, "backup_of_ed25519")) // same key twice
        File(ssh, "known_hosts").writeText("example.test ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIA==\n")
        File(ssh, "known_hosts.old").writeText("x\n")
        File(ssh, "config").writeText("Host example\n  HostName example.test\n")
        File(ssh, "authorized_keys").writeText("ssh-ed25519 AAAA x\n")
        File(ssh, "notes.txt").writeText("just some text, not a key\n")
        File(ssh, "only.pub").writeText(File(ssh, "id_work.pub").readText())
        File(ssh, "id_dsa").writeText("-----BEGIN DSA PRIVATE KEY-----\nMIIBuwIBAAKBgQ==\n-----END DSA PRIVATE KEY-----\n")
        File(ssh, "huge_key").writeText("-----BEGIN OPENSSH PRIVATE KEY-----\n" + "A".repeat(70 * 1024) + "\n-----END OPENSSH PRIVATE KEY-----\n")
        File(ssh, "subdir").mkdirs()
    }

    @Test fun ignoredNames() {
        for (n in listOf("config", "known_hosts", "known_hosts.old", "authorized_keys", "authorized_keys2", "id_ed25519.pub", ".DS_Store", "x.bak"))
            assertTrue(n, DotSsh.ignoredName(n))
        for (n in listOf("id_ed25519", "id_rsa", "work.pem", "server.ppk", "deploy_key")) assertFalse(n, DotSsh.ignoredName(n))
    }

    @Test fun scanFindsKeysAndSkipsTheRest() {
        assumeTrue("ssh-keygen needed", KeyFixtures.hasKeygen)
        fixtureFolder()
        val found = DotSsh.scan(ssh)
        val names = found.map { it.name }
        // id_ed25519 / id_rsa first; nothing that isn't a private key; no file over 64 KiB
        assertEquals(listOf("id_ed25519", "id_rsa"), names.take(2))
        assertEquals(setOf("id_ed25519", "id_rsa", "id_work", "deploy_key", "legacy.pem", "backup_of_ed25519", "id_dsa"), names.toSet())
        val by = found.associateBy { it.name }
        assertEquals(DotSsh.Kind.KEY, by.getValue("id_ed25519").kind)
        assertEquals("openssh-v1", by.getValue("id_ed25519").format)
        assertEquals("fixture@test", by.getValue("id_ed25519").comment)
        assertEquals(DotSsh.Kind.ENCRYPTED, by.getValue("id_work").kind)
        assertEquals(DotSsh.Kind.ENCRYPTED, by.getValue("deploy_key").kind)
        assertEquals(DotSsh.Kind.SKIPPED, by.getValue("id_dsa").kind)
        assertEquals(DotSsh.Skip.DSA, by.getValue("id_dsa").skip)
        assertEquals("pkcs1-rsa", by.getValue("legacy.pem").format)
        // fingerprints known without any passphrase, equal to ssh-keygen -l
        assertEquals(KeyFixtures.fingerprint(File(ssh, "id_ed25519")), by.getValue("id_ed25519").publicFingerprint)
        assertEquals(KeyFixtures.fingerprint(File(ssh, "id_work.pub")), by.getValue("id_work").publicFingerprint)
        assertEquals(KeyFixtures.fingerprint(File(ssh, "id_rsa")), by.getValue("id_rsa").publicFingerprint)
        assertNotNull("encrypted key without .pub: fingerprint from the header", by.getValue("deploy_key").publicFingerprint)
        assertEquals(by.getValue("id_ed25519").publicFingerprint, by.getValue("backup_of_ed25519").publicFingerprint)
    }

    @Test fun missingOrEmptyFolder() {
        assertTrue(DotSsh.scan(File(root, "nope")).isEmpty())
        assertTrue(DotSsh.scan(ssh).isEmpty())
    }

    @Test fun importDedupesAndAsksForPassphrasesOnce() {
        assumeTrue("ssh-keygen needed", KeyFixtures.hasKeygen)
        fixtureFolder()
        val stores = KeyFixtures.stores(File(root, "data").apply { mkdirs() })
        val keys = stores.keys
        val r1 = DotSsh.importInto(keys, DotSsh.scan(ssh))
        assertEquals(listOf("id_ed25519", "id_rsa", "legacy.pem"), r1.added)
        assertEquals(setOf("id_work", "deploy_key"), r1.locked.map { it.name }.toSet())
        assertTrue(r1.skipped.contains("backup_of_ed25519" to DotSsh.Skip.DUPLICATE))
        assertTrue(r1.skipped.contains("id_dsa" to DotSsh.Skip.DSA))
        assertEquals(3, keys.all().size)
        // stored under the file name with the same fingerprint as ssh-keygen; ed25519 is the default for new hosts
        val ed = keys.all().single { it.name == "id_ed25519" }
        assertEquals(KeyFixtures.fingerprint(File(ssh, "id_ed25519")), ed.fingerprint)
        assertFalse(ed.hasPassphrase)
        assertEquals(ed.id, DotSsh.defaultKeyId(keys))

        // a later run adds nothing twice
        val r2 = DotSsh.importInto(keys, DotSsh.scan(ssh))
        assertTrue(r2.added.isEmpty())
        assertTrue(r2.skipped.contains("id_ed25519" to DotSsh.Skip.ALREADY_SAVED))
        assertTrue(r2.skipped.contains("backup_of_ed25519" to DotSsh.Skip.DUPLICATE))
        assertEquals(3, keys.all().size)

        // the encrypted one: no / wrong passphrase → asked again; right one → imported (decrypted copy, badge set)
        val work = r2.locked.single { it.name == "id_work" }
        assertTrue(DotSsh.importOne(keys, work, null) is DotSsh.One.NeedsPassphrase)
        assertTrue(DotSsh.importOne(keys, work, "nope".toCharArray()) is DotSsh.One.WrongPassphrase)
        val pass = KeyFixtures.PASS.toCharArray()
        val ok = DotSsh.importOne(keys, work, pass)
        assertTrue(ok is DotSsh.One.Added)
        assertTrue("passphrase buffer is wiped", pass.all { it == '\u0000' })
        val we = keys.all().single { it.name == "id_work" }
        assertTrue(we.hasPassphrase)
        assertEquals(KeyFixtures.fingerprint(File(ssh, "id_work.pub")), we.fingerprint)
        // the vault holds no passphrase: the stored key is plain openssh-key-v1
        val r3 = DotSsh.importInto(keys, DotSsh.scan(ssh))
        assertTrue(r3.skipped.contains("id_work" to DotSsh.Skip.ALREADY_SAVED))
        assertEquals(listOf("deploy_key"), r3.locked.map { it.name })
    }

    @Test fun defaultKeyIsOnlyKeyWhenNoEd25519() {
        assumeTrue("ssh-keygen needed", KeyFixtures.hasKeygen)
        KeyFixtures.keygen(File(ssh, "mykey"), "ecdsa")
        val keys = KeyFixtures.stores(File(root, "data").apply { mkdirs() }).keys
        assertNull(DotSsh.defaultKeyId(keys))
        DotSsh.importInto(keys, DotSsh.scan(ssh))
        assertEquals(keys.all().single().id, DotSsh.defaultKeyId(keys))
    }

    @Test fun preferredKeyIsEd25519ElseNewest() {
        assumeTrue("ssh-keygen needed", KeyFixtures.hasKeygen)
        val keys = KeyFixtures.stores(File(root, "data").apply { mkdirs() }).keys
        assertNull(DotSsh.preferredKeyId(keys))
        KeyFixtures.keygen(File(ssh, "older"), "ecdsa")
        DotSsh.importInto(keys, DotSsh.scan(ssh))
        Thread.sleep(5)
        KeyFixtures.keygen(File(ssh, "newer"), "ecdsa")
        DotSsh.importInto(keys, DotSsh.scan(ssh))
        assertNull("two keys, no id_ed25519: a blank form asks", DotSsh.defaultKeyId(keys))
        assertEquals(keys.all().single { it.name == "newer" }.id, DotSsh.preferredKeyId(keys))
        Thread.sleep(5)
        KeyFixtures.keygen(File(ssh, "id_ed25519"), "ed25519")
        DotSsh.importInto(keys, DotSsh.scan(ssh))
        Thread.sleep(5)
        KeyFixtures.keygen(File(ssh, "newest"), "ecdsa")
        DotSsh.importInto(keys, DotSsh.scan(ssh))
        val ed = keys.all().single { it.name == "id_ed25519" }.id
        assertEquals(ed, DotSsh.preferredKeyId(keys))
        assertEquals(ed, DotSsh.defaultKeyId(keys))
    }

    @Test fun headerParsersRejectJunk() {
        assertNull(DotSsh.opensshPublicBlob("not a key".toByteArray()))
        assertNull(DotSsh.opensshCipher("-----BEGIN OPENSSH PRIVATE KEY-----\n!!!\n-----END OPENSSH PRIVATE KEY-----".toByteArray()))
        assertNull(DotSsh.classify(File(ssh, "x"), "hello world".toByteArray()))
    }

    @Test fun dirOverrideAndDefault() {
        val prev = System.getProperty("consolu.sshDir")
        try {
            System.setProperty("consolu.sshDir", ssh.path)
            assertEquals(ssh, DotSsh.dir())
            System.clearProperty("consolu.sshDir")
            assertEquals(".ssh", DotSsh.dir().name)
        } finally { if (prev == null) System.clearProperty("consolu.sshDir") else System.setProperty("consolu.sshDir", prev) }
    }
}
