package com.lulabs.consolu.desktop.edit

import com.lulabs.consolu.core.edit.Decoded
import com.lulabs.consolu.core.edit.Encoding
import com.lulabs.consolu.core.edit.Eol
import com.lulabs.consolu.core.edit.TextMeta

/** Editor status bar values (pure; EditorStatusTest). */
object EditorStatus {
    /** 1-based line and column of [offset] in [text] ("\n" line breaks; a tab counts as one column). */
    fun lineCol(text: String, offset: Int): Pair<Int, Int> {
        val o = offset.coerceIn(0, text.length)
        var line = 1; var lineStart = 0
        for (i in 0 until o) if (text[i] == '\n') { line++; lineStart = i + 1 }
        return line to (o - lineStart + 1)
    }

    fun encoding(meta: TextMeta?): String = when (meta?.encoding) { Encoding.UTF8_BOM -> "UTF-8 BOM"; else -> "UTF-8" }

    /** "LF" / "CRLF" / "CR", or [mixedLabel] when the file mixes them (the save keeps each line's own ending). */
    fun eol(meta: TextMeta?, mixedLabel: String): String = when {
        meta == null -> "LF"
        meta.mixed -> mixedLabel
        else -> when (meta.dominant) { Eol.LF -> "LF"; Eol.CRLF -> "CRLF"; Eol.CR -> "CR" }
    }

    fun metaOf(doc: EditorDoc): TextMeta? = (doc.opened?.decoded as? Decoded.Text)?.meta
}
