package com.sekusarisu.yanami.ui.screen.server

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.MonitorFeatureRequest
import com.sekusarisu.yanami.data.remote.NativeWafApi
import com.sekusarisu.yanami.data.remote.WafDashboard
import com.sekusarisu.yanami.data.remote.WafGeoPolicy
import com.sekusarisu.yanami.data.remote.WafNode

private sealed interface WafDialog {
    data class Node(val node: WafNode? = null) : WafDialog
    data class Geo(val policy: WafGeoPolicy) : WafDialog
    data class Confirm(val label: Int, val target: String, val action: suspend () -> Unit) : WafDialog
}

@Composable
internal fun NativeWafScreen(request: MonitorFeatureRequest, onBack: () -> Unit) {
    val api = remember(request) { NativeWafApi(request) }
    val operation = rememberFeatureOperation()
    var nodes by remember(api) { mutableStateOf<List<WafNode>?>(null) }
    var node by remember(api) { mutableStateOf<WafNode?>(null) }
    var dashboard by remember(api) { mutableStateOf<WafDashboard?>(null) }
    var rules by remember(api) { mutableStateOf<Map<String, Boolean>?>(null) }
    var geo by remember(api) { mutableStateOf<WafGeoPolicy?>(null) }
    var dialog by remember(api) { mutableStateOf<WafDialog?>(null) }
    var showFail2ban by remember(api) { mutableStateOf(false) }
    var showHistory by remember(api) { mutableStateOf(false) }
    val selected = node

    suspend fun loadNode(id: String) {
        dashboard = null
        rules = null
        geo = null
        nodes = api.nodes()
        val current = nodes?.firstOrNull { it.id == id }
        node = current
        if (current?.online != true) return
        rules = api.rules(id)
        geo = api.geo(id)
        dashboard = api.dashboard(id)
    }

    fun refresh() = operation.submit {
        if (selected == null) nodes = api.nodes() else loadNode(selected.id)
    }

    LaunchedEffect(api) { refresh() }
    if (showHistory && selected?.online == true) {
        NativeWafHistoryScreen(api, selected) { showHistory = false }
        return
    }
    if (showFail2ban && selected?.online == true) {
        NativeWafFail2banScreen(api, selected.id) { showFail2ban = false }
        return
    }
    val busy = operation.busy
    NativeMonitorFeaturePage(selected?.name ?: stringResource(R.string.native_waf_title), operation,
        { if (selected == null) onBack() else { node = null; dashboard = null; rules = null; geo = null } }, ::refresh) {
        if (selected == null) {
            item {
                Button(enabled = !busy, onClick = { dialog = WafDialog.Node() }) { Text(stringResource(R.string.native_waf_add_node)) }
            }
            if (nodes?.isEmpty() == true) item { Text(stringResource(R.string.native_waf_no_nodes)) }
            items(nodes.orEmpty(), key = WafNode::id) { row ->
                Column {
                    ListItem(headlineContent = { Text(row.name) }, supportingContent = {
                        Column {
                            if (row.url.isNotEmpty()) Text(row.url)
                            Text(wafNodeStatus(row))
                        }
                    }, modifier = Modifier.clickable(enabled = !busy && row.online) {
                        node = row
                        operation.submit { loadNode(row.id) }
                    })
                    Row {
                        TextButton(enabled = !busy, onClick = { dialog = WafDialog.Node(row) }) { Text(stringResource(R.string.monitor_feature_edit)) }
                        TextButton(enabled = !busy, onClick = {
                            dialog = WafDialog.Confirm(R.string.native_waf_remove_node, row.name) {
                                api.deleteNode(row.id)
                                dialog = null
                                nodes = nodes?.filterNot { it.id == row.id }
                                nodes = api.nodes()
                            }
                        }) { Text(stringResource(R.string.monitor_feature_remove)) }
                    }
                    HorizontalDivider()
                }
            }
        } else {
            item { Text(wafNodeStatus(selected), style = MaterialTheme.typography.titleMedium) }
            if (selected.online) {
                item {
                    Button(enabled = !busy, onClick = { showHistory = true }) {
                        Text(stringResource(R.string.native_waf_history))
                    }
                }
                item {
                    Button(enabled = !busy, onClick = { showFail2ban = true }) {
                        Text(stringResource(R.string.native_waf_fail2ban))
                    }
                }
                dashboard?.let { data -> item { WafSummary(data) } }
                rules?.let { states ->
                    item { Text(stringResource(R.string.native_waf_rules), style = MaterialTheme.typography.titleMedium) }
                    if (states.isEmpty()) item { Text(stringResource(R.string.native_waf_no_rules)) }
                    items(states.entries.toList(), key = { it.key }) { (rule, enabled) ->
                        val label = stringResource(wafRuleLabel(rule))
                        NativeMonitorToggle(label, enabled, !busy) { next ->
                            val action = if (next) R.string.monitor_feature_enable else R.string.monitor_feature_disable
                            dialog = WafDialog.Confirm(action, label) {
                                try {
                                    api.toggleRule(selected.id, rule, next)
                                } finally {
                                    rules = null
                                    dashboard = null
                                    geo = null
                                }
                                dialog = null
                                loadNode(selected.id)
                            }
                        }
                    }
                    item {
                        TextButton(enabled = !busy, onClick = {
                            dialog = WafDialog.Confirm(R.string.native_waf_reload, selected.name) {
                                api.reload(selected.id)
                                dialog = null
                                loadNode(selected.id)
                            }
                        }) { Text(stringResource(R.string.native_waf_reload)) }
                    }
                }
                geo?.let { policy -> item {
                    Column {
                        Text(stringResource(R.string.native_waf_geo), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(if (policy.enabled) R.string.monitor_feature_enabled else R.string.monitor_feature_disabled))
                        Text(stringResource(if (policy.action == "allow") R.string.native_waf_geo_allow else R.string.native_waf_geo_deny))
                        if (policy.countries.isNotEmpty()) Text(policy.countries.joinToString(", "))
                        TextButton(enabled = !busy, onClick = { dialog = WafDialog.Geo(policy) }) { Text(stringResource(R.string.monitor_feature_edit)) }
                        HorizontalDivider()
                    }
                } }
                dashboard?.let { data ->
                    item { Text(stringResource(R.string.native_waf_recent), style = MaterialTheme.typography.titleMedium) }
                    if (data.recent.isEmpty()) item { Text(stringResource(R.string.native_waf_no_events)) }
                    items(data.recent) { event ->
                        ListItem(headlineContent = { Text(listOfNotNull(event.time, event.ip).joinToString(" · ")) }, supportingContent = {
                            Column {
                                event.rule?.let { Text(it) }
                                event.blocked?.let { Text(stringResource(if (it) R.string.native_waf_blocked else R.string.native_waf_observed)) }
                            }
                        })
                    }
                }
            }
        }
    }

    val dismiss = { dialog = null }
    when (val active = dialog) {
        is WafDialog.Node -> WafNodeEditor(active.node, operation, dismiss) { name, url, token ->
            operation.submit(write = true) {
                api.saveNode(name, url, token, active.node)
                dismiss()
                nodes = null
                nodes = api.nodes()
            }
        }
        is WafDialog.Geo -> if (selected?.online == true) {
            WafGeoEditor(active.policy, operation, dismiss) { policy ->
                operation.submit(write = true) {
                    try {
                        api.saveGeo(selected.id, policy)
                    } finally {
                        geo = null
                        rules = null
                        dashboard = null
                    }
                    dismiss()
                    loadNode(selected.id)
                }
            }
        }
        is WafDialog.Confirm -> NativeMonitorDialog(stringResource(active.label), stringResource(R.string.monitor_feature_confirm), dismiss,
            { operation.submit(write = true, block = active.action) }, busy = busy, error = operation.error) { Text(active.target) }
        null -> Unit
    }
}

