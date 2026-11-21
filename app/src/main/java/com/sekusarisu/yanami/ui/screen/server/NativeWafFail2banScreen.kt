package com.sekusarisu.yanami.ui.screen.server

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.NativeWafApi
import com.sekusarisu.yanami.data.remote.WafFail2banConfig
import com.sekusarisu.yanami.data.remote.WafFilter
import com.sekusarisu.yanami.data.remote.WafJail
import com.sekusarisu.yanami.data.remote.WafJailPolicy
import com.sekusarisu.yanami.data.remote.WafJailRuntime

@Composable
internal fun NativeWafFail2banScreen(api: NativeWafApi, id: String, onBack: () -> Unit) {
    val operation = rememberFeatureOperation()
    var config by remember(api, id) { mutableStateOf<WafFail2banConfig?>(null) }
    var saved by remember(api, id) { mutableStateOf(false) }
    var edit by remember(api, id) { mutableStateOf<WafJail?>(null) }
    var review by remember(api, id) { mutableStateOf<WafJailPolicy?>(null) }
    var inspect by remember(api, id) { mutableStateOf<WafJail?>(null) }
    var catalog by remember(api, id) { mutableStateOf(false) }

    fun refresh() = operation.submit {
        config = null
        saved = false
        config = api.fail2banConfig(id)
    }
    LaunchedEffect(api, id) { refresh() }

    val jailToInspect = inspect
    when {
        catalog -> WafFilterCatalog(api, id) { catalog = false }
        jailToInspect != null -> WafJailStatus(api, id, jailToInspect.name) { inspect = null }
        else -> NativeMonitorFeaturePage(stringResource(R.string.native_waf_fail2ban), operation, onBack, ::refresh) {
            item {
                Button(enabled = !operation.busy, onClick = { catalog = true }) {
                    Text(stringResource(R.string.native_waf_filters))
                }
            }
            if (saved) item { Text(stringResource(R.string.native_waf_policy_saved)) }
            config?.let { settings ->
                item {
                    Text(stringResource(if (settings.mainAvailable) R.string.native_waf_main_active else R.string.native_waf_main_unavailable))
                    if (settings.missingFilters.isNotEmpty()) {
                        Text(stringResource(R.string.native_waf_missing_filters, settings.missingFilters.joinToString(", ")),
                            color = MaterialTheme.colorScheme.error)
                    }
                }
                items(settings.jails) { jail ->
                    Column {
                        Text(jail.name, style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.native_waf_jail_filter, jail.filter))
                        WafPolicySummary(jail.policy)
                        Row {
                            TextButton(enabled = !operation.busy, onClick = { inspect = jail }) {
                                Text(stringResource(R.string.native_waf_jail_status))
                            }
                            TextButton(enabled = !operation.busy, onClick = { edit = jail }) {
                                Text(stringResource(R.string.monitor_feature_edit))
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    edit?.let { jail ->
        val next = review
        if (next == null) {
            WafPolicyEditor(jail, onClose = { edit = null }) { review = it }
        } else {
            val close = { edit = null; review = null }
            NativeMonitorDialog(stringResource(R.string.native_waf_apply_title, jail.name),
                stringResource(R.string.native_waf_apply), close, {
                    operation.submit(write = true) {
                        close()
                        saved = false
                        config = null
                        config = api.applyFail2banPolicy(id, jail.name, jail.policy, next)
                        saved = true
                    }
                }, busy = operation.busy) {
                WafPolicySummary(next)
                Text(stringResource(R.string.native_waf_apply_note))
            }
        }
    }
}

@Composable
private fun WafPolicyEditor(jail: WafJail, onClose: () -> Unit, onReview: (WafJailPolicy) -> Unit) {
    var enabled by remember(jail) { mutableStateOf(jail.policy.enabled) }
    var retries by remember(jail) { mutableStateOf(jail.policy.maxRetry.toString()) }
    var findTime by remember(jail) { mutableStateOf(jail.policy.findTime.toString()) }
    var banTime by remember(jail) { mutableStateOf(jail.policy.banTime.toString()) }
    val next = WafJailPolicy(enabled, retries.toIntOrNull() ?: 0, findTime.toIntOrNull() ?: 0, banTime.toIntOrNull() ?: 0)
    NativeMonitorDialog(jail.name, stringResource(R.string.native_waf_review), onClose, { onReview(next) },
        enabled = next.valid && next != jail.policy) {
        NativeMonitorToggle(stringResource(R.string.native_waf_jail_enabled), enabled) { enabled = it }
        NativeMonitorField(retries, { retries = it }, stringResource(R.string.native_waf_max_retry), KeyboardType.Number)
        NativeMonitorField(findTime, { findTime = it }, stringResource(R.string.native_waf_find_time), KeyboardType.Number)
        NativeMonitorField(banTime, { banTime = it }, stringResource(R.string.native_waf_ban_time), KeyboardType.Number)
    }
}

@Composable
private fun WafPolicySummary(policy: WafJailPolicy) {
    Column {
        Text(stringResource(if (policy.enabled) R.string.native_waf_config_enabled else R.string.native_waf_config_disabled))
        Text(stringResource(R.string.native_waf_policy_values, policy.maxRetry, policy.findTime, policy.banTime))
    }
}

@Composable
private fun WafJailStatus(api: NativeWafApi, id: String, jail: String, onBack: () -> Unit) {
    val operation = rememberFeatureOperation()
    var status by remember(api, id, jail) { mutableStateOf<WafJailRuntime?>(null) }
    fun refresh() = operation.submit {
        status = null
        status = api.fail2banJailStatus(id, jail)
    }
    LaunchedEffect(api, id, jail) { refresh() }
    NativeMonitorFeaturePage(jail, operation, onBack, ::refresh) {
        status?.let { runtime ->
            item {
                Text(stringResource(if (runtime.running) R.string.native_waf_jail_active else R.string.native_waf_jail_unavailable))
            }
            if (runtime.running) {
                item { Text(stringResource(R.string.native_waf_banned_counts, runtime.currentlyBanned, runtime.totalBanned)) }
                items(runtime.bannedIps) { Text(it) }
            }
        }
    }
}

@Composable
private fun WafFilterCatalog(api: NativeWafApi, id: String, onBack: () -> Unit) {
    val operation = rememberFeatureOperation()
    var filters by remember(api, id) { mutableStateOf<List<WafFilter>?>(null) }
    var query by remember(api, id) { mutableStateOf("") }
    fun refresh() = operation.submit {
        filters = null
        filters = api.fail2banFilters(id)
    }
    LaunchedEffect(api, id) { refresh() }
    NativeMonitorFeaturePage(stringResource(R.string.native_waf_filters), operation, onBack, ::refresh) {
        filters?.let { catalog ->
            val matching = catalog.filter { it.name.contains(query.trim(), ignoreCase = true) }
            item { NativeMonitorField(query, { query = it }, stringResource(R.string.monitor_feature_search)) }
            if (matching.isEmpty()) item { Text(stringResource(R.string.native_waf_no_filters)) }
            items(matching) { filter ->
                Column {
                    Text(filter.name, style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(if (filter.owner == "panel") R.string.native_waf_filter_panel else R.string.native_waf_filter_system))
                    if (filter.usedBy.isNotEmpty()) {
                        Text(stringResource(R.string.native_waf_filter_used_by, filter.usedBy.joinToString(", ")))
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}
