package com.lulabs.consolu.desktop.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.16.0: telling when the tab's shell is inside another ssh. */
class NestedShellTest {
    @Test fun interactiveSshCommands() {
        assertEquals("web2.example.com", NestedShell.sshTarget("ssh -p 2222 ops@web2.example.com"))
        assertEquals("web2", NestedShell.sshTarget("ssh web2"))
        assertEquals("web2", NestedShell.sshTarget("ssh -A -J jump.example.com ops@web2:2222"))
        assertEquals("db", NestedShell.sshTarget("sudo -u ops ssh -t db top"))
        assertEquals("db", NestedShell.sshTarget("TERM=xterm ssh -p2222 db"))
        assertEquals("db", NestedShell.sshTarget("ssh ssh://ops@db:22"))
        assertEquals("2001:db8::1", NestedShell.sshTarget("ssh ops@[2001:db8::1]"))
        assertEquals("db", NestedShell.sshTarget("/usr/bin/ssh db"))
        assertEquals("db", NestedShell.sshTarget("autossh -M 0 db"))
        assertEquals("db", NestedShell.sshTarget("mosh --no-init db"))
        assertEquals("192.0.2.7", NestedShell.sshTarget("telnet 192.0.2.7 23"))
        assertEquals("db", NestedShell.sshTarget("ssh -- db"))
    }

    @Test fun commandsWithoutARemoteShell() {
        for (c in listOf("ssh db uptime", "ssh -N -L 8080:localhost:80 db", "ssh -f db", "ssh -V", "ssh -G db", "ssh -O exit db",
                "ssh", "ssh -p 22", "echo ssh db", "sshd -t", "ssh-keygen -t ed25519", "git push", "ls ssh", "ssh 'db;rm'")) {
            assertNull(c, NestedShell.sshTarget(c))
        }
    }

    @Test fun commandOnAPromptRow() {
        assertEquals("ssh db", NestedShell.commandOnScreen("ops@web1:~$ ssh db"))
        assertEquals("ssh -p 2222 db", NestedShell.commandOnScreen("[ops@web1 ~]# ssh -p 2222 db   "))
        assertEquals("sudo ssh db", NestedShell.commandOnScreen("❯ sudo ssh db"))
        assertEquals("ssh db", NestedShell.commandOnScreen("$ cd /tmp && ssh db"))
        assertNull(NestedShell.commandOnScreen("$ ls -la"))
    }

    @Test fun typingAnSshCommandAndLeavingIt() {
        val n = NestedShell()
        n.typed("ssh db.example.com", false) { null }
        assertNull("not run yet", n.away())
        n.typed("\r", false) { null }
        assertEquals("db.example.com", n.away())
        n.output("Last login: Thu Dec 31 10:00:00 2026")
        assertEquals("db.example.com", n.away())
        n.typed("ssh -p 2222 inner\r", false) { null }
        assertEquals("inner", n.away())
        n.output("Connection to inner closed.")
        assertEquals("db.example.com", n.away())
        n.output("Connection to db.example.com closed.")
        assertNull(n.away())
    }

    @Test fun backspaceCtrlCAndFullScreenPrograms() {
        val n = NestedShell()
        n.typed("ssh dbx\u007f\r", false) { null }
        assertEquals("db", n.away())
        n.reset()
        n.typed("ssh db\u0003", false) { null }
        n.typed("\r", false) { null }
        assertNull("Ctrl+C dropped the line", n.away())
        n.typed("ssh db\r", true) { null }
        assertNull("keys inside vim aren't commands", n.away())
    }

    @Test fun editedLinesAreReadFromTheScreen() {
        val n = NestedShell()
        n.typed("\u001b[A", false) { null } // history
        n.typed("\r", false) { "ops@web1:~$ ssh -p 2222 db" }
        assertEquals("db", n.away())
        n.reset()
        n.typed("ss\t", false) { null }
        n.typed("\r", false) { "$ ls" }
        assertNull(n.away())
    }

