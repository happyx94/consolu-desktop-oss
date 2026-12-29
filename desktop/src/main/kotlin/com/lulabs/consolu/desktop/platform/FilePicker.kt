package com.lulabs.consolu.desktop.platform

import java.awt.Frame
import java.io.File

/** Native open-file dialog owned by the main window (see [NativeFileDialog]). */
object FilePicker {
    @Volatile var owner: Frame? = null

    fun open(title: String, extension: String? = null): File? {
        val filter = extension?.let { "*$it" to "*$it" }
        return NativeFileDialog.open(owner, title, filter)?.firstOrNull()
    }
}
