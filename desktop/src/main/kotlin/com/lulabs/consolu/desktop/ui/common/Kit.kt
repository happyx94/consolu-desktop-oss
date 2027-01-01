package com.lulabs.consolu.desktop.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll

import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme

import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import com.lulabs.consolu.desktop.app.AppState
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.desktop.ui.theme.LocalTokens
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics

@Composable
fun ScreenHeader(title: String, subtitle: String?, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 20.dp, top = 22.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = LocalTokens.current.text)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = LocalTokens.current.muted)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

@Composable
fun Pill(text: String, fg: Color, bg: Color, modifier: Modifier = Modifier) {
    Box(modifier.background(bg, RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 2.dp)) {
        Text(text, color = fg, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), modifier = modifier, color = LocalTokens.current.muted, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val t = LocalTokens.current
    Column(modifier.background(t.surface, RoundedCornerShape(14.dp)).border(1.dp, t.line, RoundedCornerShape(14.dp)), content = content)
}

@Composable
fun PrimaryButton(text: String, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) {
    val t = LocalTokens.current
    Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(10.dp), ringRadius = 10.dp,
        colors = ButtonDefaults.buttonColors(containerColor = t.accent, contentColor = t.onAccent, disabledContainerColor = t.surface3, disabledContentColor = t.faint)) {
        if (icon != null) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun DangerButton(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val t = LocalTokens.current
    Button(onClick = onClick, modifier = modifier, enabled = enabled, shape = RoundedCornerShape(10.dp), ringRadius = 10.dp,
        colors = ButtonDefaults.buttonColors(containerColor = t.err, contentColor = if (t.dark) Color(0xFF1B0505) else Color.White)) {
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SecondaryButton(text: String, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) {
    val t = LocalTokens.current
    OutlinedButton(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(10.dp), ringRadius = 10.dp,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = t.text), border = androidx.compose.foundation.BorderStroke(1.dp, t.line)) {
        if (icon != null) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
        Text(text)
    }
}

@Composable
fun QuietButton(text: String, color: Color? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val c = color ?: LocalTokens.current.accentText
    TextButton(onClick = onClick, enabled = enabled) { Text(text, color = if (enabled) c else c.copy(alpha = 0.38f), fontWeight = FontWeight.SemiBold) }
}

@Composable
fun Field(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, placeholder: String? = null,
    error: String? = null, helper: String? = null, secret: Boolean = false, mono: Boolean = false, singleLine: Boolean = true,
    minLines: Int = 1, number: Boolean = false, enabled: Boolean = true, inputModifier: Modifier = Modifier,
) {
    val t = LocalTokens.current
    Column(modifier) {
        OutlinedTextField(
            value = value, onValueChange = onChange, label = { Text(label) }, enabled = enabled,
            placeholder = placeholder?.let { { Text(it, color = t.faint) } }, isError = error != null, singleLine = singleLine,
            minLines = minLines, modifier = inputModifier.fillMaxWidth(),
            textStyle = if (mono) TextStyle(fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono, fontSize = 13.5.sp, color = t.text) else TextStyle(fontSize = 14.sp, color = t.text),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = t.accent, unfocusedBorderColor = t.line, focusedLabelColor = t.accentText,
                cursorColor = t.accent, errorBorderColor = t.err, errorLabelColor = t.err),
        )
        val sub = error ?: helper
        if (sub != null) Text(sub, color = if (error != null) t.err else t.muted, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, top = 3.dp))
    }
}

/** A row of choices drawn as one segmented control (no experimental API). */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier, fill: Boolean = false) {
    val t = LocalTokens.current
    Row(modifier.background(t.surface2, RoundedCornerShape(10.dp)).border(1.dp, t.line, RoundedCornerShape(10.dp)).padding(3.dp)) {
        for ((v, label) in options) {
            val on = v == selected
            val src = remember { MutableInteractionSource() }
            Box(
                Modifier.weight(1f, fill = fill).widthIn(min = 72.dp).focusRing(src, 8.dp, outside = false).background(if (on) t.accent else Color.Transparent, RoundedCornerShape(8.dp))
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(interactionSource = src, indication = androidx.compose.foundation.LocalIndication.current, role = androidx.compose.ui.semantics.Role.RadioButton) { onSelect(v) }
                    .semantics { this.selected = on }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                // 1.4.0: an invisible bold copy holds the width, so picking a choice doesn't move the others
                Text(label, color = Color.Transparent, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, maxLines = 1,
                    modifier = Modifier.clearAndSetSemantics { })
                Text(label, color = if (on) t.onAccent else t.text, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, fontSize = 13.5.sp, maxLines = 1)
            }
        }
    }
}

