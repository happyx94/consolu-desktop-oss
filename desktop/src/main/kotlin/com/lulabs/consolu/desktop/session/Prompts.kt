package com.lulabs.consolu.desktop.session

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import com.lulabs.consolu.desktop.ui.common.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import com.lulabs.consolu.desktop.ui.common.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.lulabs.consolu.desktop.ui.common.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.lulabs.consolu.desktop.ui.common.probe
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import com.lulabs.consolu.desktop.i18n.tr
import com.lulabs.consolu.service.Prompt

/** The current prompt as its own small window (always above the terminal, which is a heavyweight Swing component). */
@Composable
internal fun PromptDialog(engine: SessionEngine, p: Prompt) {
    val title = when (p) {
        is Prompt.HostKey -> tr("hostkey.new.title")
        is Prompt.Password -> tr("auth.password.title")
        is Prompt.KeyboardInteractive -> tr("auth.ki.title")
        is Prompt.AccessSignIn -> tr("access.title")
    }
    val height = when (p) { is Prompt.KeyboardInteractive -> 260 + 72 * p.prompts.size; is Prompt.HostKey -> 400; else -> 340 }
    val state = rememberDialogState(position = WindowPosition(Alignment.Center), size = DpSize(500.dp, height.coerceAtMost(620).dp))
    DialogWindow(onCloseRequest = { cancel(engine, p) }, state = state, title = title, resizable = false) {
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Who(p)
                when (p) {
                    is Prompt.HostKey -> HostKeyBody(engine, p)
                    is Prompt.Password -> PasswordBody(engine, p)
                    is Prompt.KeyboardInteractive -> KiBody(engine, p)
                    is Prompt.AccessSignIn -> AccessBody(engine, p)
                }
            }
        }
    }
}

private fun cancel(engine: SessionEngine, p: Prompt) {
    if (p is Prompt.AccessSignIn) engine.prompts.cancelAccess(p) else p.cancel()
    engine.prompts.prune()
}

@Composable
private fun Who(p: Prompt) {
    val hop = p.hop
    val line = if (hop != null) tr("prompt.forHop", hop.index, hop.count, hop.host.displayName, p.session.host.displayName)
    else tr("prompt.forHost", p.session.host.displayName)
    Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Actions(cancelLabel: String = tr("common.cancel"), onCancel: () -> Unit, okLabel: String, okEnabled: Boolean = true, onOk: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onCancel) { Text(cancelLabel) }
        Spacer(Modifier.width(8.dp))
        Button(onClick = onOk, enabled = okEnabled, modifier = Modifier.probe("prompt-ok")) { Text(okLabel) }
    }
}

@Composable
private fun HostKeyBody(engine: SessionEngine, p: Prompt.HostKey) {
    val cs = MaterialTheme.colorScheme
    Text(tr("hostkey.new.body"), style = MaterialTheme.typography.bodyMedium)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainerHighest).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(p.keyType, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        Text(p.fingerprint, fontFamily = com.lulabs.consolu.desktop.ui.theme.UiFonts.mono, style = MaterialTheme.typography.bodyMedium)
    }
    Text(tr("hostkey.new.hint"), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    Actions(onCancel = { cancel(engine, p) }, okLabel = tr("hostkey.new.trust")) { engine.prompts.acceptHostKey(p) }
}

@Composable
private fun SecretField(value: String, onChange: (String) -> Unit, label: String, echo: Boolean = false, focus: FocusRequester? = null, onDone: () -> Unit) {
    var show by remember { mutableStateOf(echo) }
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = if (echo) KeyboardType.Text else KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        trailingIcon = if (echo) null else ({
            IconButton(onClick = { show = !show }) { Icon(if (show) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, tr(if (show) "auth.hide" else "auth.show")) }
        }),
        modifier = Modifier.fillMaxWidth().then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
            .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { onDone(); true } else false },
    )
}

@Composable
private fun PasswordBody(engine: SessionEngine, p: Prompt.Password) {
    var pw by remember { mutableStateOf("") }
    var save by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val submit = {
        if (pw.isNotEmpty()) {
            val c = pw.toCharArray(); p.submit(c, save); c.fill('\u0000'); pw = ""; engine.prompts.prune()
        }
    }
    if (p.retry) Text(tr("auth.password.wrong"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    val label = p.prompt.trim().trimEnd(':').ifBlank { tr("auth.password.label") }
    SecretField(pw, { pw = it }, label, focus = focus, onDone = submit)
    // 0.1.21: an inline jump hop has no saved host to remember the password on
    if (p.canRemember) Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(save, { save = it })
        Text(tr("auth.password.save"), style = MaterialTheme.typography.bodyMedium)
    }
    Actions(onCancel = { cancel(engine, p) }, okLabel = tr("auth.signIn"), okEnabled = pw.isNotEmpty(), onOk = submit)
    LaunchedEffect(Unit) { try { focus.requestFocus() } catch (_: Exception) { } }
}

@Composable
private fun KiBody(engine: SessionEngine, p: Prompt.KeyboardInteractive) {
    val answers = remember { mutableStateListOf<String>().apply { repeat(p.prompts.size) { add("") } } }
    val focus = remember { FocusRequester() }
    val submit = {
        val list = answers.map { it.toCharArray() }
        p.submit(list); list.forEach { it.fill('\u0000') }; engine.prompts.prune()
    }
    if (p.name.isNotBlank()) Text(p.name, style = MaterialTheme.typography.titleSmall)
    if (p.instruction.isNotBlank()) Text(p.instruction, style = MaterialTheme.typography.bodyMedium)
    p.prompts.forEachIndexed { i, kp ->
        SecretField(answers[i], { answers[i] = it }, kp.text.trim().trimEnd(':').ifBlank { tr("auth.ki.answer") }, echo = kp.echo,
            focus = if (i == 0) focus else null, onDone = { if (i == p.prompts.lastIndex) submit() })
    }
    Actions(onCancel = { cancel(engine, p) }, okLabel = tr("auth.signIn"), onOk = submit)
    LaunchedEffect(Unit) { try { if (p.prompts.isNotEmpty()) focus.requestFocus() } catch (_: Exception) { } }
}

@Composable
private fun AccessBody(engine: SessionEngine, p: Prompt.AccessSignIn) {
    var ui by remember { mutableStateOf<PromptCenter.AccessUi>(PromptCenter.AccessUi.Starting) }
    LaunchedEffect(p) { engine.prompts.startAccess(p) { ui = it } }
    val cs = MaterialTheme.colorScheme
    Text(tr(if (p.expired) "access.body.expired" else "access.body", p.accessHostname), style = MaterialTheme.typography.bodyMedium)
    when (val u = ui) {
        is PromptCenter.AccessUi.Starting -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text(tr("access.starting"))
        }
        is PromptCenter.AccessUi.Waiting -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text(tr("access.waiting"))
            }
            TextButton(onClick = { engine.shell.openBrowser(u.url) }) { Text(tr("access.openAgain")) }
        }
        is PromptCenter.AccessUi.Failed -> Text(u.message, color = cs.error, style = MaterialTheme.typography.bodyMedium)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = { cancel(engine, p) }) { Text(tr("common.cancel")) }
    }
}
