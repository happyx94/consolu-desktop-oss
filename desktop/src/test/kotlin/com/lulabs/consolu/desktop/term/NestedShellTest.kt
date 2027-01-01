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
        assertNull(n.away())
        n.typed("ssh db\r", false) { null }
        n.report(own = true, host = null)
        assertEquals("a report without a host proves nothing", "db", n.away())
        n.report(own = true, host = "web1")
        assertNull("home said so", n.away())
        n.report(own = false, host = "db")
        n.output("Connection to db closed.")
        assertNull(n.away())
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
}