    @Test fun failedLoginsEndTheSessionAgain() {
        for (l in listOf("ssh: Could not resolve hostname nope: Name or service not known", "ops@db: Permission denied (publickey).",
                "Host key verification failed.", "Connection closed by 192.0.2.7 port 22", "Connection closed by foreign host.", "[mosh is exiting.]")) {
            val n = NestedShell()
            n.typed("ssh db\r", false) { null }
            n.output(l)
            assertNull(l, n.away())
        }
        assertFalse(NestedShell.endsSession("the Connection to db closed. line was quoted"))
        assertTrue(NestedShell.endsSession("Connection to db closed.\r"))
    }

    @Test fun folderReportsFromAnotherMachine() {
        val n = NestedShell()
        n.report(own = false, host = "db")
        assertEquals("db", n.away())
        n.report(own = true, host = null)
        assertEquals("a report without a host proves nothing", "db", n.away())
        n.report(own = true, host = "localhost")
        assertEquals("nor does localhost", "db", n.away())
        n.report(own = true, host = "web1")
        assertNull("home said so", n.away())
        n.typed("ssh db\r", false) { null }
        n.report(own = true, host = null)
        assertEquals("db", n.away())
        n.report(own = true, host = "web1")
        assertNull(n.away())
        n.report(own = false, host = "db")
        n.output("Connection to db closed.")
        assertNull(n.away())
    }

    // ---------------------------------------------------------------------------------------- 1.16.0 review

    @Test fun commonDisconnectLinesEndTheSession() {
        for (l in listOf("Connection to db closed by remote host.", "client_loop: send disconnect: Broken pipe",
                "packet_write_wait: Connection to 192.0.2.7 port 22: Broken pipe", "Timeout, server db not responding.",
                "Received disconnect from 192.0.2.7 port 22:2: Too many authentication failures",
                "Disconnected from 192.0.2.7 port 22", "Connection to db.example.com closed.")) {
            val n = NestedShell()
            n.typed("ssh db\r", false) { null }
            n.typed("ls\r", false) { null }
            n.output("Last login: Thu Dec 31 10:00:00 2026")
            n.output(l)
            assertNull(l, n.away())
        }
    }

    @Test fun oneDisconnectPrintedOnTwoLinesEndsOneSession() {
        val n = NestedShell()
        n.typed("ssh web2\r", false) { null }
        n.typed("ssh db\r", false) { null }
        n.output("Connection to db closed by remote host.")
        n.output("Connection to db closed.")
        assertEquals("web2", n.away())
        n.output("$ ls")
        n.output("Received disconnect from 192.0.2.9 port 22:11: bye")
        n.output("Disconnected from 192.0.2.9 port 22")
        assertNull(n.away())
    }

    @Test fun aLineNamingAnOuterMachineClosesWhatWasOpenedFromIt() {
        val n = NestedShell()
        n.typed("ssh web2\r", false) { null }
        n.typed("ssh db\r", false) { null }
        n.output("Connection to web2 closed by remote host.")
        assertNull(n.away())
    }

    @Test fun sshErrorsFromProgramsInsideDontEndIt() {
        val n = NestedShell()
        n.typed("ssh db.example.com\r", false) { null }
        n.output("Last login: Thu Dec 31 10:00:00 2026")
        n.typed("git pull\r", false) { null }
        for (l in listOf("ssh: connect to host git.example.com port 22: Connection refused", "git@git.example.com: Permission denied (publickey).",
                "ssh: Could not resolve hostname git.example.com: Name or service not known", "Host key verification failed.")) {
            n.output(l)
            n.output("fatal: Could not read from remote repository.")
            assertEquals(l, "db.example.com", n.away())
        }
        // … but the same error naming the machine we went to does
        n.output("ops@db.example.com: Permission denied (publickey).")
        assertNull(n.away())
        // and right after the ssh (nothing typed since), an error is its own even under another name (a config alias)
        n.typed("ssh db\r", false) { null }
        n.output("ssh: connect to host 192.0.2.7 port 22: Connection timed out")
        assertNull(n.away())
    }

    @Test fun anEndLineTakesEffectOnceTheTerminalDrewTheChunk() {
        val n = NestedShell()
        n.typed("ssh db\r", false) { null }
        n.output("/etc/hosts", defer = true)
        n.output("Connection to db closed.", defer = true)
        assertEquals("paths printed before it in the same chunk still count as on db", "db", n.away())
        n.settle()
        assertNull(n.away())
        n.typed("ssh db\r", false) { null }
        n.output("Connection to db closed.", defer = true)
        n.reset()
        n.settle()
        assertNull(n.away())
    }

