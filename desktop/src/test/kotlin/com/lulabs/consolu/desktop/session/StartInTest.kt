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
        assertEquals(" cd '/a b/\$HOME;rm'", StartIn.cdLine("/a b/\$HOME;rm"))
    }

    @Test fun onlyPlainAbsolutePathsAreTyped() {
        assertNull(StartIn.cdLine(null))
        assertNull(StartIn.cdLine("relative/dir"))
        assertNull(StartIn.cdLine("~/src"))
        assertNull(StartIn.cdLine("/tmp/x\ny"))
        assertNull(StartIn.cdLine("/tmp/\u001b[2J"))
        assertNull(StartIn.cdLine("/" + "a".repeat(StartIn.MAX_PATH)))
        assertEquals(" cd '/'", StartIn.cdLine("/"))
        assertEquals(" cd '/home/ci/中文'", StartIn.cdLine("/home/ci/中文"))
    }

    @Test fun folderFirstThenRunOnConnect() {
        val p = StartIn.pending("/srv", "htop", tmux = false, sameFolder = true, now = 0)!!
        // nothing is typed until the shell reports its folder
        assertEquals(StartIn.Step("", p), StartIn.onTick(p, 1_000, 500))
        // the report comes while the prompt is still drawing: the cd waits for quiet output
        val r = StartIn.onReport(p, "/home/ci", 2_000)
        val w = r.next!!
        assertEquals("", r.type); assertEquals(2_000L, w.reportedAt)
        assertEquals(StartIn.Step("", w), StartIn.onTick(w, 2_050, 2_000))
        // quiet: the cd line, then Run on connect; the terminal is told which folder the cd goes to (PromptMarks tidies)
        assertEquals(StartIn.Step(" cd '/srv'\rhtop\r", null, "/srv"), StartIn.onTick(w, 2_200, 2_000))
        // a shell that keeps printing: at the latest PROMPT_CAP_MS after the report
        assertEquals(" cd '/srv'\rhtop\r", StartIn.onTick(w, 2_000 + StartIn.PROMPT_CAP_MS, 2_000 + StartIn.PROMPT_CAP_MS - 10).type)
        // a second report while waiting keeps the first time
        assertEquals(2_000L, StartIn.onReport(w, "/home/ci", 2_500).next!!.reportedAt)
        // already there: no cd
        assertEquals(StartIn.Step("htop\r", null), StartIn.onReport(p, "/srv", 2_000))
        assertEquals(StartIn.Step("", null), StartIn.onReport(StartIn.pending("/srv", null, tmux = false, sameFolder = true, now = 0)!!, "/srv", 1))
        assertNull(StartIn.pending(null, "  ", tmux = false, sameFolder = true, now = 0))
        assertNull(StartIn.pending("/srv", null, tmux = false, sameFolder = false, now = 0))
        assertNull(StartIn.pending("rel/dir", null, tmux = false, sameFolder = true, now = 0))
    }

    @Test fun theCdIsPlainAndNamesItsFolder() {
        // 1.6.0: no printf tail any more (any prompt shape works: the terminal measures where the prompt began)
        val p = StartIn.pending("/srv/app-1", null, tmux = false, sameFolder = true, now = 0)!!
        val w = StartIn.onReport(p, "/home/ci", 100).next!!
        assertEquals(StartIn.Step(" cd '/srv/app-1'\r", null, "/srv/app-1"), StartIn.onTick(w, 400, 150))
        // at the cap the shell may still be printing: the cd goes, but nothing will be cleared
        assertNull(StartIn.onTick(w, 100 + StartIn.PROMPT_CAP_MS, 100 + StartIn.PROMPT_CAP_MS - 5).cdDir)
        // Run on connect alone names no folder
        assertNull(StartIn.onTick(StartIn.pending(null, "htop", tmux = false, sameFolder = true, now = 0)!!, 700, 300).cdDir)
        assertEquals(false, StartIn.onTick(w, 400, 150).type.contains("printf"))
    }

    @Test fun noReportMeansNoFolderChange() {
        val p = StartIn.pending("/srv", "htop", tmux = false, sameFolder = true, now = 0)!!
        val s = StartIn.onTick(p, StartIn.CD_WAIT_MS, 100)
        assertEquals("", s.type); assertNull(s.next!!.dir)
        // the shell has been quiet since 100: Run on connect goes now
        assertEquals(StartIn.Step("htop\r", null), StartIn.onTick(s.next!!, StartIn.CD_WAIT_MS + 1, 100))
    }

    @Test fun runOnConnectWaitsForAQuietPrompt() {
        val p = StartIn.pending(null, "htop", tmux = false, sameFolder = true, now = 0)!!
        assertEquals(StartIn.Step("", p), StartIn.onTick(p, 200, 0))          // nothing printed yet
        assertEquals(StartIn.Step("", p), StartIn.onTick(p, 400, 300))        // still printing
        assertEquals(StartIn.Step("htop\r", null), StartIn.onTick(p, 700, 300))
        assertEquals(StartIn.Step("htop\r", null), StartIn.onTick(p, StartIn.RUN_CAP_MS, 0)) // silent shell: cap
    }

    @Test fun nothingIsTypedUnderTmuxAutoAttach() {
        assertNull(StartIn.pending("/srv", "htop", tmux = true, sameFolder = true, now = 0))
    }

    @Test fun runOnConnectIsOneCleanLine() {
        assertEquals("echo a; echo b", cleanStartupCommand("echo a\r\n\necho b\n"))
        assertEquals("cd /x; ls", com.lulabs.consolu.core.model.joinStartupLines("cd /x\nls"))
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
