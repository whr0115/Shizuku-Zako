package frb.axeron.manager.zako.root

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import frb.axeron.manager.R
import frb.axeron.manager.ui.AxActivity
import frb.axeron.manager.ui.theme.AxManagerTheme
import frb.axeron.manager.zako.flash.ZakoBackupManager
import frb.axeron.manager.zako.flash.ZakoPartitionDetector

/**
 * ZAKO 阶段 5：按身份动态切换的 root 管理器。
 * 独立 Activity，完全不进 AxManager 的导航图，
 * 所以 ADB / 超管 / ADB+超管 三条路一行代码都不受影响。
 */
class ZakoRootManagerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_BACKEND = "zako.root.backend"
        private const val PREFS = "zako_identity"

        fun backendFrom(context: Context, extra: String?): ZakoBackend {
            val id = extra
                ?: context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString("root_backend", null)
            return ZakoBackend.fromId(id)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val backend = backendFrom(this, intent.getStringExtra(EXTRA_BACKEND))
        setContent {
            AxManagerTheme { _ -> RootManagerScreen(backend) }
        }
    }
}

@androidx.compose.runtime.Composable
private fun RootManagerScreen(backend: ZakoBackend) {
    val context = LocalContext.current
    val tab = remember { mutableStateOf(0) }
    val status = remember { mutableStateOf<ZakoBackendStatus?>(null) }
    val modules = remember { mutableStateOf(emptyList<ZakoRootRepository.Module>()) }
    val apps = remember { mutableStateOf(emptyList<ZakoRootRepository.AppGrant>()) }
    val logText = remember { mutableStateOf("") }
    val shellInput = remember { mutableStateOf("") }
    val shellOut = remember { mutableStateOf("") }
    val imagePath = remember { mutableStateOf<String?>(null) }
    val partition = remember { mutableStateOf<String?>(null) }
    val partitions = remember { mutableStateOf(emptyList<ZakoPartitionDetector.Candidate>()) }

    val pickImg = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val dir = java.io.File(context.filesDir, "zako-flash").apply { mkdirs() }
            val out = java.io.File(dir, "boot.img")
            context.contentResolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { input.copyTo(it) }
            }
            imagePath.value = out.absolutePath
            logText.value = "IMG: ${out.absolutePath} (${out.length()} bytes)"
        } catch (t: Throwable) {
            logText.value = "IMG_ERROR: ${t.message}"
        }
    }

    fun refresh() {
        status.value = ZakoRootRepository.status(backend)
        modules.value = ZakoRootRepository.modules()
        apps.value = ZakoRootRepository.apps(backend)
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = backend.label + " · " + stringResource(R.string.zako_root_manager),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = stringResource(R.string.zako_root_manager_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                val labels = listOf(
                    R.string.zako_root_tab_status, R.string.zako_root_tab_install,
                    R.string.zako_root_tab_apps, R.string.zako_root_tab_modules,
                    R.string.zako_root_tab_logs, R.string.zako_root_tab_shell
                )
                labels.forEachIndexed { i, res ->
                    TextButton(onClick = {
                        tab.value = i
                        if (i == 0) refresh()
                        if (i == 2) apps.value = ZakoRootRepository.apps(backend)
                        if (i == 3) modules.value = ZakoRootRepository.modules()
                        if (i == 4) logText.value = ZakoRootRepository.logs(backend)
                    }) {
                        Text(
                            text = stringResource(res),
                            fontWeight = if (tab.value == i) FontWeight.Bold else FontWeight.Normal,
                            color = if (tab.value == i) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            when (tab.value) {
                0 -> StatusTab(status.value, onRefresh = { refresh() })
                1 -> InstallTab(
                    backend = backend,
                    imagePath = imagePath.value,
                    partitions = partitions.value,
                    partition = partition.value,
                    onPickImg = { pickImg.launch("*/*") },
                    onProbe = {
                        val r = ZakoPartitionDetector.detect(
                            exec = { s -> ZakoRootRepository.sh(s).out }
                        )
                        partitions.value = r.candidates
                        partition.value = r.preferred?.name
                        logText.value = r.probeOutput
                    },
                    onPartition = { partition.value = it },
                    onFlash = {
                        val img = imagePath.value
                        if (img == null) {
                            Toast.makeText(context, R.string.zako_root_pick_img, Toast.LENGTH_SHORT).show()
                        } else {
                            val o = ZakoInstallWizard.run(context, backend, img, partition.value)
                            logText.value = o.log.joinToString("\n") +
                                (if (o.fastbootCommands.isNotBlank()) "\n\n" + o.fastbootCommands else "")
                            if (o.needReboot) {
                                Toast.makeText(context, R.string.zako_root_reboot_hint, Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    onRestore = {
                        val p = partition.value ?: "boot"
                        logText.value = ZakoRootRepository.sh(
                            "TARGET=\$(readlink -f /dev/block/by-name/$p)\n" +
                                ZakoBackupManager.restoreScript(p)
                        ).out
                    },
                    logText = logText.value
                )
                2 -> AppsTab(apps.value, onRevoke = { pkg ->
                    logText.value = ZakoRootRepository.revoke(backend, pkg).out
                    apps.value = ZakoRootRepository.apps(backend)
                })
                3 -> ModulesTab(modules.value, onToggle = { id, on ->
                    logText.value = ZakoRootRepository.setEnabled(id, on).out
                    modules.value = ZakoRootRepository.modules()
                }, onRemove = { id ->
                    logText.value = ZakoRootRepository.remove(id).out
                    modules.value = ZakoRootRepository.modules()
                })
                4 -> LogTab(logText.value)
                5 -> ShellTab(shellInput.value, shellOut.value,
                    onInput = { shellInput.value = it },
                    onRun = { shellOut.value = ZakoRootRepository.terminal(shellInput.value).out })
            }

            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = {
                context.startActivity(
                    Intent(context, AxActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.zako_root_back_home))
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun StatusTab(s: ZakoBackendStatus?, onRefresh: () -> Unit) {
    Card(colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            if (s == null || !s.present) {
                Text(stringResource(R.string.zako_root_not_running),
                    style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                Button(onClick = onRefresh) { Text(stringResource(R.string.zako_root_refresh)) }
            } else {
                InfoLine(stringResource(R.string.zako_root_running), s.backend.label)
                InfoLine(stringResource(R.string.zako_root_version), s.version)
                InfoLine(stringResource(R.string.zako_root_uid), s.uid)
                InfoLine(stringResource(R.string.zako_root_module_count), s.moduleCount.toString())
                InfoLine(stringResource(R.string.zako_root_app_count), s.appCount.toString())
                Spacer(Modifier.height(8.dp))
                Button(onClick = onRefresh) { Text(stringResource(R.string.zako_root_refresh)) }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun InfoLine(k: String, v: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(k, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(v, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
    }
}

@androidx.compose.runtime.Composable
private fun InstallTab(
    backend: ZakoBackend, imagePath: String?, partitions: List<ZakoPartitionDetector.Candidate>,
    partition: String?, onPickImg: () -> Unit, onProbe: () -> Unit,
    onPartition: (String) -> Unit, onFlash: () -> Unit, onRestore: () -> Unit,
    logText: String
) {
    Card(colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(backend.label + " · " + stringResource(R.string.zako_root_tab_install),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onPickImg, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.zako_root_pick_img))
            }
            imagePath?.let {
                Text(it, style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onProbe, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.zako_root_partition))
                }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onFlash, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.zako_root_patch))
                }
            }
            if (partitions.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.zako_root_confirm_partition),
                    style = MaterialTheme.typography.labelMedium)
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    partitions.forEach { c ->
                        TextButton(onClick = { onPartition(c.name) }) {
                            Text(c.name, fontWeight = if (c.name == partition)
                                FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
                partition?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary)
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onRestore, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.zako_root_restore))
            }
            if (logText.isNotBlank()) LogBlock(logText)
        }
    }
}

@androidx.compose.runtime.Composable
private fun AppsTab(apps: List<ZakoRootRepository.AppGrant>, onRevoke: (String) -> Unit) {
    if (apps.isEmpty()) {
        Text(stringResource(R.string.zako_root_empty))
        return
    }
    apps.forEach { a ->
        Card(colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
            Row(modifier = Modifier.padding(12.dp)) {
                Text(a.pkg, style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                TextButton(onClick = { onRevoke(a.pkg) }) {
                    Text(stringResource(R.string.zako_root_remove))
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun ModulesTab(
    list: List<ZakoRootRepository.Module>,
    onToggle: (String, Boolean) -> Unit, onRemove: (String) -> Unit
) {
    if (list.isEmpty()) {
        Text(stringResource(R.string.zako_root_empty))
        return
    }
    list.forEach { m ->
        Card(colors = CardDefaults.cardColors(
            containerColor = if (m.enabled) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerLow),
            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(m.name, style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold)
                Text(m.id + " · v" + m.version,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (m.description.isNotBlank()) {
                    Text(m.description, style = MaterialTheme.typography.bodySmall)
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { onToggle(m.id, !m.enabled) }) {
                        Text(stringResource(R.string.zako_root_toggle) +
                            (if (m.enabled) " ✓" else ""))
                    }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { onRemove(m.id) }) {
                        Text(stringResource(R.string.zako_root_remove))
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun LogTab(text: String) {
    Card(colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(stringResource(R.string.zako_root_log),
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(text.ifBlank { stringResource(R.string.zako_root_empty) },
                style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
    }
}

@androidx.compose.runtime.Composable
private fun ShellTab(input: String, out: String, onInput: (String) -> Unit, onRun: () -> Unit) {
    Card(colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            OutlinedTextField(
                value = input, onValueChange = onInput,
                label = { Text(stringResource(R.string.zako_root_shell_hint)) },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = onRun, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.zako_root_shell_run))
            }
            if (out.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(out, style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace)
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun LogBlock(text: String) {
    Spacer(Modifier.height(8.dp))
    Text(text, style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}
