package app.x3pro.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.DialogProperties
import app.x3pro.R

/**
 * First-launch warning (always in Arabic): the app is free, so anyone who paid
 * for it was scammed and should ask for a refund. Can only be closed with the
 * button so it is actually read.
 */
@Composable
fun FreeAppNoticeDialog(onDismiss: () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text(stringResource(R.string.ui_free_notice_title)) },
            text = { Text(stringResource(R.string.ui_free_notice_body)) },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_free_notice_ok)) }
            },
        )
    }
}
