package com.lulabs.consolu.desktop.platform

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AppLogTest {
    private val dir: File = Files.createTempDirectory("consolu-log").toFile().also { AppLog.useDir(it) }

    @After fun done() { AppLog.useDir(null); dir.deleteRecursively() }

    @Test fun secretsAreMasked() {
        val cases = listOf(
            "password=hunter2xyz" to "hunter2xyz",
            "login failed: {\"passphrase\": \"correct horse\"}" to "correct horse",
            "Authorization: Bearer abcdefghijklmnop123" to "abcdefghijklmnop123",
            "CF-Access-Client-Secret: 0123456789abcdef0123" to "0123456789abcdef0123",
            "cf-access-token=eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4eHh4In0.c2lnbmF0dXJlc2ln" to "eyJhbGciOiJSUzI1NiJ9",
            "url https://user:s3cretpw@example.com/x" to "s3cretpw",
            "token: 'tok_live_998877'" to "tok_live_998877",
            "-----BEGIN OPENSSH PRIVATE KEY-----\nb3BlbnNzaC1rZXktdjEAAAAA\n-----END OPENSSH PRIVATE KEY-----" to "b3BlbnNzaC1rZXktdjEAAAAA",
        )
        for ((input, secret) in cases) {
            val out = AppLog.redact(input)
            assertFalse("leaked in: $out", out.contains(secret))
        }
        // ordinary lines stay readable
        assertEquals("connected to web-1 via route direct in 412 ms", AppLog.redact("connected to web-1 via route direct in 412 ms"))
    }

    @Test fun writesRedactedAndRolls() {
        AppLog.info("hello password=abc123secret")
        val text = File(dir, "consolu.log").readText()
        assertTrue(text.contains("hello"))
        assertFalse(text.contains("abc123secret"))
        val line = "x".repeat(1000)
        repeat(((AppLog.MAX_BYTES * (AppLog.KEEP + 2)) / 1000).toInt()) { AppLog.info(line) }
        val logs = dir.listFiles { f -> f.name.startsWith("consolu") }!!.map { it.name }.sorted()
        assertEquals(listOf("consolu.1.log", "consolu.2.log", "consolu.3.log", "consolu.log"), logs)
        assertTrue(dir.listFiles()!!.all { it.length() <= AppLog.MAX_BYTES + 2000 })
    }

    @Test fun crashFileHasStackButNoSecrets() {
        val f = AppLog.crash("test", IllegalStateException("boom token=zzsecretzz"), "9.9.9")
        assertNotNull(f)
        val t = f!!.readText()
        assertTrue(t.contains("9.9.9") && t.contains("IllegalStateException") && t.contains("AppLogTest"))
        assertFalse(t.contains("zzsecretzz"))
        repeat(AppLog.KEEP_CRASHES + 3) { i -> File(dir, "crash-20000101-0000%02d.txt".format(i)).writeText("old") }
        AppLog.crash("again", RuntimeException("x"), "9.9.9")
        assertEquals(AppLog.KEEP_CRASHES, dir.listFiles { x -> x.name.startsWith("crash-") }!!.size)
    }

    @Test fun stderrDropsMultiLineKeyBlocks() {
        val sink = AppLog.stderrSink()
        val text = "warn: could not parse\n-----BEGIN OPENSSH PRIVATE KEY-----\nQUJDREVGR0hJSktMTU5PUFFSU1RVVldY\nWllaYWJjZGVmZ2hpamtsbW5vcHFyc3R1\n-----END OPENSSH PRIVATE KEY-----\n" +
            "PuTTY-User-Key-File-3: ssh-ed25519\nPrivate-Lines: 1\nAAAAIPpkPrivatePartXYZ0123456789\nPrivate-MAC: 0011aabbccddeeff\nafter the key\n"
        sink.write(text.toByteArray())
        val log = File(dir, "consolu.log").readText()
        for (secret in listOf("QUJDREVGR0hJSktMTU5PUFFSU1RVVldY", "WllaYWJjZGVmZ2hpamtsbW5vcHFyc3R1", "AAAAIPpkPrivatePartXYZ0123456789", "0011aabbccddeeff"))
            assertFalse("leaked $secret in: $log", log.contains(secret))
        assertTrue(log.contains("could not parse") && log.contains("after the key") && log.contains("[private key removed]"))
    }

    @Test fun longStderrLineIsCutNotSplit() {
        val sink = AppLog.stderrSink()
        val line = "x".repeat(AppLog.MAX_LINE - 5) + " password=" + "longsecretvalue99" + "\n"
        sink.write(line.toByteArray())
        val log = File(dir, "consolu.log").readText()
        assertFalse(log.contains("longsecretvalue99"))
        assertTrue(log.contains("[line truncated]"))
        assertEquals(1, log.lines().count { it.contains("STDERR") })
    }

    @Test fun ppkAndCookiesMaskedInWholeText() {
        val out = AppLog.redact("key: Private-Lines: 2\nPRIVPARTAAAA\nPRIVPARTBBBB\nPrivate-MAC: deadbeef01\nCookie: CF_Authorization=abcdef0123")
        for (s in listOf("PRIVPARTAAAA", "PRIVPARTBBBB", "deadbeef01", "abcdef0123")) assertFalse("leaked in: $out", out.contains(s))
    }

    @Test fun crashFloodKeepsTheFirstReports() {
        repeat(AppLog.KEEP_CRASHES + 20) { i -> AppLog.crash("loop", RuntimeException("frame $i"), "9.9.9") }
        val files = dir.listFiles { x -> x.name.startsWith("crash-") }!!
        assertEquals(AppLog.KEEP_CRASHES, files.size)
        assertTrue(files.any { it.readText().contains("frame 0") })
    }

    @Test fun fatalIsNotReentered() {
        System.setProperty("consolu.noDialogs", "1")
        CrashReporter.resetForTests()
        var exits = 0
        CrashReporter.fatal("main window", IllegalStateException("draw")) {
            // the broken window throws again while the first fatal is still handling it
            CrashReporter.fatal("main window", IllegalStateException("draw again")) { exits++ }
            exits++
        }
        assertEquals(1, exits)
        CrashReporter.resetForTests()
    }
}
