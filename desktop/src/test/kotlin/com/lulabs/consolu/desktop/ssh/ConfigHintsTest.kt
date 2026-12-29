package com.lulabs.consolu.desktop.ssh

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.KeyEntry
import com.lulabs.consolu.core.model.KeyType
import com.lulabs.consolu.service.AgentAuth
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64

/** 0.1.18 (review 4a): an "ask" host's ssh config entry → the saved key to try first + IdentitiesOnly. */
class ConfigHintsTest {
    private lateinit var root: File
    private lateinit var ssh: File

    @Before fun setUp() {
        root = Files.createTempDirectory("c18-hints").toFile()
        ssh = File(root, ".ssh").apply { mkdirs() }
    }

    @After fun tearDown() { root.deleteRecursively(); AgentAuth.hints = null }

    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())
    private fun key(id: String, name: String) = KeyEntry(id = id, name = name, type = KeyType.values().first(), bits = 256,
        publicKeyOpenSsh = "ssh-ed25519 ${b64("blob-$name")} test", fingerprint = "SHA256:x", createdAt = 0, vaultRef = "v-$id")
    private fun ask(name: String, hostname: String, user: String = "dev", port: Int = 22) =
        Host(id = "h-$name", name = name, hostname = hostname, port = port, username = user, auth = HostAuth.AskEveryTime)

    private val config = """
        Host build
          HostName build.example.test
          User dev
          IdentityFile ~/.ssh/id_work
          IdentitiesOnly yes

        Host scratch
          HostName scratch.example.test
          IdentityFile ~/.ssh/id_loose

        Host plain
          HostName plain.example.test
    """.trimIndent()

    private fun plan(keys: List<KeyEntry>) = SshConfigFiles.plan(emptyList(), keys, ssh).also { assertNotNull(it) }

    @Test fun savedKeyGoesFirstAndIdentitiesOnlyIsRead() {
        File(ssh, "config").writeText(config)
        val keys = listOf(key("k-work", "id_work"))
        val h = ConfigHints.hintFrom(plan(keys), keys, ask("build", "build.example.test"))!!
        assertEquals("k-work", h.keyId)
        assertTrue(h.identitiesOnly)
        assertArrayEquals("blob-id_work".toByteArray(), h.blobs.single())
        // matched by HostName too (a quick-connect host with another name)
        assertEquals("k-work", ConfigHints.hintFrom(plan(keys), keys, ask("whatever", "build.example.test"))!!.keyId)
        // a different user or port is another account: no hint
        assertNull(ConfigHints.hintFrom(plan(keys), keys, ask("build", "build.example.test", user = "root")))
        assertNull(ConfigHints.hintFrom(plan(keys), keys, ask("build", "build.example.test", port = 2200)))
    }

    @Test fun unsavedKeyUsesItsPubFileForAgentOrdering() {
        File(ssh, "config").writeText(config)
        File(ssh, "id_loose.pub").writeText("ssh-ed25519 ${b64("loose")} me")
        val h = ConfigHints.hintFrom(plan(emptyList()), emptyList(), ask("scratch", "scratch.example.test")) { p ->
            if (p.endsWith("id_loose")) AgentAuth.blobOf(File(ssh, "id_loose.pub").readText()) else null
        }!!
        assertNull(h.keyId)
        assertFalse(h.identitiesOnly)
        assertArrayEquals("loose".toByteArray(), h.blobs.single())
    }

    @Test fun noConfigEntryOrNotAskMeansNoHint() {
        File(ssh, "config").writeText(config)
        val keys = listOf(key("k-work", "id_work"))
        assertNull(ConfigHints.hintFrom(plan(keys), keys, ask("plain", "plain.example.test")))
        assertNull(ConfigHints.hintFrom(plan(keys), keys, ask("x", "nowhere.example.test")))
        assertNull(ConfigHints.hintFrom(plan(keys), keys, ask("build", "build.example.test").copy(auth = HostAuth.Key("k-work"))))
        assertNull(ConfigHints.hintFrom(null, keys, ask("build", "build.example.test")))
    }

    @Test fun installedHintReadsThePubFileAndFollowsConfigChanges() {
        File(ssh, "config").writeText(config)
        File(ssh, "id_loose.pub").writeText("ssh-ed25519 ${b64("loose")} me")
        ConfigHints.install({ emptyList() }, { ssh })
        val h = AgentAuth.hintFor(ask("scratch", "scratch.example.test"))!!
        assertArrayEquals("loose".toByteArray(), h.blobs.single())
        File(ssh, "config").writeText(config.replace("IdentityFile ~/.ssh/id_loose", "IdentitiesOnly yes"))
        File(ssh, "config").setLastModified(System.currentTimeMillis() + 5000)
        val h2 = AgentAuth.hintFor(ask("scratch", "scratch.example.test"))!!
        assertTrue(h2.identitiesOnly); assertTrue(h2.blobs.isEmpty())
    }

    // 0.1.20 (review 3a): two GitHub accounts behind one HostName.
    private val twoAccounts = """
        Host gh-work
          HostName github.com
          User git
          IdentityFile ~/.ssh/id_work
          IdentitiesOnly yes

        Host gh-home
          HostName github.com
          User git
          IdentityFile ~/.ssh/id_home
          IdentitiesOnly yes
    """.trimIndent()

    private val twoKeys = listOf(key("k-work", "id_work"), key("k-home", "id_home"))

    @Test fun sharedHostNamePicksTheAliasNamedLikeTheHost() {
        File(ssh, "config").writeText(twoAccounts)
        val p = plan(twoKeys)
        // the second alias must not lose to the first just because it comes later in the file
        assertEquals("k-home", ConfigHints.hintFrom(p, twoKeys, ask("gh-home", "github.com", user = "git"))!!.keyId)
        assertEquals("k-work", ConfigHints.hintFrom(p, twoKeys, ask("gh-work", "github.com", user = "git"))!!.keyId)
        // the alias as one word of a longer display name, any case
        assertEquals("k-home", ConfigHints.hintFrom(p, twoKeys, ask("GitHub (GH-HOME)", "github.com", user = "git"))!!.keyId)
        // the saved address is the alias itself
        assertEquals("k-home", ConfigHints.hintFrom(p, twoKeys, ask("anything", "gh-home", user = "git"))!!.keyId)
    }

    @Test fun sharedHostNameWithNoNameMatchGivesNoHint() {
        File(ssh, "config").writeText(twoAccounts)
        val p = plan(twoKeys)
        // negative controls: neither alias is named, or the name only contains an alias as a substring
        assertNull(ConfigHints.hintFrom(p, twoKeys, ask("GitHub", "github.com", user = "git")))
        assertNull(ConfigHints.hintFrom(p, twoKeys, ask("gh-homework", "github.com", user = "git")))
        assertNull(ConfigHints.hintFrom(p, twoKeys, ask("gh-work gh-home", "github.com", user = "git")))
        assertFalse(ConfigHints.aliasFits("gh-home", "gh-homework"))
        assertTrue(ConfigHints.aliasFits("gh-*", "gh-home"))
    }

    @Test fun sharedHostNameWithTheSameKeyStillHints() {
        File(ssh, "config").writeText(twoAccounts.replace("id_home", "id_work"))
        val keys = listOf(key("k-work", "id_work"))
        val h = ConfigHints.hintFrom(plan(keys), keys, ask("GitHub", "github.com", user = "git"))!!
        assertEquals("k-work", h.keyId)
        assertTrue(h.identitiesOnly)
    }
}
