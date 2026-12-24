package com.sovereign.app

import androidx.compose.ui.res.stringResource
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight

/**
 * One reusable "are you sure?" gate for advanced / destructive root actions, so a
 * beginner can't fire an irreversible or risky root operation — revoking grants,
 * flashing a module — with a single tap.
 *
 * Render it once (when a pending-action state is non-null) and drive it from a
 * state var at the call site:
 *
 *   var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
 *   ...
 *   Button(onClick = { pending = { doTheRiskyThing() } }) { Text(stringResource(R.string.apply)) }
 *   ...
 *   pending?.let { action ->
 *       ConfirmActionDialog(
 *           title = "Apply profile?",
 *           message = "This revokes every grant that isn't in the snapshot.",
 *           confirmText = "Apply",
 *           onConfirm = { pending = null; action() },
 *           onDismiss = { pending = null },
 *       )
 *   }
 *
 * Colours follow the active app theme so it matches the dark UI.
 */
@Composable
fun ConfirmActionDialog(
    title: String,
    message: String,
    confirmText: String = tr(R.string.cg_continue),
    dismissText: String = tr(R.string.cancel),
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val theme = currentTheme()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = theme.cardFill,
        title = { Text(title, color = theme.bodyText, fontWeight = FontWeight.Bold) },
        text = { Text(message, color = theme.mutedText) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmText, color = theme.accent, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(dismissText, color = theme.mutedText)
            }
        },
    )
}
