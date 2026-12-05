package com.sekusarisu.yanami.ui.screen.server

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.*
import kotlinx.coroutines.launch

@Composable
internal fun MonitorSettingsScreen(api: MonitorAdminApi, onBack: () -> Unit) {
    var original by remember(api) { mutableStateOf<Map<MonitorSetting, String>?>(null) }
    var edit by remember(api) { mutableStateOf(emptyMap<MonitorSetting, String>()) }
    var busy by remember(api) { mutableStateOf(true) }
    var message by remember(api) { mutableStateOf<Int?>(null) }
    var reload by remember(api) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(api, reload) {
        busy = true
        message = null
        try {
            api.runMonitorOperation({ message = it }) {
                val current = api.globalSettings()
                if (current.isEmpty()) throw MonitorAdminException()
                original = current
                edit = current
            }
        } finally {
            busy = false
        }
    }
    val baseline = original
    val changed = edit.filter { (field, value) -> baseline?.get(field) != value }
    MonitorOperationLayout(R.string.monitor_ops_settings, busy, onBack) { padding ->
        LazyColumn(contentPadding = padding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text(stringResource(R.string.monitor_ops_settings_guard)) }
            items(edit.keys.toList(), key = { it.key }) { field ->
                val value = edit.getValue(field)
                val label = stringResource(field.label)
                val change: (String) -> Unit = { edit = edit + (field to it); message = null }
                when {
                    field.flag -> MonitorOperationSwitch(label, value == "true", !busy) { change(it.toString()) }
                    field.choices.isNotEmpty() -> MonitorSettingChoice(label, field.choices, value, !busy, change)
                    else -> OutlinedTextField(
                        value = value, onValueChange = change, label = { Text(label) }, enabled = !busy,
                        isError = field in changed && !field.accepts(value), singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = if (field == MonitorSetting.SITE_TITLE)
                            KeyboardType.Text else KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            message?.let { status -> item { Text(stringResource(status)) } }
            item {
                if (baseline == null && !busy && api.signedIn) {
                    OutlinedButton(onClick = { reload++ }) { Text(stringResource(R.string.monitor_ops_retry)) }
                } else if (baseline != null) {
                    Button(enabled = !busy && api.signedIn && changed.isNotEmpty() && changed.all { it.key.accepts(it.value) },
                        onClick = {
                            if (!busy) {
                                busy = true
                                scope.launch {
                                    try {
                                        api.runMonitorOperation({ message = it }) {
                                            api.saveGlobalSettings(baseline, edit)
                                            original = edit
                                            message = R.string.monitor_ops_saved
                                        }
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        }) { Text(stringResource(R.string.monitor_ops_save)) }
                }
            }
        }
    }
}

@Composable
internal fun MonitorOperationSwitch(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun MonitorSettingChoice(
    label: String, choices: List<String>, value: String, enabled: Boolean, onChange: (String) -> Unit
) {
    var opened by remember { mutableStateOf(false) }
    Column {
        Text(label)
        Box {
            OutlinedButton(onClick = { opened = true }, enabled = enabled) { Text(settingChoiceLabel(value)) }
            DropdownMenu(expanded = opened && enabled, onDismissRequest = { opened = false }) {
                for (choice in choices) {
                    DropdownMenuItem(text = { Text(settingChoiceLabel(choice)) }, onClick = {
                        opened = false
                        onChange(choice)
                    })
                }
            }
        }
    }
}

@Composable
private fun settingChoiceLabel(value: String): String = when (value) {
    "ring" -> stringResource(R.string.monitor_ops_ring)
    "bar" -> stringResource(R.string.monitor_ops_bar)
    "table" -> stringResource(R.string.monitor_ops_table)
    "auto" -> stringResource(R.string.monitor_ops_auto)
    "light" -> stringResource(R.string.monitor_ops_light)
    "dark" -> stringResource(R.string.monitor_ops_dark)
    "zh" -> stringResource(R.string.monitor_ops_zh)
    "en" -> stringResource(R.string.monitor_ops_en)
    else -> value
}

private val MonitorSetting.label: Int get() = when (this) {
    MonitorSetting.SITE_TITLE -> R.string.monitor_ops_site_title
    MonitorSetting.DISPLAY_MODE -> R.string.monitor_ops_display_mode
    MonitorSetting.THEME -> R.string.monitor_ops_theme
    MonitorSetting.LANGUAGE -> R.string.monitor_ops_language
    MonitorSetting.SHOW_PRICE -> R.string.monitor_ops_show_price
    MonitorSetting.SHOW_EXPIRE -> R.string.monitor_ops_show_expire
    MonitorSetting.SHOW_TRAFFIC -> R.string.monitor_ops_show_traffic
    MonitorSetting.SHOW_NETWORK -> R.string.monitor_ops_show_network
    MonitorSetting.WSS_REPORT -> R.string.monitor_ops_wss
    MonitorSetting.WS_TIMEOUT -> R.string.monitor_ops_timeout
    MonitorSetting.HISTORY_POINTS -> R.string.monitor_ops_history_points
    MonitorSetting.TRAFFIC_ALERT -> R.string.monitor_ops_alert
}
