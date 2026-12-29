package com.lulabs.consolu.desktop.sftp

import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.io.File

/**
 * Files out of a drop (Explorer, desktop, another app): AWT's file-list flavour, or a `text/uri-list` of file: URIs
 * (some Linux file managers). Null = nothing droppable (text, a browser image …). Pure; DropFilesTest.
 */
object DropFiles {
    private val uriList = try { DataFlavor("text/uri-list;class=java.lang.String") } catch (_: Exception) { null }

    fun extract(tf: Transferable): List<File>? {
        try {
            if (tf.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                val files = (tf.getTransferData(DataFlavor.javaFileListFlavor) as? List<*>)?.filterIsInstance<File>().orEmpty()
                return files.takeIf { it.isNotEmpty() }
            }
            val ul = uriList
            if (ul != null && tf.isDataFlavorSupported(ul)) {
                val files = (tf.getTransferData(ul) as? String).orEmpty().lineSequence().map { it.trim() }
                    .filter { it.startsWith("file:") }
                    .mapNotNull { try { File(java.net.URI(it)) } catch (_: Exception) { null } }.toList()
                return files.takeIf { it.isNotEmpty() }
            }
        } catch (_: Exception) { }
        return null
    }
}
