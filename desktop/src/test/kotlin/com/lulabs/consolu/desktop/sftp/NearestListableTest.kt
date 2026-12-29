package com.lulabs.consolu.desktop.sftp

import com.lulabs.consolu.core.sftp.FsError
import com.lulabs.consolu.core.sftp.FsException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** 0.1.11: Refresh after the current folder was deleted moves up to the nearest folder that still exists. */
class NearestListableTest {
    private fun lister(existing: Set<String>, denied: Set<String> = emptySet()): (String) -> List<String> = { p ->
        when (p) {
            in denied -> throw FsException(FsError.PERMISSION_DENIED, p, "denied")
            in existing -> listOf("$p/x")
            else -> throw FsException(FsError.NO_SUCH_FILE, p, "gone")
        }
    }

    @Test fun staysWhenTheFolderExists() {
        assertEquals("/home/u/a", SftpSession.nearestListable("/home/u/a", lister(setOf("/", "/home", "/home/u", "/home/u/a"))).first)
    }

    @Test fun walksUpPastEveryDeletedLevel() {
        val (p, list) = SftpSession.nearestListable("/home/u/a/b/c", lister(setOf("/", "/home", "/home/u")))
        assertEquals("/home/u", p)
        assertEquals(listOf("/home/u/x"), list)
    }

    @Test fun otherErrorsStillSurface() {
        assertThrows(FsException::class.java) { SftpSession.nearestListable("/srv/a", lister(setOf("/"), denied = setOf("/srv"))) }
        assertThrows(FsException::class.java) { SftpSession.nearestListable("/a", lister(emptySet())) }
    }
}
