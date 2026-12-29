package com.lulabs.consolu.desktop.sftp

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalNamesTest {
    @Test fun plainNamesUnchanged() {
        assertEquals("nginx.conf", LocalNames.safe("nginx.conf"))
        assertEquals(".bashrc", LocalNames.safe(".bashrc"))
        assertEquals("設定檔.yaml", LocalNames.safe("設定檔.yaml"))
    }

    @Test fun windowsForbiddenCharacters() {
        assertEquals("a_b_c_d_e_f_g_h_i_", LocalNames.safe("a\\b/c:d*e?f\"g<h>i|"))
        assertEquals("tab_name", LocalNames.safe("tab\tname"))
    }

    @Test fun trailingDotsAndSpaces() {
        assertEquals("notes", LocalNames.safe("notes. . "))
        assertEquals("file", LocalNames.safe("..."))
    }

    @Test fun reservedDeviceNames() {
        assertEquals("_CON", LocalNames.safe("CON"))
        assertEquals("_nul.txt", LocalNames.safe("nul.txt"))
        assertEquals("_com1.log", LocalNames.safe("com1.log"))
        assertEquals("console", LocalNames.safe("console"))
        assertEquals("com10", LocalNames.safe("com10"))
    }
}
