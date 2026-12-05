package com.sekusarisu.yanami.ui.screen.server

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.CfMonitorApi
import com.sekusarisu.yanami.data.remote.MonitorClient
import com.sekusarisu.yanami.data.remote.MonitorServerConfig
import com.sekusarisu.yanami.data.remote.MonitorTurnstile
import com.sekusarisu.yanami.data.remote.PublicMonitorHttpException
import java.io.IOException
import kotlinx.coroutines.launch

@Composable
internal fun MonitorAdminScreen(
    api: CfMonitorApi,
    verify: suspend (MonitorTurnstile.Challenge) -> String,
    onBack: () -> Unit,
    onAccountRequired: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var clients by remember { mutableStateOf<List<MonitorClient>?>(null) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<Int?>(null) }
    var editor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<MonitorClient?>(null) }
    var deleting by remember { mutableStateOf<MonitorClient?>(null) }
    var terminal by remember { mutableStateOf<MonitorClient?>(null) }
    var disabling by remember { mutableStateOf<MonitorClient?>(null) }

    suspend fun perform(block: suspend () -> Unit) {
        error = null
        try {
            block()
        } catch (e: IOException) {
            if (!api.signedIn) onAccountRequired()
            else error = when (e) {
                is PublicMonitorHttpException -> when (e.statusCode) {
                    400, 422 -> R.string.cf_monitor_admin_invalid
                    403 -> R.string.cf_monitor_admin_denied
                    404 -> R.string.cf_monitor_admin_missing
                    else -> R.string.cf_monitor_admin_failed
                }
                else -> cfMonitorError(e, fallback = R.string.cf_monitor_admin_failed)
            }
        } finally {
            busy = false
        }
    }

    fun submit(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch { perform(block) }
    }

    LaunchedEffect(api) { perform { clients = api.admin.clients() } }
    BackHandler(enabled = terminal == null) { if (!busy) onBack() }
    CfMonitorPage(
        title = stringResource(R.string.cf_monitor_admin_title),
        onBack = { if (!busy) onBack() },
        onRefresh = if (busy) null else { { submit { clients = api.admin.clients() } } },
        accessAction = {
            TextButton(enabled = !busy && clients != null, onClick = { editing = null; editor = true; error = null }) {
                Text(stringResource(R.string.cf_monitor_admin_add))
            }
        }
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (!editor && deleting == null && disabling == null) {
                error?.let { item { CfMonitorError(it) } }
            }
            if (clients?.isEmpty() == true && !busy) {
                item { Text(stringResource(R.string.cf_monitor_admin_empty)) }
            }
            items(clients.orEmpty(), key = { it.id }) { client ->
                MonitorAdminRow(client, !busy,
                    onEdit = { editing = client; editor = true; error = null },
                    onTerminal = { terminal = client; error = null },
                    onDelete = { deleting = client; error = null },
                    onDisable = { disabling = client; error = null })
            }
        }
    }

    if (editor) {
        val client = editing
        MonitorClientEditor(client, busy, error, onDismiss = { editor = false; error = null }) { config ->
            submit {
                if (client == null) api.admin.add(config) else api.admin.edit(client, config)
                editor = false
                clients = api.admin.clients()
            }
        }
    }
    deleting?.let { client ->
        MonitorClientConfirmation(
            title = stringResource(R.string.cf_monitor_admin_delete_title, client.name.ifBlank { client.id }),
            message = R.string.cf_monitor_admin_delete_message,
            action = R.string.action_delete,
            busy = busy, error = error,
            dismiss = { deleting = null; error = null },
            confirm = { submit { api.admin.delete(client); deleting = null; clients = api.admin.clients() } }
        )
    }
    disabling?.let { client ->
        MonitorClientConfirmation(
            title = stringResource(R.string.monitor_terminal_disable),
            message = R.string.cf_monitor_admin_disable_message,
            action = R.string.monitor_terminal_disable,
            busy = busy, error = error,
            dismiss = { disabling = null; error = null },
            confirm = {
                submit {
                    api.terminal(client.id, verify).setEnabled(false)
                    disabling = null
                    clients = api.admin.clients()
                }
            }
        )
    }
    terminal?.let { client ->
        MonitorTerminalDialog(
            nodeName = client.name.ifBlank { client.id },
            wasEnabled = client.terminalEnabled,
            prepare = { api.terminal(client.id, verify) },
            onDismiss = {
                terminal = null
                if (!api.signedIn) onAccountRequired() else submit { clients = api.admin.clients() }
            },
            onCleanupFailure = {
                Toast.makeText(context, R.string.monitor_terminal_cleanup_failed, Toast.LENGTH_LONG).show()
            }
        )
    }
}

