package com.lulabs.consolu.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulabs.consolu.desktop.app.APP_VERSION
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.ui.common.DialogCard
import com.lulabs.consolu.desktop.ui.common.PrimaryButton
import com.lulabs.consolu.desktop.ui.common.probe
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import java.io.File

/**
 * 1.0.0: "What's new". After an upgrade the first start shows a small card once with the highlights since [SINCE]; Settings
 * → About reopens it. A fresh install (no data from an earlier version) never shows it. The last version the user has seen
 * it for is `last_seen_version` in desktop_prefs.json ([com.lulabs.consolu.desktop.platform.DesktopPrefs.lastSeenVersion]).
 * The card has its own version ([WHATS_NEW_VERSION]): it shows only while the stored version is older than that, so a
 * patch release (1.0.1) doesn't show the same list again. Bump it when [HIGHLIGHTS] change.
 */
object WhatsNew {
    const val SINCE = "0.1.17"
    /** The version these highlights belong to. */
    const val WHATS_NEW_VERSION = "1.0.0"
    const val TAG = "whats-new"

    /** Highlight keys: `wn.<k>` = title, `wn.<k>.d` = one line under it. */
    val HIGHLIGHTS = listOf("split", "cursor", "keys", "log", "reconnect", "resume", "broadcast", "colours", "jump", "zh")

    enum class Decision { SHOW, RECORD_ONLY, NOTHING }

    /**
     * [lastSeen] = the stored version ("" = never stored: a fresh install, or a version before 1.0.0's card),
     * [hadData] = the data folder held an earlier version's files when this run started ([hadDataAt]).
     */
    fun decide(lastSeen: String, current: String, hadData: Boolean, card: String = WHATS_NEW_VERSION): Decision = when {
        lastSeen == current -> Decision.NOTHING
        lastSeen.isBlank() -> if (hadData) Decision.SHOW else Decision.RECORD_ONLY
        compare(current, lastSeen) <= 0 -> Decision.NOTHING // a downgrade (or an unreadable value): keep what is stored, show nothing
        compare(lastSeen, card) < 0 -> Decision.SHOW         // seen only for a version older than this card
        else -> Decision.RECORD_ONLY                         // a later patch: the card was already seen
    }

    /** Read before the stores open anything: did an earlier version leave its preferences or hosts here? */
    fun hadDataAt(dir: File): Boolean = File(dir, "desktop_prefs.json").isFile || File(dir, "hosts.json").isFile

    /** Numeric compare of dotted versions ("0.1.21" < "1.0.0"); a non-number part counts as 0. */
    fun compare(a: String, b: String): Int {
        val x = a.trim().split('.', '-'); val y = b.trim().split('.', '-')
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrNull(i)?.toIntOrNull() ?: 0).compareTo(y.getOrNull(i)?.toIntOrNull() ?: 0)
            if (c != 0) return c
        }
        return 0
    }

    /** At start, once the window is up: show the card if this is an upgrade, and record the version either way. Returns whether it opened. */
    fun atStart(app: AppState, hadData: Boolean, current: String = APP_VERSION): Boolean {
        val d = decide(app.prefs.get().lastSeenVersion, current, hadData)
        if (d != Decision.NOTHING) app.updatePrefs { it.copy(lastSeenVersion = current) } // stored first: shown once, even if the app is closed with it open
        if (d == Decision.SHOW) open(app)
        return d == Decision.SHOW
    }

    fun open(app: AppState) {
        if (app.modals.any { it.tag == TAG }) return
        app.push(tag = TAG) { close ->
            val t = LocalTokens.current
            DialogCard(tr("wn.title", APP_VERSION), width = 520.dp, subtitle = tr("wn.sub", SINCE), buttons = {
                Box(Modifier.probe("whats-new-ok")) { PrimaryButton(tr("wn.ok")) { close() } }
            }) {
                Column(Modifier.fillMaxWidth().probe("whats-new-card"), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    com.lulabs.consolu.desktop.ui.common.ProbeShown("whats-new-card")
                    for (k in HIGHLIGHTS) {
                        Row(Modifier.fillMaxWidth().probe("whats-new-item:$k"), verticalAlignment = Alignment.Top) {
                            Box(Modifier.padding(top = 1.dp).size(20.dp).background(t.accentSoft, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Check, null, tint = t.accentText, modifier = Modifier.size(13.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(tr("wn.$k"), color = t.text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                Text(tr("wn.$k.d"), color = t.muted, fontSize = 12.5.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
