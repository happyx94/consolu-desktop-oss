package com.lulabs.consolu.desktop.session

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.term.PasteUpload
import com.lulabs.consolu.desktop.ui.common.DialogCard
import com.lulabs.consolu.desktop.ui.common.MutedText
import com.lulabs.consolu.desktop.ui.common.PrimaryButton
import com.lulabs.consolu.desktop.ui.common.QuietButton
import com.lulabs.consolu.desktop.ui.common.probe
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import java.io.File

/** 1.3.0: "Upload 3 items?" before pasted folders / many / big files go up ([PasteUpload.needsAsk]). */
@Composable
internal fun UploadAskCard(files: List<File>, upload: () -> Unit, close: () -> Unit, refocus: () -> Unit) {
    val t = LocalTokens.current
    val dirs = files.count { it.isDirectory }
    val title = if (files.size == 1) tr("upask.title.one", files[0].name) else tr("upask.title", files.size)
    DialogCard(title, width = 460.dp, scroll = false, buttons = {
        Box(Modifier.probe("upask-cancel")) { QuietButton(tr("common.cancel"), color = t.muted) { close(); refocus() } }
        Box(Modifier.probe("upask-ok")) { PrimaryButton(tr("upask.ok")) { upload(); refocus() } }
    }) {
        MutedText(if (dirs > 0) tr("upask.body.dirs") else tr("upask.body", PasteUpload.size(PasteUpload.bytes(files))))
    }
}
