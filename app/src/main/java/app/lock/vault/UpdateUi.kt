package app.lock.vault

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
fun UpdateDialog() {
    val i = Updater.info ?: return
    if (!Updater.asking || Vault.progress != null || Vault.outcome != null) return
    val f = Updater.fraction
    val hindi = LocalConfiguration.current.locales[0].language == "hi"
    val notes = if (hindi) i.notesHi.ifEmpty { i.notes } else i.notes
    AlertDialog(
        onDismissRequest = { if (f == null) Updater.dismiss() },
        title = { Text(stringResource(if (i.required) R.string.update_required else R.string.update_title, i.name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                if (notes.isNotEmpty()) Text(notes)
                if (i.required) Text(stringResource(R.string.update_required_info))
                Text(stringResource(R.string.update_safe))
                if (f != null) LinearProgressIndicator({ f }, Modifier.fillMaxWidth())
                Updater.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton({ Updater.start() }, enabled = f == null) { Text(stringResource(R.string.update)) } },
        dismissButton = if (f != null) ({ TextButton({ Updater.dismiss() }) { Text(stringResource(R.string.cancel)) } })
            else if (i.required) null
            else ({ TextButton({ Updater.dismiss() }) { Text(stringResource(R.string.later)) } }),
    )
}

/** Stays on the home screen until the update is installed. */
@Composable
fun UpdateBanner() {
    val i = Updater.info ?: return
    Surface({ Updater.ask() }, Modifier.fillMaxWidth().padding(12.dp, 4.dp), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primaryContainer) {
        Row(Modifier.padding(16.dp, 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text(stringResource(if (i.required) R.string.update_required else R.string.update_title, i.name), Modifier.weight(1f))
            Text(stringResource(R.string.update), color = MaterialTheme.colorScheme.primary)
        }
    }
}
