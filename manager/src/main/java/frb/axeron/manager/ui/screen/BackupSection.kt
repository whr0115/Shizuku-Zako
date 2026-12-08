package frb.axeron.manager.ui.screen

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import frb.axeron.manager.R
import frb.axeron.manager.data.BackupManager
import frb.axeron.manager.ui.component.SettingsGroup
import frb.axeron.manager.ui.component.SettingsRow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Backup & restore lives on the Settings screen; the header beside it is rendered by the caller. */
@Composable
fun BackupSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var busy by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var exportSelection by remember { mutableStateOf(BackupManager.ALL_PARTS.toSet()) }
    var importSelection by remember { mutableStateOf(emptySet<String>()) }
    var inspect by remember { mutableStateOf(BackupManager.Inspect(false)) }
    var pendingImportUri by remember { mutableStateOf<android.net.Uri?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data
        if (result.resultCode != Activity.RESULT_OK || uri == null) return@rememberLauncherForActivityResult
        val parts = exportSelection
        scope.launch {
            busy = true
            val summary = BackupManager.export(context, uri, parts)
            busy = false
            if (summary.ok) {
                var msg = context.getString(
                    R.string.backup_export_done,
                    context.getString(if (BackupManager.PART_SETTINGS in summary.parts) R.string.backup_yes else R.string.backup_no),
                    summary.pluginFiles,
                    summary.apps
                )
                if ("server" in summary.warnings) {
                    msg += "\n" + context.getString(R.string.backup_no_server)
                }
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(
                    context,
                    context.getString(R.string.backup_failed, summary.error),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data
        if (result.resultCode != Activity.RESULT_OK || uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            val info = BackupManager.inspect(context, uri)
            busy = false
            if (!info.valid) {
                Toast.makeText(
                    context,
                    context.getString(R.string.backup_bad_file),
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }
            pendingImportUri = uri
            inspect = info
            importSelection = info.parts
            showImportDialog = true
        }
    }

    SettingsGroup {
        SettingsRow(
            iconVector = Icons.Filled.Refresh,
            label = stringResource(R.string.backup_export),
            description = stringResource(R.string.backup_export_desc),
            enabled = !busy,
            onClick = { showExportDialog = true }
        )
        SettingsRow(
            iconVector = Icons.Outlined.Layers,
            label = stringResource(R.string.backup_import),
            description = stringResource(R.string.backup_import_desc),
            enabled = !busy,
            showDivider = true,
            onClick = {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(
                        Intent.EXTRA_MIME_TYPES,
                        arrayOf("application/zip", "application/octet-stream")
                    )
                }
                importLauncher.launch(intent)
            }
        )
        if (busy) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(
                    text = stringResource(R.string.backup_busy),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 12.dp)
                )
            }
        }
    }

    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { if (!busy) showExportDialog = false },
            title = { Text(stringResource(R.string.backup_dialog_export_title)) },
            text = {
                Column {
                    Text(
                        stringResource(R.string.backup_dialog_export_msg),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    PartCheckRow(
                        stringResource(R.string.backup_part_settings),
                        BackupManager.PART_SETTINGS in exportSelection,
                        true
                    ) { on -> toggle(exportSelection, BackupManager.PART_SETTINGS, on) { exportSelection = it } }
                    PartCheckRow(
                        stringResource(R.string.backup_part_plugins),
                        BackupManager.PART_PLUGINS in exportSelection,
                        true
                    ) { on -> toggle(exportSelection, BackupManager.PART_PLUGINS, on) { exportSelection = it } }
                    PartCheckRow(
                        stringResource(R.string.backup_part_apps),
                        BackupManager.PART_APPS in exportSelection,
                        true
                    ) { on -> toggle(exportSelection, BackupManager.PART_APPS, on) { exportSelection = it } }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && exportSelection.isNotEmpty(), onClick = {
                    showExportDialog = false
                    val name = "axeron-backup-" + SimpleDateFormat(
                        "yyyyMMdd-HHmm", Locale.getDefault()
                    ).format(Date()) + ".zip"
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/zip"
                        putExtra(Intent.EXTRA_TITLE, name)
                    }
                    exportLauncher.launch(intent)
                }) { Text(stringResource(R.string.backup_action_export)) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showExportDialog = false }) {
                    Text(stringResource(R.string.backup_cancel))
                }
            }
        )
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { if (!busy) showImportDialog = false },
            title = { Text(stringResource(R.string.backup_dialog_import_title)) },
            text = {
                Column {
                    Text(
                        stringResource(
                            R.string.backup_dialog_import_msg,
                            inspect.pluginFiles,
                            inspect.apps
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    PartCheckRow(
                        stringResource(R.string.backup_part_settings),
                        BackupManager.PART_SETTINGS in importSelection,
                        BackupManager.PART_SETTINGS in inspect.parts
                    ) { on -> toggle(importSelection, BackupManager.PART_SETTINGS, on) { importSelection = it } }
                    PartCheckRow(
                        stringResource(R.string.backup_part_plugins),
                        BackupManager.PART_PLUGINS in importSelection,
                        BackupManager.PART_PLUGINS in inspect.parts
                    ) { on -> toggle(importSelection, BackupManager.PART_PLUGINS, on) { importSelection = it } }
                    PartCheckRow(
                        stringResource(R.string.backup_part_apps),
                        BackupManager.PART_APPS in importSelection,
                        BackupManager.PART_APPS in inspect.parts
                    ) { on -> toggle(importSelection, BackupManager.PART_APPS, on) { importSelection = it } }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && importSelection.isNotEmpty(), onClick = {
                    showImportDialog = false
                    val uri = pendingImportUri ?: return@TextButton
                    val parts = importSelection
                    scope.launch {
                        busy = true
                        val summary = BackupManager.import(context, uri, parts)
                        busy = false
                        if (summary.ok) {
                            var msg = context.getString(
                                R.string.backup_import_done,
                                context.getString(
                                    if (BackupManager.PART_SETTINGS in summary.parts) R.string.backup_yes
                                    else R.string.backup_no
                                ),
                                summary.pluginFiles,
                                summary.apps
                            )
                            if ("server" in summary.warnings) {
                                msg += "\n" + context.getString(R.string.backup_no_server)
                            }
                            msg += "\n" + context.getString(R.string.backup_restart_hint)
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(
                                context,
                                context.getString(R.string.backup_failed, summary.error),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }) { Text(stringResource(R.string.backup_action_import)) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showImportDialog = false }) {
                    Text(stringResource(R.string.backup_cancel))
                }
            }
        )
    }
}

private fun toggle(current: Set<String>, part: String, on: Boolean, apply: (Set<String>) -> Unit) {
    apply(if (on) current + part else current - part)
}

@Composable
private fun PartCheckRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (enabled) Modifier.clickable { onChange(!checked) } else Modifier),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onChange
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.outline
        )
    }
}
