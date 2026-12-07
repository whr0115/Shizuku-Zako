package frb.axeron.manager.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import frb.axeron.manager.R
import frb.axeron.manager.ui.theme.AxManagerTheme
import frb.axeron.manager.zako.identity.IdentityRuntime
import frb.axeron.manager.zako.root.ZakoRootManagerActivity

/**
 * ZAKO：首次启动的身份闸门。
 * 只有 ADB / root 两条路，选完写进 SharedPreferences，之后直接放行到 AxActivity。
 * root 再分内核级（KernelSU）与用户级（Magisk），进独立管理器。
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

        val p = prefs()
        val force = intent.getBooleanExtra(EXTRA_FORCE, false)
        val saved = p.getString(KEY, null)

        if (!force && saved != null) {
            goMain()
            return
        }

        setContent {
            AxManagerTheme { _ ->
                IdentityGateScreen(
                    current = saved,
                    onAdb = {
                        p.edit().putString(KEY, IdentityRuntime.ADB).apply()
                        IdentityRuntime.apply(IdentityRuntime.ADB, this@IdentityGateActivity)
                        goMain()
                    },
                    onRoot = { backendId -> goRoot(backendId) }
                )
            }
        }
    }

    private fun goMain() {
        startActivity(Intent(this, AxActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    private fun goRoot(backendId: String) {
        prefs().edit()
            .putString(KEY, IdentityRuntime.ROOT)
            .putString("root_backend", backendId)
            .apply()
        IdentityRuntime.apply(IdentityRuntime.ROOT, this)
        startActivity(
            Intent(this, ZakoRootManagerActivity::class.java)
                .putExtra(ZakoRootManagerActivity.EXTRA_BACKEND, backendId)
        )
        finish()
    }

    private fun prefs() = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

@Composable
private fun IdentityGateScreen(
    current: String?,
    onAdb: () -> Unit,
    onRoot: (String) -> Unit
) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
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

            GateCard(
                title = stringResource(R.string.zako_identity_adb),
                desc = stringResource(R.string.zako_identity_adb_desc),
                chosen = current == IdentityRuntime.ADB,
                onPick = onAdb
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.zako_identity_root),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.zako_identity_root_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.zako_root_backend_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { onRoot("kernelsu") }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.zako_root_backend_ksu))
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { onRoot("magisk") }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.zako_root_backend_magisk))
                        }
                    }
                }
            }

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
private fun GateCard(title: String, desc: String, chosen: Boolean, onPick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (chosen) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(text = desc, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            Button(onClick = onPick, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.zako_identity_pick))
            }
        }
    }
}
