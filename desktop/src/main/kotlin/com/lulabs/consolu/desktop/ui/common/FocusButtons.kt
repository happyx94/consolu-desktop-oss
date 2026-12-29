package com.lulabs.consolu.desktop.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/*
 * Drop-in replacements for the Material 3 buttons (same names and parameters as the ones this app uses) that add the
 * app's 2 dp keyboard focus ring ([focusRing]); Material's own focus cue is a faint state layer that is easy to miss
 * on a desktop. Files import these instead of androidx.compose.material3.Button / TextButton / OutlinedButton /
 * IconButton. Their default shape is the app's 10 dp rounded rectangle (the Kit buttons' shape), not Material's pill.
 */

val AppButtonShape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp)

@Composable
fun Button(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = AppButtonShape,
    colors: ButtonColors = ButtonDefaults.buttonColors(), border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding, ringRadius: androidx.compose.ui.unit.Dp = 10.dp, content: @Composable RowScope.() -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    androidx.compose.material3.Button(onClick, modifier.focusRing(src, ringRadius), enabled, shape, colors, border = border,
        contentPadding = contentPadding, interactionSource = src, content = content)
}

@Composable
fun TextButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = AppButtonShape,
    colors: ButtonColors = ButtonDefaults.textButtonColors(), border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding, ringRadius: androidx.compose.ui.unit.Dp = 10.dp, content: @Composable RowScope.() -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    androidx.compose.material3.TextButton(onClick, modifier.focusRing(src, ringRadius), enabled, shape, colors, border = border,
        contentPadding = contentPadding, interactionSource = src, content = content)
}

@Composable
fun OutlinedButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = AppButtonShape,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(), border: BorderStroke? = ButtonDefaults.outlinedButtonBorder(enabled),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding, ringRadius: androidx.compose.ui.unit.Dp = 10.dp, content: @Composable RowScope.() -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    androidx.compose.material3.OutlinedButton(onClick, modifier.focusRing(src, ringRadius), enabled, shape, colors, border = border,
        contentPadding = contentPadding, interactionSource = src, content = content)
}

@Composable
fun IconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    val src = remember { MutableInteractionSource() }
    androidx.compose.material3.IconButton(onClick = onClick, modifier = modifier.focusRing(src, 20.dp), enabled = enabled, interactionSource = src, content = content)
}