/** The card every overlay dialog draws (the shell supplies the scrim). */
@Composable
fun DialogCard(title: String, width: Dp = 520.dp, subtitle: String? = null, scroll: Boolean = true,
               buttons: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    val t = LocalTokens.current
    Column(
        Modifier.width(width).heightIn(max = 760.dp).background(t.surface, RoundedCornerShape(18.dp)).border(1.dp, t.line, RoundedCornerShape(18.dp))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
    ) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 22.dp, bottom = 6.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = t.text)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = t.muted, modifier = Modifier.padding(top = 4.dp))
        }
        val ss = rememberScrollState()
        Box(Modifier.weight(1f, fill = false)) {
            val body = Modifier.padding(horizontal = 24.dp, vertical = 10.dp)
            Column(if (scroll) Modifier.verticalScroll(ss).then(body) else body, verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
            if (scroll && ss.maxValue > 0) {
                // overflow cues: a visible scrollbar plus a hairline at whichever edge has more content
                Box(Modifier.matchParentSize()) {
                    if (ss.value > 0) Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(1.dp).background(t.line))
                    if (ss.value < ss.maxValue) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(1.dp).background(t.line))
                    androidx.compose.foundation.VerticalScrollbar(
                        androidx.compose.foundation.rememberScrollbarAdapter(ss),
                        Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 4.dp),
                        style = androidx.compose.foundation.LocalScrollbarStyle.current.copy(
                            thickness = 6.dp, shape = RoundedCornerShape(3.dp),
                            unhoverColor = t.muted.copy(alpha = 0.35f), hoverColor = t.muted.copy(alpha = 0.65f)),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 20.dp, bottom = 16.dp, top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically, content = buttons)
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, actions: @Composable RowScope.() -> Unit = {}) {
    val t = LocalTokens.current
    Column(Modifier.fillMaxWidth().padding(48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).background(t.accentSoft, RoundedCornerShape(20.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = t.accentText, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, color = t.text)
        Spacer(Modifier.height(6.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = t.muted, modifier = Modifier.widthIn(max = 460.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), content = actions)
    }
}

@Composable
fun MutedText(text: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    Text(text, modifier = modifier, color = LocalTokens.current.muted, style = MaterialTheme.typography.bodyMedium, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/** A "label: value" line used in summaries. */
@Composable
fun KeyValue(key: String, value: String, valueColor: Color? = null) {
    val t = LocalTokens.current
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(key, color = t.muted, modifier = Modifier.weight(1f), fontSize = 13.5.sp)
        Text(value, color = valueColor ?: t.text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Yes/no confirmation; [onConfirm] runs on the UI thread. */
fun AppState.confirm(title: String, body: String, confirmLabel: String, destructive: Boolean = true, onConfirm: () -> Unit) {
    push { close ->
        DialogCard(title, width = 460.dp, buttons = {
            Box(Modifier.probe("confirm-cancel")) { QuietButton(tr("common.cancel"), color = LocalTokens.current.muted) { close() } }
            Box(Modifier.probe("confirm-ok")) {
                if (destructive) DangerButton(confirmLabel) { close(); onConfirm() } else PrimaryButton(confirmLabel) { close(); onConfirm() }
            }
        }) { MutedText(body) }
    }
}

fun relativeTime(ms: Long?, now: Long = System.currentTimeMillis()): String {
    if (ms == null || ms <= 0) return tr("time.never")
    val s = (now - ms) / 1000
    return when {
        s < 60 -> tr("time.now")
        s < 3600 -> tr("time.min", s / 60)
        s < 86_400 -> tr("time.hour", s / 3600)
        s < 86_400 * 30 -> tr("time.day", s / 86_400)
        else -> java.text.SimpleDateFormat("yyyy-MM-dd").format(java.util.Date(ms))
    }
}