@Composable
private fun WafSummary(data: WafDashboard) {
    Column {
        val state = when (data.enabled) {
            true -> R.string.monitor_feature_enabled
            false -> R.string.monitor_feature_disabled
            null -> R.string.native_waf_unknown
        }
        Text(stringResource(R.string.native_waf_runtime, stringResource(state), data.mode ?: "—"))
        Text(stringResource(R.string.native_waf_counts, data.requests ?: "—", data.attacks ?: "—"))
        Text(stringResource(R.string.native_waf_http_errors, data.clientErrors ?: "—", data.serverErrors ?: "—"))
        HorizontalDivider()
    }
}

@Composable
private fun wafNodeStatus(node: WafNode): String = stringResource(when {
    node.online -> R.string.native_waf_online
    node.status == "auth" -> R.string.native_waf_auth_failed
    node.status == "offline" -> R.string.native_waf_offline
    node.status == "error" -> R.string.native_waf_unreachable
    else -> R.string.native_waf_unknown
})

private fun wafRuleLabel(rule: String): Int = when (rule) {
    "waf" -> R.string.native_waf_rule_waf
    "xss" -> R.string.native_waf_rule_xss
    "sql" -> R.string.native_waf_rule_sql
    "cc" -> R.string.native_waf_rule_cc
    "urlcc" -> R.string.native_waf_rule_urlcc
    "attackCount" -> R.string.native_waf_rule_attack_count
    "notFoundCount" -> R.string.native_waf_rule_not_found
    "bot" -> R.string.native_waf_rule_bot
    "geoRestrict" -> R.string.native_waf_geo
    else -> R.string.native_waf_rule_strict
}