@Composable
private fun MonitorAdminRow(
    client: MonitorClient,
    enabled: Boolean,
    onEdit: () -> Unit,
    onTerminal: () -> Unit,
    onDelete: () -> Unit,
    onDisable: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        ListItem(
            headlineContent = { Text(client.name.ifBlank { client.id }) },
            supportingContent = {
                val status = stringResource(if (client.online) R.string.node_status_online else R.string.node_status_offline)
                val visibility = if (client.hidden) stringResource(R.string.cf_monitor_admin_hidden) else ""
                Text(listOf(client.group, status, visibility).filter(String::isNotBlank).joinToString(" · "))
            },
            trailingContent = {
                Box {
                    IconButton(enabled = enabled, onClick = { menu = true }) {
                        Icon(Icons.Default.MoreVert, stringResource(R.string.cf_monitor_admin_node_actions, client.name.ifBlank { client.id }))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.action_edit)) }, onClick = { menu = false; onEdit() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.monitor_terminal_title)) }, onClick = { menu = false; onTerminal() })
                        if (client.terminalEnabled) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.monitor_terminal_disable)) }, onClick = { menu = false; onDisable() })
                        }
                        DropdownMenuItem(text = { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) },
                            onClick = { menu = false; onDelete() })
                    }
                }
            }
        )
    }
}

@Composable
private fun MonitorClientEditor(
    client: MonitorClient?,
    busy: Boolean,
    error: Int?,
    onDismiss: () -> Unit,
    onSave: (MonitorServerConfig) -> Unit
) {
    var draft by remember(client) { mutableStateOf(client?.let(MonitorServerConfig::from) ?: MonitorServerConfig()) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(if (client == null) R.string.cf_monitor_admin_add else R.string.cf_monitor_admin_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MonitorClientField(draft.name, { draft = draft.copy(name = it) }, R.string.cf_monitor_admin_name, !busy)
                MonitorClientField(draft.group, { draft = draft.copy(group = it) }, R.string.cf_monitor_admin_group, !busy)
                MonitorClientField(draft.region, { draft = draft.copy(region = it) }, R.string.cf_monitor_admin_region, !busy)
                MonitorClientField(draft.networkInterface, { draft = draft.copy(networkInterface = it) }, R.string.cf_monitor_admin_interface, !busy)
                if (client != null) {
                    MonitorClientField(draft.tags, { draft = draft.copy(tags = it) }, R.string.cf_monitor_admin_tags, !busy)
                    MonitorClientField(draft.note, { draft = draft.copy(note = it) }, R.string.cf_monitor_admin_note, !busy, singleLine = false)
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(draft.hidden, enabled = !busy, role = Role.Checkbox) { draft = draft.copy(hidden = it) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Checkbox(draft.hidden, onCheckedChange = null, enabled = !busy)
                        Text(stringResource(R.string.cf_monitor_admin_hidden))
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { CfMonitorError(it) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && draft.isValid, onClick = { onSave(draft) }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

@Composable
private fun MonitorClientField(value: String, update: (String) -> Unit, label: Int, enabled: Boolean, singleLine: Boolean = true) {
    OutlinedTextField(value, update, label = { Text(stringResource(label)) }, enabled = enabled,
        singleLine = singleLine, maxLines = if (singleLine) 1 else 3, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun MonitorClientConfirmation(
    title: String, message: Int, action: Int, busy: Boolean, error: Int?, dismiss: () -> Unit, confirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(message))
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { CfMonitorError(it) }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = confirm) { Text(stringResource(action)) } },
        dismissButton = { TextButton(enabled = !busy, onClick = dismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}
