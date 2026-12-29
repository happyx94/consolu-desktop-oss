package com.lulabs.consolu.desktop.session

import com.lulabs.consolu.desktop.i18n.tr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnsavedNoticeTest {
    @Test fun oneNoticeForABatch() {
        assertEquals(tr("session.unsavedEditor"), unsavedNotice(1))
        val three = unsavedNotice(3)
        assertTrue(three, three.contains("3") && three != tr("session.unsavedEditor"))
    }
}
