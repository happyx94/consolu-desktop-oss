package com.lulabs.consolu.desktop.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.5.0: the copied shell lines report the folder (OSC 7) and commands (OSC 133), once, in a real bash / zsh. */
class ShellSetupTest {
    @Test fun linesNameTheRightFile() {
        assertEquals("~/.bashrc", ShellSetup.rcFile(ShellSetup.BASH))
        assertEquals("~/.zshrc", ShellSetup.rcFile(ShellSetup.ZSH))
        for (sh in listOf(ShellSetup.BASH, ShellSetup.ZSH)) {
            val s = ShellSetup.snippet(sh)
            assertTrue(s, s.startsWith("# Consolu"))
            assertTrue(s, s.contains("]7;file://") && s.contains("]133;D;") && s.contains("]133;C"))
            assertTrue("no Windows line ends", !s.contains('\r'))
        }
    }

    private fun run(shell: String, args: List<String>, env: Map<String, String>, input: String): String? {
        if (System.getProperty("os.name").lowercase().contains("win")) return null
        val exe = listOf("/bin/$shell", "/usr/bin/$shell").map(::File).firstOrNull { it.canExecute() }
        if (exe == null) { check(System.getenv("CONSOLU_REQUIRE_SHELLS") != "1") { "$shell is missing" }; return null }
        val dir = File(System.getProperty("java.io.tmpdir"), "consolu-shset-" + System.nanoTime()).apply { mkdirs() }
        try {
            val rc = File(dir, "rc").apply { writeText(ShellSetup.snippet(shell)) }
            val weird = File(dir, "a b%c").apply { mkdirs() }
            val pb = ProcessBuilder(listOf(exe.path) + args).redirectErrorStream(true)
            pb.environment().putAll(env)
            val p = pb.start()
            p.outputStream.bufferedWriter().use { it.write(input.replace("RC", rc.path).replace("DIR", weird.path)) }
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            return out
        } finally { dir.deleteRecursively() }
    }

    private fun check(out: String?) {
        if (out == null) return
        val events = ArrayList<OscScanner.Event>()
        val sc = OscScanner { events.add(it) }
        sc.feed(out)
        val dirs = events.filterIsInstance<OscScanner.Event.Cwd>().map { it.path }
        assertTrue(out, dirs.any { it.endsWith("/a b%c") })
        val done = events.filterIsInstance<OscScanner.Event.CommandDone>().map { it.exitCode }
        assertTrue("false exits 1: $done / $out", 1 in done)
        // sourced twice: still one report per prompt
        assertEquals(out, 0, Regex("\u001b]133;C\u0007\u001b]133;C").findAll(out).count())
        assertEquals(out, 0, Regex("\u0007\u001b]133;D;\\d+\u0007\u001b]7;[^\u0007]*\u0007\u001b]133;D").findAll(out).count())
    }

    @Test fun bashReportsFolderAndExitCode() = check(run("bash", listOf("--norc", "-i"), mapOf("HOSTNAME" to "web-1"),
        "source RC\nsource RC\ncd 'DIR'\nfalse\nexit\n"))

    @Test fun zshReportsFolderAndExitCode() = check(run("zsh", listOf("-f", "-i"), mapOf("HOST" to "web-1"),
        "source RC\nsource RC\ncd 'DIR'\nfalse\nexit\n"))
}
