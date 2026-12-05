package com.sekusarisu.yanami.ui.screen.server

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.*
import java.io.IOException

@Composable
internal fun NativeServerEditor(
    client: MonitorClient?, busy: Boolean, error: IOException?, onDismiss: () -> Unit,
    onDelete: (MonitorClient) -> Unit, onDeploy: (MonitorClient) -> Unit,
    onTerminal: (MonitorClient) -> Unit, onDisableTerminal: (MonitorClient) -> Unit, onSave: (MonitorClient?, MonitorServerConfig) -> Unit
) {
    var form by remember(client) { mutableStateOf(client?.let(MonitorServerConfig::from) ?: MonitorServerConfig()) }
    var advanced by remember(client) { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(if (client == null) R.string.monitor_admin_add else R.string.action_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NativeField(form.name, { form = form.copy(name = it) }, R.string.monitor_admin_name, !busy)
                NativeField(form.group, { form = form.copy(group = it) }, R.string.monitor_admin_group, !busy)
                NativeField(form.region, { form = form.copy(region = it) }, R.string.native_admin_region, !busy)
                NativeField(form.networkInterface, { form = form.copy(networkInterface = it) }, R.string.native_admin_interface, !busy)
                if (client != null) {
                    NativeField(form.tags, { form = form.copy(tags = it) }, R.string.native_admin_tags, !busy)
                    OutlinedTextField(form.note, { form = form.copy(note = it) }, Modifier.fillMaxWidth(),
                        enabled = !busy, label = { Text(stringResource(R.string.native_admin_note)) }, minLines = 2)
                    NativeToggle(form.hidden, { form = form.copy(hidden = it) }, R.string.monitor_admin_hidden, !busy)
                    NativeToggle(form.offlineNotifyDisabled, { form = form.copy(offlineNotifyDisabled = it) }, R.string.native_admin_mute_offline, !busy)
                    TextButton(onClick = { advanced = !advanced }) { Text(stringResource(R.string.native_admin_agent_settings)) }
                    if (advanced) {
                        NativeChoice(form.collectInterval, listOf(0, 1, 2, 5, 10), R.string.native_admin_collect, !busy) { form = form.copy(collectInterval = it) }
                        NativeChoice(form.reportInterval, listOf(30, 60, 120, 180), R.string.native_admin_report, !busy) { form = form.copy(reportInterval = it) }
                        NativeChoice(form.wssReportInterval, listOf(1, 2, 3, 4, 5), R.string.native_admin_wss_report, !busy) { form = form.copy(wssReportInterval = it) }
                        NativeChoice(form.connectionMode, listOf("auto", "http"), R.string.native_admin_connection, !busy) { form = form.copy(connectionMode = it) }
                        NativeChoice(form.pingMode, listOf("icmp", "tcp"), R.string.native_admin_ping, !busy) { form = form.copy(pingMode = it) }
                        NativeChoice(form.resetDay, (0..31).toList(), R.string.native_admin_reset_day, !busy) { form = form.copy(resetDay = it) }
                        NativeToggle(form.autoUpdate, { form = form.copy(autoUpdate = it) }, R.string.native_admin_auto_update, !busy)
                        Text(stringResource(R.string.native_admin_preserve), style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(enabled = !busy, onClick = { onTerminal(client) }) { Text(stringResource(R.string.monitor_terminal_title)) }
                    TextButton(enabled = !busy, onClick = { onDisableTerminal(client) }) { Text(stringResource(R.string.monitor_terminal_disable)) }
                    TextButton(enabled = !busy, onClick = { onDeploy(client) }) { Text(stringResource(R.string.native_admin_deploy)) }
                    TextButton(enabled = !busy, onClick = { onDelete(client) }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
                }
                if (!form.isValid) Text(stringResource(R.string.native_admin_invalid), color = MaterialTheme.colorScheme.error)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { AdminError(it) }
            }
        },
        confirmButton = { TextButton(enabled = !busy && form.isValid, onClick = { onSave(client, form) }) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

@Composable
private fun NativeField(value: String, change: (String) -> Unit, label: Int, enabled: Boolean, keyboard: KeyboardType = KeyboardType.Text) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), enabled = enabled,
        label = { Text(stringResource(label)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = keyboard))
}

@Composable
private fun NativeToggle(value: Boolean, change: (Boolean) -> Unit, label: Int, enabled: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(label), Modifier.weight(1f))
        Switch(value, change, enabled = enabled)
    }
}

@Composable
private fun <T> NativeChoice(value: T, options: List<T>, label: Int, enabled: Boolean, change: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
        Box {
            OutlinedButton(enabled = enabled, onClick = { expanded = true }) { Text(value.toString()) }
            DropdownMenu(expanded, { expanded = false }) {
                options.forEach { option -> DropdownMenuItem(text = { Text(option.toString()) }, onClick = { change(option); expanded = false }) }
            }
        }
    }
}

@Composable
internal fun NativeDeploymentDialog(deployment: MonitorDeployment, onDismiss: () -> Unit) {
    var docker by remember { mutableStateOf(false) }
    var revealed by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
    val command = if (docker) deployment.dockerCommand() else deployment.linuxCommand()
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.native_admin_deploy)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.native_admin_secret_warning))
            NativeToggle(docker, { docker = it; copied = false }, R.string.native_admin_docker, true)
            Text(stringResource(R.string.native_admin_deploy_hint), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { revealed = !revealed }) { Text(stringResource(if (revealed) R.string.native_admin_hide_command else R.string.native_admin_show_command)) }
            if (revealed) Text(command, style = MaterialTheme.typography.bodySmall)
            if (copied) Text(stringResource(R.string.native_admin_copied))
        } },
        confirmButton = { TextButton(onClick = {
            val clip = android.content.ClipData.newPlainText("CF-Monitor", command)
            if (android.os.Build.VERSION.SDK_INT >= 24) {
                clip.description.extras = android.os.PersistableBundle().apply {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
            }
            clipboard.setPrimaryClip(clip)
            copied = true
        }) { Text(stringResource(R.string.native_admin_copy)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
        properties = DialogProperties(securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn)
    )
}

@Composable
internal fun NativeOrderDialog(
    draft: List<MonitorClient>, busy: Boolean, error: IOException?,
    onChange: (List<MonitorClient>) -> Unit, onDismiss: () -> Unit, onSave: () -> Unit
) {
    fun move(from: Int, to: Int) = onChange(draft.toMutableList().apply { add(to, removeAt(from)) })
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.native_admin_order)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                draft.forEachIndexed { index, client ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(client.name.ifBlank { client.id }, Modifier.weight(1f))
                        TextButton(enabled = !busy && index > 0, onClick = { move(index, index - 1) }) {
                            Text(stringResource(R.string.native_admin_up))
                        }
                        TextButton(enabled = !busy && index < draft.lastIndex, onClick = { move(index, index + 1) }) {
                            Text(stringResource(R.string.native_admin_down))
                        }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { AdminError(it) }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = onSave) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}
