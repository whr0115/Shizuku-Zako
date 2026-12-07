package frb.axeron.manager.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import frb.axeron.manager.R
import frb.axeron.manager.ui.theme.AxManagerTheme
import frb.axeron.manager.zako.identity.IdentityRuntime

/**
 * ZAKO 阶段一：首次启动的四身份闸门。
 * 不碰 AxManager 的 Compose 导航图，只在 LAUNCHER 这一层拦一次。
 * 选完写进 SharedPreferences，之后直接放行到 AxActivity。
 */
class IdentityGateActivity : ComponentActivity() {

    companion object {
        const val EXTRA_FORCE = "zako_force_reselect"
        private const val PREFS = "zako_identity"
        private const val KEY = "mode"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val force = intent.getBooleanExtra(EXTRA_FORCE, false)
        val saved = prefs.getString(KEY, null)

        if (!force && saved != null) {
            goMain()
            return
        }

        setContent {
            AxManagerTheme { _ ->
                IdentityScreen(
                    current = saved,
                    onPick = { mode ->
                        prefs.edit().putString(KEY, mode).apply()
                        IdentityRuntime.apply(mode, this@IdentityGateActivity)
                        goMain()
                    }
                )
            }
        }
    }

    private fun goMain() {
        startActivity(Intent(this, AxActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}

@Composable
private fun IdentityScreen(current: String?, onPick: (String) -> Unit) {
    val context = LocalContext.current
    val dhizukuInstalled = remember { IdentityRuntime.isDhizukuInstalled(context) }
    val dhizukuActive = remember { IdentityRuntime.isDhizukuDeviceOwner(context) }
    val showOwnerTools = remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 36.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.zako_identity_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = stringResource(R.string.zako_identity_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))

            IdentityCard(
                title = stringResource(R.string.zako_identity_adb),
                desc = stringResource(R.string.zako_identity_adb_desc),
                chosen = current == IdentityRuntime.ADB,
                onPick = { onPick(IdentityRuntime.ADB) }
            )
            IdentityCard(
                title = stringResource(R.string.zako_identity_root),
                desc = stringResource(R.string.zako_identity_root_desc),
                chosen = current == IdentityRuntime.ROOT,
                onPick = { onPick(IdentityRuntime.ROOT) }
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.zako_identity_owner),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.zako_identity_owner_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (dhizukuInstalled) {
                            stringResource(R.string.zako_identity_dhizuku_installed)
                        } else {
                            stringResource(R.string.zako_identity_dhizuku_missing)
                        } + " / " + if (dhizukuActive) {
                            stringResource(R.string.zako_identity_dhizuku_active)
                        } else {
                            stringResource(R.string.zako_identity_dhizuku_inactive)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { onPick(IdentityRuntime.OWNER) }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.zako_identity_pick))
                        }
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { showOwnerTools.value = !showOwnerTools.value }) {
                            Text(stringResource(R.string.zako_identity_dhizuku_btn))
                        }
                    }
                    if (showOwnerTools.value) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.zako_identity_cmd_label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = IdentityRuntime.ACTIVATE_COMMAND,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(modifier = Modifier.fillMaxWidth()) {
                            TextButton(onClick = {
                                IdentityRuntime.openDhizuku(context)
                            }) {
                                Text(stringResource(R.string.zako_identity_dhizuku_btn))
                            }
                            TextButton(onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("dhizuku", IdentityRuntime.ACTIVATE_COMMAND))
                                Toast.makeText(context, R.string.zako_identity_copied, Toast.LENGTH_SHORT).show()
                            }) {
                                Text(stringResource(R.string.zako_identity_cmd_btn))
                            }
                        }
                    }
                }
            }

            IdentityCard(
                title = stringResource(R.string.zako_identity_both),
                desc = stringResource(R.string.zako_identity_both_desc),
                chosen = current == IdentityRuntime.ADB_OWNER,
                onPick = { onPick(IdentityRuntime.ADB_OWNER) }
            )

            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.zako_identity_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun IdentityCard(title: String, desc: String, chosen: Boolean, onPick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (chosen) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            Button(onClick = onPick, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.zako_identity_pick))
            }
        }
    }
}
