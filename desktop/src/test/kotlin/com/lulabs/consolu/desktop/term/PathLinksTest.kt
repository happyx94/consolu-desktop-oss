package com.lulabs.consolu.desktop.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.15.0: which printed paths become Ctrl+click links, and where they point. */
class PathLinksTest {
    /** The linked texts and their paths in [line]. */
    private fun links(line: String, cwd: String? = null): List<Pair<String, String>> =
        PathLinks.find(line, cwd).map { line.substring(it.range.first, it.range.last + 1) to it.path }

    private fun one(line: String, cwd: String? = null): Pair<String, String>? = links(line, cwd).singleOrNull()

    @Test fun absolutePaths() {
        assertEquals("/var/log/nginx/error.log" to "/var/log/nginx/error.log", one("open() \"/var/log/nginx/error.log\" failed"))
        assertEquals("/etc/nginx/" to "/etc/nginx", one("config in /etc/nginx/ was reloaded"))
        assertEquals("/etc" to "/etc", one("cd /etc"))
        assertEquals("/usr/local/bin/app" to "/usr/local/bin/app", one("--prefix=/usr/local/bin/app"))
        assertEquals("/etc/hosts" to "/etc/hosts", one("see /etc/hosts."))
        assertEquals("/etc/hosts" to "/etc/hosts", one("(/etc/hosts)"))
        assertEquals("/srv/app/../data/x.db" to "/srv/data/x.db", one("db: /srv/app/../data/x.db"))
        assertEquals("/home/ci/文件/報告.txt" to "/home/ci/文件/報告.txt", one("saved /home/ci/文件/報告.txt"))
        assertEquals("/opt/app-1.2/run_me.sh" to "/opt/app-1.2/run_me.sh", one("/opt/app-1.2/run_me.sh: line 3"))
    }

    @Test fun homePaths() {
        assertEquals("~/app/.env" to "~/app/.env", one("edit ~/app/.env now"))
        assertEquals("~/logs/" to "~/logs", one("rotated into ~/logs/"))
        assertEquals("~/a/../b.txt" to "~/b.txt", one("~/a/../b.txt"))
        assertTrue(links("cd ~").isEmpty())
        assertTrue(links("cd ~/").isEmpty())
        assertTrue("climbs above home", links("~/../etc/passwd").isEmpty())
    }

    @Test fun lineAndColumn() {
        assertEquals("/src/app/main.c:42:7" to "/src/app/main.c", one("/src/app/main.c:42:7: error: expected ';'"))
        assertEquals("/src/app/main.c:42" to "/src/app/main.c", one("at /src/app/main.c:42"))
        assertEquals("src/app.kt:12" to "/home/ci/proj/src/app.kt", one("src/app.kt:12:    val x = 1", "/home/ci/proj"))
        assertEquals("main.c:42" to "/home/ci/proj/main.c", one("main.c:42:int x;", "/home/ci/proj"))
        assertEquals("app.py:7" to "~/proj/app.py", one("  File app.py:7", "~/proj"))
        assertEquals("/etc/hosts" to "/etc/hosts", one("/etc/hosts:"))
    }

    @Test fun relativeNeedsTheFolder() {
        assertEquals("src/main.rs" to "/srv/repo/src/main.rs", one("modified:   src/main.rs", "/srv/repo"))
        assertEquals("./run.sh" to "/srv/repo/run.sh", one("try ./run.sh", "/srv/repo"))
        assertEquals("../conf/app.yml" to "/srv/conf/app.yml", one("../conf/app.yml", "/srv/repo"))
        assertEquals("logs/" to "/srv/repo/logs", one("logs/  notes.txt", "/srv/repo"))
        assertEquals("build/out/" to "~/build/out", one("build/out/", "~"))
        // the folder isn't known: only absolute and ~/ paths
        assertTrue(links("modified:   src/main.rs", null).isEmpty())
        assertTrue(links("main.c:42: error", null).isEmpty())
        assertTrue(links("./run.sh", null).isEmpty())
        // a folder report that isn't a path is ignored
        assertTrue(links("src/main.rs", "C:\\Users").isEmpty())
    }

