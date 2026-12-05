package com.sekusarisu.yanami.ui.screen.server

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.MonitorAdminApi
import com.sekusarisu.yanami.data.remote.MonitorAdminException
import com.sekusarisu.yanami.data.remote.MonitorTurnstile
import com.sekusarisu.yanami.data.remote.PublicMonitorApi
import com.sekusarisu.yanami.data.remote.PublicMonitorEdgeChallengeException
import com.sekusarisu.yanami.data.remote.PublicMonitorHttpException
import com.sekusarisu.yanami.data.remote.PublicMonitorLoginException
import com.sekusarisu.yanami.data.remote.PublicMonitorMetrics
import com.sekusarisu.yanami.data.remote.PublicMonitorNode
import com.sekusarisu.yanami.data.remote.PublicMonitorSample
import com.sekusarisu.yanami.ui.screen.nodelist.PanelNodeCard
import com.sekusarisu.yanami.ui.screen.nodelist.toPanelNodeCardModel
import com.sekusarisu.yanami.data.remote.PublicMonitorVerificationException
import com.sekusarisu.yanami.ui.screen.AdaptiveContentPane
import com.sekusarisu.yanami.ui.screen.soundClick
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class PublicMonitorScreen(
    private val savedId: Long? = null,
    private val savedName: String? = null,
    private val savedUrl: String? = null
) : Screen {
    val isSaved get() = savedId != null
    override val key get() = "public-monitor:${savedId ?: "manual"}"

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        var input by rememberSaveable { mutableStateOf(savedUrl.orEmpty()) }
        var endpoint by rememberSaveable { mutableStateOf(savedUrl) }
        val api = remember(endpoint) { PublicMonitorApi() }
        var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
        var listRequest by remember { mutableStateOf(0) }
        var historyRequest by remember { mutableStateOf(0) }
        var invalidUrl by remember { mutableStateOf(false) }
        var nodes by remember(endpoint) { mutableStateOf<List<PublicMonitorNode>?>(null) }
        var history by remember(endpoint, selectedId) { mutableStateOf<List<PublicMonitorSample>?>(null) }
        var listError by remember(endpoint) { mutableStateOf<IOException?>(null) }
        var historyError by remember(endpoint, selectedId) { mutableStateOf<IOException?>(null) }
        var loading by remember(endpoint) { mutableStateOf(false) }
        var verification by remember(endpoint) { mutableStateOf<Pair<MonitorTurnstile.Challenge, CompletableDeferred<String>>?>(null) }
        val base = remember(endpoint) { endpoint?.let { PublicMonitorApi.parseBase(it) } }
        val selected = nodes?.firstOrNull { it.id == selectedId }

        val verify: suspend (MonitorTurnstile.Challenge) -> String = { challenge ->
            withContext(Dispatchers.Main.immediate) {
                val result = CompletableDeferred<String>()
                verification = challenge to result
                try {
                    result.await()
                } finally {
                    if (verification?.second === result) verification = null
                }
            }
        }

        verification?.let { (challenge, result) ->
            key(challenge) {
                MonitorTurnstileDialog(
                    challenge,
                    publicMonitor = true,
                    onResult = { result.complete(it) },
                    onFailure = { error ->
                        result.completeExceptionally(
                            if (error.reason == MonitorAdminException.Reason.EDGE_CHALLENGE) PublicMonitorEdgeChallengeException()
                            else PublicMonitorVerificationException()
                        )
                    },
                    onCancel = { result.completeExceptionally(PublicMonitorVerificationException()) }
                )
            }
        }

        LaunchedEffect(base, listRequest) {
            if (base == null) return@LaunchedEffect
            loading = true
            listError = null
            try {
                val fresh = api.nodes(base, verify)
                nodes = fresh
                if (fresh.none { it.id == selectedId }) selectedId = null
            } catch (e: IOException) {
                listError = e
            } finally {
                loading = false
            }
        }
        LaunchedEffect(base, selected?.id, historyRequest) {
            val id = selected?.id ?: return@LaunchedEffect
            if (base == null) return@LaunchedEffect
            historyError = null
            history = null
            try {
                history = api.history(base, id, verify)
            } catch (e: IOException) {
                historyError = e
            }
        }

        BackHandler(enabled = selectedId != null) { selectedId = null }
        Scaffold(topBar = {
            TopAppBar(
                title = { Text(selected?.name ?: savedName ?: stringResource(R.string.server_type_cf_monitor)) },
                navigationIcon = {
                    IconButton(onClick = soundClick {
                        if (selectedId != null) selectedId = null else navigator.pop()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(
                        onClick = soundClick { if (selected == null) listRequest++ else historyRequest++ },
                        enabled = base != null && !loading && (selected == null || history != null || historyError != null)
                    ) {
                        Icon(Icons.Default.Refresh, stringResource(R.string.public_monitor_refresh))
                    }
                }
            )
        }) { padding ->
            AdaptiveContentPane(modifier = Modifier.padding(padding)) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (selected == null) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (savedUrl == null) {
                                    Text(stringResource(R.string.public_monitor_hint))
                                    OutlinedTextField(
                                        value = input,
                                        onValueChange = { input = it; invalidUrl = false },
                                        modifier = Modifier.fillMaxWidth(),
                                        label = { Text(stringResource(R.string.add_server_url_label)) },
                                        placeholder = { Text("https://monitor.example.com") },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                        singleLine = true,
                                        isError = invalidUrl,
                                        supportingText = if (invalidUrl) ({ Text(stringResource(R.string.public_monitor_invalid_url)) }) else null
                                    )
                                    Button(onClick = soundClick {
                                        val url = PublicMonitorApi.parseBase(input)
                                        invalidUrl = url == null
                                        if (url != null) {
                                            selectedId = null
                                            endpoint = url.toString()
                                            listRequest++
                                        }
                                    }, enabled = input.isNotBlank() && !loading) {
                                        Text(stringResource(R.string.public_monitor_connect))
                                    }
                                } else {
                                    Text(savedUrl, style = MaterialTheme.typography.bodySmall)
                                }
                                TextButton(enabled = MonitorAdminApi.parseBase(input) != null, onClick = soundClick {
                                    navigator.push(MonitorAdminScreen(input.trim()))
                                }) {
                                    Text(stringResource(R.string.monitor_admin_manage))
                                }
                            }
                        }
                    }
                    if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    if (savedUrl != null && base == null) {
                        item { Text(stringResource(R.string.public_monitor_invalid_url), color = MaterialTheme.colorScheme.error) }
                    }
                    listError?.let { error -> item { MonitorError(error) } }
                    if (selected == null) {
                        if (nodes?.isEmpty() == true) item { Text(stringResource(R.string.node_no_data)) }
                        if (!nodes.isNullOrEmpty()) item { MonitorLatencyOverview(nodes.orEmpty()) }
                        items(nodes.orEmpty()) { node ->
                            PanelNodeCard(
                                node = node.toPanelNodeCardModel(),
                                onClick = soundClick { selectedId = node.id },
                                enabled = !loading
                            )
                        }
                    } else {
                        item {
                            Card(modifier = Modifier.fillMaxWidth()) { MonitorNodeSummary(selected) }
                        }
                        item { MonitorLatencyPanel(selected, history) }
                        item { Text(stringResource(R.string.public_monitor_history), style = MaterialTheme.typography.titleMedium) }
                        val samples = history
                        val error = historyError
                        when {
                            error != null -> item { MonitorError(error) }
                            samples == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                            else -> item { MonitorHistory(samples) }
                        }
                    }
                }
            }
        }
    }
}

