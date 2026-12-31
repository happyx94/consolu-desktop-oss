package com.lulabs.consolu.desktop.sftp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 1.9.0: Go to folder reads a typed path the way a shell would. */
class GoToFolderTest {
    private fun r(typed: String, cwd: String = "/srv/app", home: String = "/home/ci") = GoToFolder.resolve(typed, cwd, home)

    @Test fun absoluteAndTidy() {
        assertEquals("/var/log", r("/var/log"))
        assertEquals("/var/log", r("/var/log/"))
        assertEquals("/var/log", r("//var///log//"))
        assertEquals("/etc", r("/var/../etc"))
        assertEquals("/", r("/"))
        assertEquals("/", r("/../.."))
        assertEquals("/a/b", r("/a/./b/."))
    }

    @Test fun homeAndRelative() {
        assertEquals("/home/ci", r("~"))
        assertEquals("/home/ci", r("~/"))
        assertEquals("/home/ci/app/conf", r("~/app/conf"))
        assertEquals("/srv/app/logs", r("logs"))
        assertEquals("/srv/app/conf", r("./conf"))
        assertEquals("/srv/logs", r("../logs"))
        assertEquals("/srv/app", r("."))
        assertEquals("/srv", r(".."))
        assertEquals("/", r("../../../.."))
        // ~user can't be looked up over SFTP: a folder named that, like any other name
        assertEquals("/srv/app/~bob", r("~bob"))
        // home at the root
        assertEquals("/x", r("~/x", home = "/"))
    }

    @Test fun quotesSpacesAndEmpty() {
        assertEquals("/var/www/my site", r("  \"/var/www/my site\"  "))
        assertEquals("/var/www/my site", r("'/var/www/my site'"))
        assertEquals("/srv/app/a b", r(" a b "))
        assertNull(r(""))
        assertNull(r("   "))
        assertNull(r("\"\""))
        // a lone quote is a name, not a pair
        assertEquals("/srv/app/\"", r("\""))
    }

    @Test fun beforeTheFirstListingHomeStandsIn() {
        assertEquals("/home/ci/logs", r("logs", cwd = ""))
        assertEquals("/logs", r("logs", cwd = "", home = ""))
    }
}