    @Test fun notPaths() {
        val cwd = "/home/ci"
        for (s in listOf(
            "1/2 done", "2026/12/31 10:00", "and/or", "TCP/IP", "I/O error", "km/h", "w/o", "N/A", "3.5/5 stars", "50/50",
            "10.0.0.0/24", "prefix /24", "cmd /c dir", "copy /Y a b", "/", "a / b", " // comment", "src/main", "s/foo/bar/",
            "12:30:45", "host:22", "example.com:8080", "api.example.com:443", "203.0.113.5:22", "ssh user@203.0.113.5:/srv",
            "scp file host:/tmp/x", "PATH=/usr/bin:/bin", "C:/Users/x/a.txt", "C:\\Users\\x", "README.md", "a.b", "~", ".", "./",
            "../..", "/1/2/3", "/I", "/dev:/x", "///", "\\\\server\\share", "e.g.", "1/2/2026", "x/y",
        )) assertTrue("'$s' should not link: ${links(s, cwd)}", links(s, cwd).isEmpty())
    }

    @Test fun urlsStayWebLinks() {
        assertTrue(links("see https://example.com/etc/passwd for docs").isEmpty())
        assertTrue(links("http://203.0.113.9:8080/var/log/x.log").isEmpty())
        assertTrue(links("file:///etc/hosts").isEmpty())
        // a path next to a URL still links
        assertEquals(listOf("/var/log/app.log" to "/var/log/app.log"), links("https://example.com/a and /var/log/app.log"))
    }

    @Test fun severalInOneLine() {
        assertEquals(listOf("/etc/a.conf" to "/etc/a.conf", "~/b.conf" to "~/b.conf", "/var/lib/" to "/var/lib"),
            links("diff /etc/a.conf ~/b.conf; ls /var/lib/"))
    }

    @Test fun longLinesStayCheap() {
        val noise = "1/2 and/or ".repeat(700)                   // 7,700 chars, lots of slashes, no links
        val t0 = System.nanoTime()
        repeat(50) { assertTrue(links(noise + "/etc/hosts").size == 1) }
        assertTrue("took ${(System.nanoTime() - t0) / 1_000_000} ms", (System.nanoTime() - t0) / 1_000_000 < 2_000)
        assertTrue("over the cap", links("x".repeat(PathLinks.MAX_LINE) + " /etc/hosts").isEmpty())
        assertTrue("one huge word", links("/" + "a/".repeat(2_000)).isEmpty())
        assertTrue("at most a screenful of links", PathLinks.find("/etc/a ".repeat(200), null).size <= 64)
    }

    @Test fun fileUris() {
        val same = { h: String -> h == "web1" || h == "localhost" }
        assertEquals("/var/log/syslog", PathLinks.fromFileUri("file://web1/var/log/syslog", same))
        assertEquals("/srv/My Files/a.txt", PathLinks.fromFileUri("file://web1/srv/My%20Files/a.txt", same))
        assertEquals("/etc", PathLinks.fromFileUri("file:///etc/", same))
        assertEquals("/etc", PathLinks.fromFileUri("FILE://localhost/etc", same))
        assertNull("another machine", PathLinks.fromFileUri("file://laptop/home/me/x", same))
        assertNull(PathLinks.fromFileUri("https://example.com/x", same))
        assertNull(PathLinks.fromFileUri("file://web1", same))
        assertNull(PathLinks.fromFileUri("file://web1/a%0Ab", same))
        assertNull(PathLinks.fromFileUri("file://web1/", same))
    }

    @Test fun resolveAndJoin() {
        assertEquals("/a/c", PathLinks.normalize("/a/./b/../c/"))
        assertEquals("/", PathLinks.normalize("/.."))
        assertEquals("~/x/y", PathLinks.join("~/x", "y"))
        assertEquals("~", PathLinks.join("~/x", ".."))
        assertNull(PathLinks.join("~", "../y"))
        assertEquals("/srv/y", PathLinks.join("/srv/x/", "../y"))
    }

    @Test fun filtersOnlyWhenASessionWiredThem() {
        val opened = ArrayList<Pair<String, Boolean>>()
        val target = TerminalView.PathTarget(cwd = { "/srv/repo" }, hostOk = { it == "web1" }, open = { p, r -> opened.add(p to r) })
        // no session (nothing set): no path links at all
        assertNull(PathFilter { null }.apply("tail /var/log/syslog"))
        assertNull(Osc8Filter({ null }) { }.apply("file://web1/var/log"))
        val items = PathFilter { target }.apply("edit src/app.kt:3 and /etc/hosts")!!.items
        assertEquals(listOf(5 to 17, 22 to 32), items.map { it.startOffset to it.endOffset })
        val osc8 = Osc8Filter({ target }) { }
        val r = osc8.apply("file://web1/var/log/")!!.items.single()
        assertEquals(0 to "file://web1/var/log/".length, r.startOffset to r.endOffset)
        assertNull("another machine", osc8.apply("file://laptop/var/log/"))
        assertNull(PathFilter { target }.apply("see https://example.com/etc/hosts"))
    }

