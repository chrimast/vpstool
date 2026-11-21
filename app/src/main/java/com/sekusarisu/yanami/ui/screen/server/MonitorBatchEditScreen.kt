package com.sekusarisu.yanami.ui.screen.server

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.*
import kotlinx.coroutines.launch

@Composable
internal fun MonitorBatchEditScreen(
    api: MonitorAdminApi, onBack: () -> Unit, onServersChanged: () -> Unit = {},
    initiallySelectedIds: Set<String> = emptySet()
) {
    var clients by remember(api) { mutableStateOf<List<MonitorClient>?>(null) }
    var selected by remember(api) { mutableStateOf(initiallySelectedIds) }
    var changes by remember(api) { mutableStateOf(emptyMap<MonitorBatchField, String>()) }
    var busy by remember(api) { mutableStateOf(true) }
    var confirmation by remember(api) { mutableStateOf(false) }
    var message by remember(api) { mutableStateOf<String?>(null) }
    var reload by remember(api) { mutableIntStateOf(0) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val serversChanged by rememberUpdatedState(onServersChanged)

    LaunchedEffect(api, reload) {
        busy = true
        try {
            api.runMonitorOperation({ message = context.getString(it) }) {
                val current = api.clients()
                clients = current
                selected = selected.intersect(current.map { it.id }.toSet())
            }
        } finally {
            busy = false
        }
    }
    val enabled = !busy && api.signedIn
    val valid = selected.isNotEmpty() && changes.isNotEmpty() && changes.all { it.key.accepts(it.value) }
    MonitorOperationLayout(R.string.monitor_ops_batch, busy, onBack) { padding ->
        val rows = clients.orEmpty()
        LazyColumn(contentPadding = padding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text(stringResource(R.string.monitor_ops_batch_description)) }
            if (clients?.isEmpty() == true) item { Text(stringResource(R.string.monitor_ops_batch_empty)) }
            items(rows, key = { "node:${it.id}" }) { client ->
                BatchCheckbox(client.name.ifBlank { client.id }, client.id in selected, enabled) {
                    selected = if (it) selected + client.id else selected - client.id
                }
            }
            if (rows.isNotEmpty()) {
                item { HorizontalDivider() }
                items(MonitorBatchField.entries, key = { "field:${it.key}" }) { field ->
                    val value = changes[field]
                    val label = stringResource(field.label)
                    val update: (String) -> Unit = { changes = changes + (field to it) }
                    Column {
                        BatchCheckbox(label, value != null, enabled) { checked ->
                            changes = if (checked) changes + (field to if (field.flag) "0" else "") else changes - field
                        }
                        if (value != null) {
                            if (field.flag) {
                                MonitorOperationSwitch(label, value == "1", enabled) { update(if (it) "1" else "0") }
                            } else {
                                OutlinedTextField(value, update, enabled = enabled, label = { Text(label) },
                                    modifier = Modifier.fillMaxWidth(), singleLine = true, isError = !field.accepts(value))
                            }
                        }
                    }
                }
                item {
                    Button(onClick = { confirmation = true }, enabled = enabled && valid) {
                        Text(stringResource(R.string.monitor_ops_save))
                    }
                }
            }
            message?.let { status -> item { Text(status) } }
            if (clients == null && enabled) item {
                OutlinedButton(onClick = { message = null; reload++ }) { Text(stringResource(R.string.monitor_ops_retry)) }
            }
        }
    }
    if (confirmation) {
        MonitorOperationConfirm(R.string.monitor_ops_batch, stringResource(R.string.monitor_ops_batch_confirm, selected.size),
            onDismiss = { confirmation = false }, onConfirm = {
                confirmation = false
                if (enabled && valid) {
                    val targetIds = selected
                    val patch = changes
                    busy = true
                    message = null
                    scope.launch {
                        try {
                            api.runMonitorOperation({ message = context.getString(it) }) {
                                val result = api.batchEdit(targetIds, patch)
                                val failed = result.failedId
                                message = if (failed == null) context.getString(R.string.monitor_ops_batch_saved, result.updated)
                                else context.getString(R.string.monitor_ops_batch_partial, result.updated, failed)
                                if (failed == null) {
                                    selected = emptySet()
                                    changes = emptyMap()
                                } else {
                                    selected = targetIds.drop(result.updated).toSet()
                                    if (!api.signedIn) message += "\n" + context.getString(R.string.monitor_ops_expired)
                                }
                                if (result.updated > 0) serversChanged()
                            }
                        } finally {
                            busy = false
                        }
                    }
                }
            })
    }
}

@Composable
private fun BatchCheckbox(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Text(label)
    }
}

private val MonitorBatchField.label: Int get() = when (this) {
    MonitorBatchField.GROUP -> R.string.monitor_ops_group
    MonitorBatchField.REGION -> R.string.monitor_ops_region
    MonitorBatchField.TAGS -> R.string.monitor_ops_tags
    MonitorBatchField.HIDDEN -> R.string.monitor_ops_hidden
    MonitorBatchField.AUTO_UPDATE -> R.string.monitor_ops_auto_update
    MonitorBatchField.OFFLINE_NOTIFY_DISABLED -> R.string.monitor_ops_offline_disabled
}
