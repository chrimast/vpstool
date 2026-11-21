package com.sekusarisu.yanami.ui.screen.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.MonitorStoreTheme
import com.sekusarisu.yanami.data.remote.MonitorThemeStore
import com.sekusarisu.yanami.data.remote.MonitorThemeVersion
import java.io.IOException
import kotlinx.coroutines.launch

@Composable
internal fun MonitorThemeStoreDialog(
    store: MonitorThemeStore,
    onDismiss: () -> Unit,
    onChanged: () -> Unit = {}
) {
    var themes by remember(store) { mutableStateOf<List<MonitorStoreTheme>?>(null) }
    var loading by remember(store) { mutableStateOf(true) }
    var refresh by remember(store) { mutableIntStateOf(0) }
    var mutation by remember(store) { mutableStateOf<ThemeMutation?>(null) }
    var saving by remember(store) { mutableStateOf(false) }
    var message by remember(store) { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(store, refresh) {
        loading = true
        try {
            themes = store.list()
        } catch (_: IOException) {
            themes = null
        } finally {
            loading = false
        }
    }

    val pending = mutation
    if (pending != null) {
        val version = pending.version
        AlertDialog(
            onDismissRequest = { mutation = null },
            title = { Text(stringResource(if (version == null) R.string.monitor_theme_store_reset else R.string.monitor_theme_store_apply)) },
            text = { Text(if (version == null) stringResource(R.string.monitor_theme_store_reset_details)
                else stringResource(R.string.monitor_theme_store_apply_details, pending.title, version.url)) },
            dismissButton = { TextButton(onClick = { mutation = null }) { Text(stringResource(R.string.monitor_theme_store_cancel)) } },
            confirmButton = {
                TextButton(onClick = {
                    if (saving) return@TextButton
                    mutation = null
                    saving = true
                    message = null
                    scope.launch {
                        try {
                            if (version == null) store.reset() else store.apply(version.url)
                            message = if (version == null) R.string.monitor_theme_store_restored else R.string.monitor_theme_store_applied
                            onChanged()
                        } catch (_: IOException) {
                            message = R.string.monitor_theme_store_save_error
                        } finally {
                            saving = false
                        }
                    }
                }) { Text(stringResource(R.string.monitor_theme_store_confirm)) }
            }
        )
        return
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.monitor_theme_store_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                message?.let { Text(stringResource(it)) }
                val entries = themes
                when {
                    loading -> CircularProgressIndicator()
                    entries == null -> {
                        Text(stringResource(R.string.monitor_theme_store_load_error))
                        TextButton(onClick = { refresh++ }) { Text(stringResource(R.string.monitor_theme_store_retry)) }
                    }
                    entries.isEmpty() -> Text(stringResource(R.string.monitor_theme_store_empty))
                    else -> LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(entries) { entry -> ThemeRow(entry, !saving) { mutation = ThemeMutation(entry.title, it) } }
                    }
                }
                if (saving) CircularProgressIndicator()
            }
        },
        dismissButton = {
            TextButton(onClick = { mutation = ThemeMutation("", null) }, enabled = !saving) {
                Text(stringResource(R.string.monitor_theme_store_reset))
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text(stringResource(R.string.monitor_theme_store_close)) }
        }
    )
}

private data class ThemeMutation(val title: String, val version: MonitorThemeVersion?)

@Composable
private fun ThemeRow(entry: MonitorStoreTheme, enabled: Boolean, onApply: (MonitorThemeVersion) -> Unit) {
    var version by remember(entry) { mutableStateOf(entry.versions.first()) }
    var versionsOpen by remember(entry) { mutableStateOf(false) }
    Column {
        Text(entry.title, style = MaterialTheme.typography.titleSmall)
        entry.description?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Row {
            Column {
                TextButton(enabled = enabled && entry.versions.size > 1, onClick = { versionsOpen = true }) { Text(version.label) }
                DropdownMenu(expanded = versionsOpen, onDismissRequest = { versionsOpen = false }) {
                    entry.versions.forEach { option ->
                        DropdownMenuItem(text = { Text(option.label) }, onClick = { version = option; versionsOpen = false })
                    }
                }
            }
            TextButton(enabled = enabled, onClick = { onApply(version) }) { Text(stringResource(R.string.monitor_theme_store_apply)) }
        }
    }
}