    @Test fun otherUsersHomeAndPunctuationRunsStayPlain() {
        assertTrue(PathLinks.find("see ~bob/notes.txt", "/home/ci").isEmpty())
        val junk = (".:".repeat(500) + " ").repeat(8)
        val t0 = System.nanoTime()
        assertTrue(PathLinks.find(junk, "/home/ci").isEmpty())
        assertTrue("linear on punctuation runs", System.nanoTime() - t0 < 500_000_000L)
        assertEquals("/etc/hosts", PathLinks.find("edit /etc/hosts...:", null).single().path)
    }

    // ------------------------------------------------------------------------------------------------ 1.16.0

    @Test fun mimeTypesDomainsAndSwitchesStayPlain() {
        val cwd = "/home/ci/proj"
        for (t in listOf("Content-Type: text/html", "accept application/json", "type application/vnd.api+json",
                "image/svg+xml", "text/x-python", "see example.com/foo", "www.example.org/docs", "example.com/index.html",
                "ipconfig /all", "help /?", "dir /s", "robocopy a b /e", "cmd /c echo", "/release")) {
            assertTrue(t, links(t, cwd).isEmpty())
        }
    }

    @Test fun realPathsNextToThemStillLink() {
        val cwd = "/home/ci/proj"
        assertEquals("conf.d/x.conf" to "/home/ci/proj/conf.d/x.conf", one("edit conf.d/x.conf", cwd))
        assertEquals("image/logo.png" to "/home/ci/proj/image/logo.png", one("added image/logo.png", cwd))
        assertEquals("/tmp" to "/tmp", one("cd /tmp"))
        assertEquals("/srv" to "/srv", one("ls /srv"))
        assertEquals("/notes.txt" to "/notes.txt", one("wrote /notes.txt"))
        assertEquals("./example.com/foo" to "/home/ci/proj/example.com/foo", one("cd ./example.com/foo", cwd))
    }

    @Test fun containerAndNasRootsAndTrailingSlashesLink() {
        for (r in listOf("/config", "/volume1", "/share", "/code", "/src", "/repo", "/workdir", "/build", "/cache", "/models",
                "/nfs", "/web", "/public", "/certs", "/vagrant")) {
            assertEquals(r, one("cd $r")?.second)
        }
        // any one-part folder with a trailing slash: switches never end in one
        assertEquals("/mystuff", one("ls /mystuff/")?.second)
        assertTrue(links("ipconfig /all").isEmpty())
        assertTrue(links("dir /s/").isEmpty())
    }

    @Test fun linksRememberWhatTheyWereMadeFrom() {
        val opened = ArrayList<String>(); val away = ArrayList<String>()
        var cwd = "/srv/one"
        var nested: String? = null
        val target = TerminalView.PathTarget(cwd = { cwd }, hostOk = { true }, open = { p, _ -> opened.add(p) },
            away = { nested }, elsewhere = { p, _, h -> away.add("$h:$p") })
        val info = PathFilter { target }.apply("edit src/a.kt")!!.items.single().linkInfo
        cwd = "/srv/two" // the shell moved on after printing
        val l = TermLinks.pathOf(info)!!
        assertEquals("/srv/one/src/a.kt", l.path)
        assertNull(l.away)
        TermLinks.go(target, l, false)
        assertEquals(listOf("/srv/one/src/a.kt"), opened)
        nested = "db.example.com"
        val far = TermLinks.pathOf(PathFilter { target }.apply("tail /var/log/syslog")!!.items.single().linkInfo)!!
        assertEquals("db.example.com", far.away)
        TermLinks.go(target, far, true)
        assertEquals(listOf("db.example.com:/var/log/syslog"), away)
        assertEquals(1, opened.size)
        val url = TermLinks.linkInfo("https://example.com/a") { }
        assertEquals("https://example.com/a", TermLinks.urlOf(url))
        assertNull(TermLinks.pathOf(url))
    }
}
