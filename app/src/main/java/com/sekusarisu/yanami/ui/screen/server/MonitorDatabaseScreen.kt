package com.sekusarisu.yanami.ui.screen.server

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.*
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray

@Composable
internal fun MonitorDatabaseScreen(api: MonitorAdminApi, onBack: () -> Unit, onServersChanged: () -> Unit = {}) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    val serversChanged by rememberUpdatedState(onServersChanged)
    var busy by remember(api) { mutableStateOf(false) }
    var pending by remember(api) { mutableStateOf<JsonArray?>(null) }
    var confirm by remember(api) { mutableStateOf<MonitorDatabaseOperation?>(null) }
    var message by remember(api) { mutableStateOf<String?>(null) }
    var skippedIds by remember(api) { mutableStateOf<List<String>>(emptyList()) }

    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        skippedIds = emptyList()
        scope.launch {
            try {
                api.runMonitorOperation({ message = context.getString(it) }, block)
            } catch (_: SecurityException) {
                message = context.getString(R.string.monitor_ops_error)
            } catch (_: IllegalArgumentException) {
                message = context.getString(R.string.monitor_ops_invalid_backup)
            } finally {
                busy = false
            }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && api.signedIn) run {
            pending = withContext(Dispatchers.IO) {
                val stream = resolver.openInputStream(uri) ?: throw IOException()
                stream.use(MonitorServerBackup::read)
            }
        }
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null && api.signedIn) run {
            val rows = api.exportServers()
            withContext(Dispatchers.IO) {
                val stream = resolver.openOutputStream(uri, "wt") ?: throw IOException()
                stream.bufferedWriter(Charsets.UTF_8).use { it.write(rows.toString()) }
            }
            message = context.getString(R.string.monitor_ops_exported, rows.size)
        }
    }
    val enabled = !busy && api.signedIn
    MonitorOperationLayout(R.string.monitor_ops_database, busy, onBack) { padding ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.monitor_ops_backup_note))
            OutlinedButton(enabled = enabled, onClick = { create.launch("servers-backup-${LocalDate.now()}.json") }) {
                Text(stringResource(R.string.monitor_ops_export))
            }
            OutlinedButton(enabled = enabled, onClick = { open.launch(arrayOf("application/json", "text/plain")) }) {
                Text(stringResource(R.string.monitor_ops_import))
            }
            HorizontalDivider()
            OutlinedButton(enabled = enabled, onClick = { confirm = MonitorDatabaseOperation.UPGRADE }) {
                Text(stringResource(R.string.monitor_ops_upgrade))
            }
            OutlinedButton(enabled = enabled, onClick = { confirm = MonitorDatabaseOperation.CLEAR_HISTORY }) {
                Text(stringResource(R.string.monitor_ops_clear), color = if (enabled) MaterialTheme.colorScheme.error
                    else LocalContentColor.current)
            }
            message?.let { Text(it) }
            if (skippedIds.isNotEmpty()) {
                Text(stringResource(R.string.monitor_ops_skipped_ids, skippedIds.take(10).joinToString()))
            }
        }
    }
    pending?.let { rows ->
        MonitorOperationConfirm(R.string.monitor_ops_import, stringResource(R.string.monitor_ops_import_confirm, rows.size),
            onDismiss = { pending = null }, onConfirm = {
                pending = null
                run {
                    val result = api.importServers(rows)
                    message = context.getString(R.string.monitor_ops_imported, result.imported, result.skipped)
                    skippedIds = result.skippedIds
                    if (result.imported > 0) serversChanged()
                }
            })
    }
    confirm?.let { operation ->
        val upgrade = operation == MonitorDatabaseOperation.UPGRADE
        MonitorOperationConfirm(
            if (upgrade) R.string.monitor_ops_upgrade else R.string.monitor_ops_clear,
            stringResource(if (upgrade) R.string.monitor_ops_upgrade_confirm else R.string.monitor_ops_clear_confirm),
            onDismiss = { confirm = null }, onConfirm = {
                confirm = null
                run {
                    message = if (upgrade) {
                        val failed = api.upgradeDatabase()
                        if (failed == 0) context.getString(R.string.monitor_ops_upgraded)
                        else context.getString(R.string.monitor_ops_upgrade_partial, failed)
                    } else {
                        api.clearHistory()
                        context.getString(R.string.monitor_ops_cleared)
                    }
                }
            })
    }
}
