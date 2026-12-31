package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.core.model.Host
import com.lulabs.consolu.core.model.ModelJson
import com.lulabs.consolu.core.model.cleanStartupCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StartInTest {
    @Test fun quotesForPosixShells() {
        assertEquals("'/srv/app'", StartIn.quote("/srv/app"))
        assertEquals("'/srv/it'\\''s here'", StartIn.quote("/srv/it's here"))
        assertEquals(" cd -- '/a b/\$HOME;rm'", StartIn.cdLine("/a b/\$HOME;rm"))
    }

    @Test fun onlyPlainAbsolutePathsAreTyped() {
        assertNull(StartIn.cdLine(null))
        assertNull(StartIn.cdLine("relative/dir"))
        assertNull(StartIn.cdLine("~/src"))
        assertNull(StartIn.cdLine("/tmp/x\ny"))
        assertNull(StartIn.cdLine("/tmp/\u001b[2J"))
        assertNull(StartIn.cdLine("/" + "a".repeat(StartIn.MAX_PATH)))
        assertEquals(" cd -- '/'", StartIn.cdLine("/"))
        assertEquals(" cd -- '/home/ci/中文'", StartIn.cdLine("/home/ci/中文"))
    }

    @Test fun folderFirstThenRunOnConnect() {
        assertEquals(" cd -- '/srv'\rhtop\r", StartIn.text("/srv", "htop", tmux = false, sameFolder = true))
        assertEquals("htop\r", StartIn.text("/srv", "htop", tmux = false, sameFolder = false))
        assertEquals(" cd -- '/srv'\r", StartIn.text("/srv", "   ", tmux = false, sameFolder = true))
        assertEquals("", StartIn.text(null, null, tmux = false, sameFolder = true))
    }

    @Test fun nothingIsTypedUnderTmuxAutoAttach() {
        assertEquals("", StartIn.text("/srv", "htop", tmux = true, sameFolder = true))
    }

    @Test fun runOnConnectIsOneCleanLine() {
        assertEquals("echo a echo b", cleanStartupCommand("echo a\r\necho b"))
        assertEquals("ls", cleanStartupCommand("  ls\u0007 "))
        assertNull(cleanStartupCommand("  \n "))
        assertNull(cleanStartupCommand(null))
        assertEquals(500, cleanStartupCommand("x".repeat(900))!!.length)
    }

    @Test fun runOnConnectRoundTripsThroughJson() {
        val h = Host(id = "h1", name = "lab", hostname = "10.0.0.2", username = "ci", startupCommand = "cd /srv/app && ls")
        val back = ModelJson.decodeHosts(ModelJson.encodeHosts(listOf(h))).single()
        assertEquals(h, back)
        val none = ModelJson.decodeHosts(ModelJson.encodeHosts(listOf(h.copy(startupCommand = "")))).single()
        assertEquals("", none.startupCommand)
        assertEquals(false, ModelJson.encodeHosts(listOf(h.copy(startupCommand = ""))).contains("startup_command"))
    }

    @Test fun reopenedTabsKeepTheirFolder() {
        val s = TabRestore.State(true, listOf(TabRestore.Entry("h1", dir = "/srv/app"), TabRestore.Entry("h2")), 0)
        val back = TabRestore.decode(TabRestore.encode(s))
        assertEquals(s, back)
        // a hand-edited file with a relative or control-character folder: ignored
        val bad = TabRestore.decode("""{"schema":1,"enabled":true,"active":0,"tabs":[{"host":"h1","dir":"x/y"},{"host":"h2","dir":"/a\u001bb"}]}""")
        assertNull(bad.tabs[0].dir); assertNull(bad.tabs[1].dir)
    }
}
