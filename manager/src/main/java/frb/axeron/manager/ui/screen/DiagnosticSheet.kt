package frb.axeron.manager.ui.screen

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import frb.axeron.api.Axeron
import frb.axeron.manager.R
import frb.axeron.shared.AxeronApiConstant
import frb.axeron.shared.PathHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest

/** A read-only health check: what the server, the permissions and the module folder look like. */
private data class DiagnosticLine(val label: String, val value: String, val ok: Boolean? = null)

private fun Context.hasPermission(name: String): Boolean =
    ContextCompat.checkSelfPermission(this, name) == PackageManager.PERMISSION_GRANTED

private fun signatureSha256(context: Context): String = runCatching {
    val pm = context.packageManager
    val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            .signingInfo?.apkContentsSigners?.firstOrNull()
    } else {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            .signatures?.firstOrNull()
    }
    val bytes = info?.toByteArray() ?: return@runCatching ""
    MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString(":") { "%02X".format(it.toInt() and 0xFF) }
}.getOrDefault("")

private suspend fun collectDiagnostics(context: Context): List<DiagnosticLine> =
    withContext(Dispatchers.IO) {
        val yes = context.getString(R.string.diag_status_ok)
        val no = context.getString(R.string.diag_status_off)
        val unknown = context.getString(R.string.diag_unknown)
        val out = mutableListOf<DiagnosticLine>()

        val running = runCatching { Axeron.pingBinder() }.getOrDefault(false)
        out += DiagnosticLine(
            context.getString(R.string.diag_service),
            if (running) yes else no,
            running
        )

        val isRoot = runCatching { Axeron.getAxeronInfo().isRoot() }.getOrDefault(false)
        out += DiagnosticLine(
            context.getString(R.string.diag_mode),
            context.getString(if (isRoot) R.string.diag_mode_root else R.string.diag_mode_shell)
        )

        val shizuku = runCatching { Axeron.getShizukuService() != null }.getOrDefault(false)
        out += DiagnosticLine(
            context.getString(R.string.diag_shizuku),
            if (shizuku) yes else no,
            shizuku
        )

        val secure = context.hasPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
        out += DiagnosticLine(
            context.getString(R.string.diag_perm_secure),
            if (secure) yes else no,
            secure
        )
        val settings = context.hasPermission(Manifest.permission.WRITE_SETTINGS)
        out += DiagnosticLine(
            context.getString(R.string.diag_perm_settings),
            if (settings) yes else no,
            settings
        )

        val fs = runCatching { Axeron.newFileService() }.getOrNull()
        val pluginDir = runCatching {
            PathHelper.getWorkingPath(isRoot, AxeronApiConstant.folder.PARENT_PLUGIN).absolutePath
        }.getOrDefault(unknown)
        val readable = fs != null && runCatching { fs.exists(pluginDir) }.getOrDefault(false)
        out += DiagnosticLine(
            context.getString(R.string.diag_plugin_dir),
            "$pluginDir · ${if (readable) yes else no}",
            readable
        )

        val pluginCount = runCatching { Axeron.getPlugins().size }.getOrDefault(-1)
        out += DiagnosticLine(
            context.getString(R.string.diag_plugins),
            if (pluginCount >= 0) pluginCount.toString() else unknown,
            if (pluginCount >= 0) null else false
        )

        val appsFile = runCatching {
            java.io.File(
                PathHelper.getWorkingPath(isRoot, AxeronApiConstant.folder.PARENT_BINARY),
                "added_apps.txt"
            ).absolutePath
        }.getOrNull()
        val appsCount = if (fs != null && appsFile != null) {
            runCatching {
                if (!fs.exists(appsFile)) 0
                else fs.setFileInputStream(appsFile).use {
                    it.bufferedReader().readLines().count { line -> line.isNotBlank() }
                }
            }.getOrDefault(-1)
        } else -1
        out += DiagnosticLine(
            context.getString(R.string.diag_granted_apps),
            if (appsCount >= 0) appsCount.toString() else unknown,
            if (appsCount >= 0) null else false
        )

        out += DiagnosticLine(
            context.getString(R.string.diag_signature),
            signatureSha256(context).ifBlank { unknown }
        )

        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }.getOrDefault(unknown)
        out += DiagnosticLine(context.getString(R.string.diag_app_version), version.ifBlank { unknown })
        out += DiagnosticLine(
            context.getString(R.string.diag_package),
            context.packageName
        )
        out += DiagnosticLine(
            context.getString(R.string.diag_device),
            "${Build.BRAND} ${Build.MODEL}".trim()
        )
        out += DiagnosticLine(
            context.getString(R.string.diag_android),
            "Android ${Build.VERSION.RELEASE} · SDK ${Build.VERSION.SDK_INT}"
        )
        out += DiagnosticLine(
            context.getString(R.string.diag_abi),
            Build.SUPPORTED_ABIS.joinToString(", ")
        )
        out
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var lines by remember { mutableStateOf<List<DiagnosticLine>?>(null) }

    LaunchedEffect(Unit) { lines = collectDiagnostics(context) }

    ModalBottomSheet(
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        onDismissRequest = onDismiss
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = stringResource(R.string.diag_title),
                style = MaterialTheme.typography.titleLarge
            )
            Text(
                text = stringResource(R.string.diag_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))

            val current = lines
            if (current == null) {
                Text(
                    text = stringResource(R.string.diag_loading),
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                current.forEach { line ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = line.label,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = line.value,
                            style = MaterialTheme.typography.bodySmall,
                            color = when (line.ok) {
                                true -> MaterialTheme.colorScheme.primary
                                false -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.weight(1.4f)
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                FilledTonalButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val text = buildString {
                            appendLine("Axeron 诊断 / Diagnostics")
                            current.forEach { appendLine("${it.label}: ${it.value}") }
                        }
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Axeron 诊断", text))
                        Toast.makeText(
                            context,
                            context.getString(R.string.diag_copied),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                ) { Text(stringResource(R.string.diag_copy)) }
                Text(
                    text = stringResource(R.string.diag_help),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