    @Test fun theNewestSignalNamesTheMachine() {
        val n = NestedShell()
        n.typed("ssh a\r", false) { null }
        n.report(own = false, host = "a.example.com")
        assertEquals("a.example.com", n.away())
        n.typed("ssh b\r", false) { null }
        assertEquals("typed after a's report: b", "b", n.away())
        n.output("Connection to b closed.")
        assertEquals("a.example.com", n.away())
        // a report naming yet another machine from inside a (an ssh we didn't see typed) is one more level in
        n.report(own = false, host = "c.example.com")
        assertEquals("c.example.com", n.away())
        n.output("Connection to c.example.com closed.")
        assertEquals("a.example.com", n.away())
        // the alias case: typed `ssh db`, the shell there reports its full name, ssh closes under the address
        val m = NestedShell()
        m.typed("ssh db\r", false) { null }
        m.report(own = false, host = "db01.example.com")
        m.typed("exit\r", false) { null }
        m.output("logout")
        m.output("Connection to 192.0.2.7 closed.")
        assertNull(m.away())
    }

    @Test fun backHomeByHand() {
        val n = NestedShell()
        n.typed("ssh -q db\r", false) { null }
        assertEquals("db", n.away())
        n.reset()
        assertNull(n.away())
    }

    @Test fun homeWithoutReportsThenAnSshThatReports() {
        // the tab's own shell never sent a folder report (no home name yet); `ssh x`, and x reports
        val n = NestedShell()
        n.typed("ssh x.example.com\r", false) { null }
        val own = OscScanner.cwdHostOk("x.example.com", null, "192.0.2.10", nested = n.away() != null)
        assertFalse("x's report is not taken for home", own)
        n.report(own = own, host = "x.example.com")
        assertEquals("x.example.com", n.away())
        // not nested: the first report is the login shell's, as before
        assertTrue(OscScanner.cwdHostOk("web-1", null, "192.0.2.10", nested = false))
        // the saved name and localhost still count as home while nested
        assertTrue(OscScanner.cwdHostOk("web-1.example.com", null, "web-1", nested = true))
        assertTrue(OscScanner.cwdHostOk("localhost", null, "192.0.2.10", nested = true))
    }
}

/** 1.16.0: the printed lines the scanner passes on (for [NestedShell.output]). */
class OscScannerLinesTest {
    @Test fun linesWithoutEscapesAndRedraws() {
        val got = ArrayList<String>()
        val s = OscScanner { }.also { it.onLine = { l -> got.add(l) } }
        for (c in "Connection to db closed.\r\n\u001b]7;file://web1/home\u0007$ x\rabc\r\n" + "y".repeat(OscScanner.LINE_CAP + 5) + "\nok\n") s.feed(c)
        assertEquals(listOf("Connection to db closed.", "abc", "ok"), got)
    }

    @Test fun beforeReadRunsBeforeEachRead() {
        val order = ArrayList<String>()
        val chunks = ArrayDeque(listOf("one\r\n", "two\r\n"))
        val c = object : com.jediterm.terminal.TtyConnector {
            override fun read(buf: CharArray, offset: Int, length: Int): Int {
                val s = chunks.removeFirstOrNull() ?: return -1
                order.add("read"); s.toCharArray().copyInto(buf, offset); return s.length
            }
            override fun write(bytes: ByteArray) {}
            override fun write(string: String) {}
            override fun isConnected() = true
            override fun waitFor() = 0
            override fun ready() = true
            override fun getName() = "t"
            override fun close() {}
        }
        val scan = OscScanner { }.also { it.onLine = { l -> order.add("line:$l") } }
        val w = OscWatch(c, scan) { order.add("settle") }
        val buf = CharArray(64)
        w.read(buf, 0, 64); w.read(buf, 0, 64)
        assertEquals(listOf("settle", "read", "line:one", "settle", "read", "line:two"), order)
    }
}
