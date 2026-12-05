package com.sekusarisu.yanami.ui.screen.server

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.MonitorAdminApi
import java.io.IOException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MonitorOperationLayout(
    title: Int, busy: Boolean, onBack: () -> Unit, content: @Composable (PaddingValues) -> Unit
) {
    BackHandler(onBack = { if (!busy) onBack() })
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(title)) }, navigationIcon = {
            IconButton(enabled = !busy, onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.monitor_ops_back))
            }
        })
    }) { insets ->
        Column(Modifier.fillMaxSize().padding(insets)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            content(PaddingValues(16.dp))
        }
    }
}

@Composable
internal fun MonitorOperationConfirm(title: Int, message: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.monitor_ops_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.monitor_ops_cancel)) } }
    )
}

internal suspend fun MonitorAdminApi.runMonitorOperation(
    onError: (Int) -> Unit,
    block: suspend () -> Unit
) {
    try {
        block()
    } catch (_: IOException) {
        onError(if (signedIn) R.string.monitor_ops_error else R.string.monitor_ops_expired)
    }
}