@Composable
private fun WafNodeEditor(node: WafNode?, operation: FeatureOperation, onClose: () -> Unit, onSave: (String, String, String) -> Unit) {
    var name by remember(node) { mutableStateOf(node?.name.orEmpty()) }
    var url by remember(node) { mutableStateOf(node?.url.orEmpty()) }
    var token by remember(node) { mutableStateOf("") }
    val requiresToken = NativeWafApi.requiresAgentToken(url, node)
    NativeMonitorDialog(stringResource(if (node == null) R.string.native_waf_add_node else R.string.native_waf_edit_node),
        stringResource(R.string.monitor_feature_save), onClose, { onSave(name, url, token) },
        enabled = name.isNotBlank() && NativeWafApi.safeAgentUrl(url) != null && (!requiresToken || token.isNotBlank()),
        busy = operation.busy, error = operation.error) {
        NativeMonitorField(name, { name = it }, stringResource(R.string.monitor_feature_name))
        NativeMonitorField(url, { url = it }, stringResource(R.string.native_waf_agent_url), KeyboardType.Uri)
        NativeMonitorField(token, { token = it }, stringResource(R.string.native_waf_agent_token), KeyboardType.Password)
        if (node != null) Text(stringResource(if (requiresToken) R.string.native_waf_require_new_token else R.string.monitor_feature_keep_secrets))
    }
}

@Composable
private fun WafGeoEditor(policy: WafGeoPolicy, operation: FeatureOperation, onClose: () -> Unit, onSave: (WafGeoPolicy) -> Unit) {
    var enabled by remember(policy) { mutableStateOf(policy.enabled) }
    var action by remember(policy) { mutableStateOf(policy.action) }
    var countries by remember(policy) { mutableStateOf(policy.countries.joinToString(", ")) }
    val rules = countries.split(Regex("[,，\\s]+")).filter(String::isNotEmpty).map(String::uppercase).distinct()
    val deny = stringResource(R.string.native_waf_geo_deny)
    val allow = stringResource(R.string.native_waf_geo_allow)
    NativeMonitorDialog(stringResource(R.string.native_waf_geo), stringResource(R.string.native_waf_save_reload), onClose,
        { onSave(WafGeoPolicy(enabled, action, rules)) }, enabled = rules.all { it.matches(Regex("[A-Z]{2}")) },
        busy = operation.busy, error = operation.error) {
        NativeMonitorToggle(stringResource(R.string.native_waf_geo), enabled, !operation.busy) { enabled = it }
        NativeMonitorPicker(stringResource(R.string.native_waf_geo_action), if (action == "deny") deny else allow,
            listOf("deny" to deny, "allow" to allow)) { action = it }
        NativeMonitorField(countries, { countries = it }, stringResource(R.string.native_waf_geo_countries), placeholder = "CN, US", multiline = true)
    }
}
