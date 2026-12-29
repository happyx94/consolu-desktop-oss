package com.lulabs.consolu.desktop.app

import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.AccessAuth
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.KeyType
import com.lulabs.consolu.core.model.KnownHost
import com.lulabs.consolu.core.model.Route
import com.lulabs.consolu.core.model.RouteCondition
import com.lulabs.consolu.core.model.RouteOption
import com.lulabs.consolu.core.model.Snippet
import com.lulabs.consolu.core.model.Theme
import com.lulabs.consolu.core.power.BackupCodec
import com.lulabs.consolu.data.AppStores
import com.lulabs.consolu.data.BackupIo
import com.lulabs.consolu.data.BackupRecordKind
import com.lulabs.consolu.data.Notifier
import com.lulabs.consolu.data.VaultKind
import com.lulabs.consolu.data.newId
import com.lulabs.consolu.desktop.platform.DevFileVaultCipher
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.SecureRandom
import java.util.Base64

/**
 * Round trip: a populated store set → BackupIo.export + BackupCodec.encrypt (what the phone writes) → a fresh store set
 * through the desktop import path ([BackupImporter]: pick → open → preview → apply). Secrets are read back through
 * the DPAPI-less test cipher.
 */
class BackupRoundTripTest {
    private val dirs = ArrayList<File>()
    private fun stores(): AppStores {
        val d = Files.createTempDirectory("consolu-rt").toFile().also { dirs.add(it) }
        return AppStores(d, Notifier { it.run() }, DevFileVaultCipher(d), "0.1.0-test")
    }
    @After fun cleanup() { dirs.forEach { it.deleteRecursively() } }

    private val pass = "correct horse battery staple"

    private fun populate(s: AppStores): Map<String, Any> {
        val key = s.keys.add(SshKeys.generate(KeyType.ED25519, "test@desk", null), "Desk", "generated", false)
        val pwRef = s.vault.putChars(VaultKind.PASSWORD, "hunter2-not-real".toCharArray(), label = "nas")
        val tok = s.cfIdentities.addServiceToken("Bot", "ssh.example.com", "id123.access".toCharArray(), "sec-not-real".toCharArray())
        val web = s.hosts.save(Host(id = newId(), name = "web-1", hostname = "", username = "deploy", auth = HostAuth.Key(key.id)).withRoutes(listOf(
            RouteOption(RouteOption.PRIMARY_ID, "LAN", Route.Direct, "web-1.lan.example.com", 22, RouteCondition.ON_SUBNET, subnet = "192.168.10.0/24"),
            RouteOption("r2", "", Route.CloudflareAccess("ssh.example.com", AccessAuth.ServiceToken(tok.id)), "localhost", 22),
        )))
        val nas = s.hosts.save(Host(id = newId(), name = "nas", hostname = "nas.example.com", port = 2222, username = "admin", auth = HostAuth.Password(pwRef), color = com.lulabs.consolu.core.model.HostColor.TEAL, autoReconnect = false))
        val blob = Base64.getDecoder().decode(key.publicKeyOpenSsh.split(' ')[1])
        s.knownHosts.trust(KnownHost.idFor(nas), "ssh-ed25519", blob, "nas", nas.id)
        s.snippets.save(Snippet(newId(), "Disk", "df -h", sendEnter = true))
        s.snippets.save(Snippet(newId(), "Log", "journalctl -fu {{unit:nginx}}", hostIds = listOf(web.id)))
        s.settings.update { it.copy(theme = Theme.LIGHT, terminalFontSizeSp = 15f) }
        return mapOf("web" to web, "nas" to nas, "key" to key, "tok" to tok)
    }

    private fun backupFile(src: AppStores, includeSecrets: Boolean = true): File {
        val payload = BackupIo(src).export(includeSecrets)
        val bytes = BackupCodec.encrypt(payload, pass.toCharArray(), System.currentTimeMillis() / 1000, "1.4.0", SecureRandom())
        payload.fill(0)
        return File(dirs.first(), "phone" + BackupCodec.FILE_EXTENSION).also { it.writeBytes(bytes) }
    }

