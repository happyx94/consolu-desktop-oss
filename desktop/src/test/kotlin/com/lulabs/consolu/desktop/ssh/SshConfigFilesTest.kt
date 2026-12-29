package com.lulabs.consolu.desktop.ssh

import com.lulabs.consolu.core.keys.SshKeys
import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.HostAuth
import com.lulabs.consolu.core.model.Route
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** ~/.ssh/config → hosts (the shared importer over a local folder, with Include). */
class SshConfigFilesTest {
    private lateinit var root: File
    private lateinit var ssh: File
    private var n = 0

    @Before fun setUp() {
        root = Files.createTempDirectory("k15-cfg").toFile()
        ssh = File(root, ".ssh").apply { mkdirs() }
    }

    @After fun tearDown() { root.deleteRecursively() }

    private val config = """
        Include conf.d/*
        Host web
          HostName 192.0.2.10
          User alice
          Port 2200
          IdentityFile ~/.ssh/id_ed25519
        Host bastion
          HostName bastion.example.net
          User ops
        Host inner
          HostName 192.0.2.20
          ProxyJump bastion
        Host *.corp
          User nobody
        Host *
          User fallback
          ServerAliveInterval 30
    """.trimIndent()

    private fun write() {
        File(ssh, "config").writeText(config)
        File(ssh, "conf.d").mkdirs()
        File(ssh, "conf.d/extra").writeText("Host extra\n  HostName extra.example.org\n  User bob\n")
        // a key file next to the includes is never read as config
        File(ssh, "conf.d/id_ed25519").writeText("-----BEGIN OPENSSH PRIVATE KEY-----\nAAAA\n-----END OPENSSH PRIVATE KEY-----\n")
    }

    @Test fun mapsHostsKeysJumpsAndSkipsPatterns() {
        write()
        val stores = KeyFixtures.stores(File(root, "data").apply { mkdirs() })
        val key = stores.keys.add(SshKeys.generate(comment = "t"), "id_ed25519", "imported", false)
        val plan = SshConfigFiles.plan(emptyList(), stores.keys.all(), ssh) { "id" + (++n) }
        assertNotNull(plan)
        val aliases = plan!!.items.map { it.alias }
        assertEquals(setOf("web", "bastion", "inner", "extra"), aliases.toSet())
        val web = plan.item("web")!!.host
        assertEquals("192.0.2.10", web.hostname); assertEquals(2200, web.port); assertEquals("alice", web.username)
        assertEquals(HostAuth.Key(key.id), web.auth)
        val inner = plan.item("inner")!!
        assertEquals("fallback", inner.host.username) // Host * at the end = defaults
        assertEquals(listOf("bastion"), inner.viaAliases)
        val via = (inner.host.route as Route.Jump).via.single()
        assertEquals(plan.item("bastion")!!.host.id, via)
        assertEquals("bob", plan.item("extra")!!.host.username)
        assertEquals(4, SshConfigFiles.newHostCount(plan))
        // resolve: picking inner brings its jump host along
        val sel = plan.resolve(listOf("inner"))
        assertEquals(setOf("inner", "bastion"), sel.hosts.map { h -> plan.items.first { it.host.id == h.id }.alias }.toSet())
    }

    @Test fun dedupesAgainstSavedHosts() {
        write()
        val saved = Host(id = "s1", name = "web", hostname = "192.0.2.10", port = 2200, username = "alice")
        val plan = SshConfigFiles.plan(listOf(saved), emptyList(), ssh) { "id" + (++n) }!!
        assertEquals("s1", plan.item("web")!!.duplicateOf)
        assertNull(plan.item("bastion")!!.duplicateOf)
        assertEquals(3, SshConfigFiles.newHostCount(plan))
    }

    @Test fun noConfigOrKeyAsConfig() {
        assertNull(SshConfigFiles.plan(emptyList(), emptyList(), ssh))
        File(ssh, "config").writeText("-----BEGIN OPENSSH PRIVATE KEY-----\nAAAA\n-----END OPENSSH PRIVATE KEY-----\n")
        assertNull(SshConfigFiles.plan(emptyList(), emptyList(), ssh))
        assertEquals(0, SshConfigFiles.newHostCount(null))
    }

    @Test fun includeResolverExpandsAndCaps() {
        File(ssh, "conf.d").mkdirs()
        repeat(20) { File(ssh, "conf.d/h$it").writeText("Host h$it\n  HostName h$it.example.org\n  User u\n") }
        val r = SshConfigFiles.LocalIncludes(ssh, 0)
        val got = r.resolve("conf.d/*", "config")
        assertEquals(16, got.size) // MAX_INCLUDE_FILES
        assertTrue(got.all { it.text.startsWith("Host h") })
        val tilde = SshConfigFiles.LocalIncludes(ssh, 0).resolve("~/.ssh/conf.d/h1", "config")
        assertEquals(1, tilde.size)
        assertTrue(SshConfigFiles.LocalIncludes(ssh, 0).resolve("conf.d/missing", "config").isEmpty())
    }
}