internal fun publicMonitorErrorMessage(error: IOException): Int = when {
    error is PublicMonitorEdgeChallengeException -> R.string.monitor_edge_challenge
    error is PublicMonitorVerificationException -> R.string.public_monitor_verify_after_saving
    error is PublicMonitorLoginException -> R.string.public_monitor_login_page
    error is PublicMonitorHttpException && error.statusCode in listOf(401, 403) -> R.string.public_monitor_access_denied
    else -> R.string.public_monitor_load_failed
}

@Composable
private fun MonitorError(error: IOException) {
    val message = if (error is PublicMonitorVerificationException) R.string.public_monitor_verification_incomplete
        else publicMonitorErrorMessage(error)
    Text(stringResource(message), color = MaterialTheme.colorScheme.error)
}

@Composable
private fun MonitorNodeSummary(node: PublicMonitorNode) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(node.name, style = MaterialTheme.typography.titleMedium)
        val status = stringResource(if (node.online) R.string.node_status_online else R.string.node_status_offline)
        Text(listOf(status, node.region, node.os).filter(String::isNotBlank).joinToString(" · "))
        Text(listOf(
            metricLabel(R.string.node_detail_cpu, node.metrics.cpu),
            metricLabel(R.string.node_detail_ram, node.metrics.memory),
            metricLabel(R.string.node_detail_disk, node.metrics.disk)
        ).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun metricLabel(label: Int, value: Double?): String =
    "${stringResource(label)} ${value?.let { "%.1f%%".format(it) } ?: "—"}"

@Composable
private fun MonitorHistory(samples: List<PublicMonitorSample>) {
    val series = listOf<Pair<Int, (PublicMonitorMetrics) -> Double?>>(
        R.string.node_detail_cpu to { it.cpu },
        R.string.node_detail_ram to { it.memory },
        R.string.node_detail_disk to { it.disk }
    )
    val points = series.map { (title, value) -> title to samples.mapNotNull { sample ->
        value(sample.metrics)?.let { sample.time.toString() to it }
    } }.filter { (_, data) -> data.isNotEmpty() }
    if (points.isEmpty()) {
        Text(stringResource(R.string.node_detail_no_records))
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            points.forEach { (title, data) ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        ChartCard(stringResource(title), data.map { it.second }, data.map { it.first }, MaterialTheme.colorScheme.primary, "%")
                    }
                }
            }
        }
    }
}