    @Test fun fullRoundTrip() {
        val a = stores()
        val ref = populate(a)
        val file = backupFile(a)
        val b = stores()
        val imp = BackupImporter(b)
        val picked = imp.pick(file)
        assertEquals("1.4.0", picked.header.app)
        val opened = imp.open(picked, pass.toCharArray())
        val preview = imp.preview(opened)
        assertEquals(2, preview.summary.hosts)
        assertEquals(1, preview.summary.keys)
        assertEquals(1, preview.summary.passwords)
        assertEquals(1, preview.summary.serviceTokens)
        assertEquals(1, preview.summary.knownHosts)
        assertEquals(2, preview.summary.snippets)
        assertTrue(preview.summary.hasSettings)
        assertTrue(preview.summary.includesSecrets)
        assertTrue(preview.conflicts.isEmpty())
        val res = imp.apply(opened, replaceExisting = false)
        opened.close()
        assertFalse(opened.isOpen)
        assertEquals(2, res.added[BackupRecordKind.HOST])
        assertTrue(res.hostFallbacks.isEmpty())
        assertTrue(res.settingsApplied)

        // Hosts and their routes.
        val web = ref["web"] as Host; val nas = ref["nas"] as Host
        val web2 = b.hosts.get(web.id)!!
        assertEquals("web-1", web2.name)
        assertEquals(2, web2.routes.size)
        assertEquals("web-1.lan.example.com", web2.routes[0].hostname)
        assertEquals(RouteCondition.ON_SUBNET, web2.routes[0].condition)
        assertEquals("192.168.10.0/24", web2.routes[0].subnet)
        assertEquals("ssh.example.com", (web2.routes[1].route as Route.CloudflareAccess).accessHostname)
        val nas2 = b.hosts.get(nas.id)!!
        assertEquals(2222, nas2.port)
        assertEquals("0.1.20: the host colour comes back", com.lulabs.consolu.core.model.HostColor.TEAL, nas2.color)
        assertEquals("0.1.20: auto_reconnect=false comes back with the colour", false, nas2.autoReconnect)
        assertEquals("unset stays on", true, b.hosts.get(web.id)!!.autoReconnect)
        assertEquals("no colour stays none", null, b.hosts.get(web.id)!!.color)

        // Secrets readable through the test cipher on the importing side.
        val pw = b.vault.useChars((nas2.auth as HostAuth.Password).secretRef) { String(it) }
        assertEquals("hunter2-not-real", pw)
        val key2 = b.keys.get((web2.auth as HostAuth.Key).keyId)!!
        assertEquals((ref["key"] as com.lulabs.consolu.core.model.KeyEntry).fingerprint, key2.fingerprint)
        val keyBytesA = a.vault.use((ref["key"] as com.lulabs.consolu.core.model.KeyEntry).vaultRef) { it.copyOf() }
        val keyBytesB = b.vault.use(key2.vaultRef) { it.copyOf() }
        assertArrayEquals(keyBytesA, keyBytesB)
        val tokRef = ((web2.routes[1].route as Route.CloudflareAccess).auth as AccessAuth.ServiceToken).tokenRef
        val tokB = b.cfIdentities.get(tokRef)!!
        val tokA = ref["tok"] as com.lulabs.consolu.core.model.CfIdentity
        assertArrayEquals(a.cfIdentities.useSecret(tokA) { it.copyOf() }, b.cfIdentities.useSecret(tokB) { it.copyOf() })

        // Known host, snippets, settings.
        assertEquals(a.knownHosts.all().single().fingerprint, b.knownHosts.all().single().fingerprint)
        assertEquals(setOf("df -h", "journalctl -fu {{unit:nginx}}"), b.snippets.all().map { it.body }.toSet())
        assertEquals(Theme.LIGHT, b.settings.get().theme)
        assertEquals(15f, b.settings.get().terminalFontSizeSp)
    }

    @Test fun importingTwiceShowsConflictsAndSkips() {
        val a = stores(); populate(a)
        val file = backupFile(a)
        val imp = BackupImporter(a)
        val o = imp.open(imp.pick(file), pass.toCharArray())
        o.use {
            val p = imp.preview(it)
            assertTrue(p.conflicts.isNotEmpty())
            val r = imp.apply(it, replaceExisting = false)
            assertEquals(0, r.added.values.sum())
            assertTrue(r.skipped.values.sum() > 0)
        }
        assertEquals(2, a.hosts.all().size)
    }

    @Test fun wrongPassphraseAndNotABackup() {
        val a = stores(); populate(a)
        val imp = BackupImporter(stores())
        val picked = imp.pick(backupFile(a))
        try { imp.open(picked, "wrong passphrase!!".toCharArray()); fail() } catch (e: BackupImporter.ImportException) {
            assertEquals(BackupImporter.Problem.WRONG, e.problem)
        }
        val junk = File(dirs.first(), "junk.consolu").also { it.writeText("hello, not a backup") }
        try { imp.pick(junk); fail() } catch (e: BackupImporter.ImportException) {
            assertEquals(BackupImporter.Problem.NOT_BACKUP, e.problem)
        }
    }

    @Test fun backupWithoutSecretsReportsFallbacks() {
        val a = stores(); populate(a)
        val b = stores()
        val imp = BackupImporter(b)
        imp.open(imp.pick(backupFile(a, includeSecrets = false)), pass.toCharArray()).use {
            assertFalse(imp.preview(it).summary.includesSecrets)
            val r = imp.apply(it, false)
            assertTrue(r.hostFallbacks.isNotEmpty())
        }
    }
}
