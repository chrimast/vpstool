package com.sekusarisu.yanami.ui.screen.server

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.CfMonitorApi
import com.sekusarisu.yanami.data.remote.MonitorAdminException
import com.sekusarisu.yanami.data.remote.MonitorTurnstile
import com.sekusarisu.yanami.data.remote.PublicMonitorEdgeChallengeException
import com.sekusarisu.yanami.data.remote.PublicMonitorHttpException
import com.sekusarisu.yanami.data.remote.PublicMonitorLoginException
import com.sekusarisu.yanami.data.remote.PublicMonitorMetrics
import com.sekusarisu.yanami.data.remote.PublicMonitorNode
import com.sekusarisu.yanami.data.remote.PublicMonitorSample
import com.sekusarisu.yanami.data.remote.PublicMonitorVerificationException
import com.sekusarisu.yanami.ui.screen.AdaptiveContentPane
import com.sekusarisu.yanami.ui.screen.nodedetail.ChartCard
import com.sekusarisu.yanami.ui.screen.soundClick
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class CfMonitorScreen(private val name: String, private val baseUrl: String) : Screen {
    @Composable
    override fun Content() {
        val endpoint = remember(baseUrl) { CfMonitorApi.parseBase(baseUrl) }
        if (endpoint == null) {
            val navigator = LocalNavigator.currentOrThrow
            CfMonitorPage(name, onBack = { navigator.pop() }) {
                CfMonitorError(R.string.cf_monitor_invalid_url)
            }
        } else {
            key(endpoint) { CfMonitorDashboard(name, endpoint.toString()) }
        }
    }
}

@Composable
private fun CfMonitorDashboard(name: String, endpoint: String) {
    val navigator = LocalNavigator.currentOrThrow
    val scope = rememberCoroutineScope()
    var api by remember { mutableStateOf(CfMonitorApi(endpoint)) }
    var access by remember { mutableStateOf<CfMonitorLoginMethod?>(null) }
    var nodes by remember { mutableStateOf<List<PublicMonitorNode>?>(null) }
    var selected by remember { mutableStateOf<PublicMonitorNode?>(null) }
    var history by remember { mutableStateOf<List<PublicMonitorSample>?>(null) }
    var revision by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<Int?>(null) }
    var showLogin by remember { mutableStateOf(false) }
    var adminOpen by remember { mutableStateOf(false) }
    var adminLogin by remember { mutableStateOf(false) }
    var signingIn by remember { mutableStateOf(false) }
    var loginError by remember { mutableStateOf<Int?>(null) }
    var verification by remember { mutableStateOf<Pair<MonitorTurnstile.Challenge, CompletableDeferred<String>>?>(null) }
    val activeApi = api

    DisposableEffect(activeApi) { onDispose { activeApi.clearSession() } }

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

    val node = selected
    LaunchedEffect(node?.id, revision, adminOpen) {
        if (adminOpen) return@LaunchedEffect
        busy = true
        loadError = null
        try {
            if (node == null) nodes = activeApi.nodes(verify)
            else history = activeApi.history(node.id, verify)
        } catch (error: IOException) {
            loadError = cfMonitorError(error)
            if (error.isAccessDenied()) {
                nodes = null
                history = null
                if (access == CfMonitorLoginMethod.Account && !activeApi.signedIn) access = null
            }
        } finally {
            busy = false
        }
    }

    BackHandler(enabled = node != null && !adminOpen) { selected = null }
    if (adminOpen) {
        MonitorAdminScreen(
            api = activeApi,
            verify = verify,
            onBack = { adminOpen = false },
            onAccountRequired = {
                adminOpen = false
                access = null
                loginError = R.string.cf_monitor_admin_account_required
                adminLogin = true
                showLogin = true
            }
        )
    } else CfMonitorPage(
        title = node?.name ?: name.ifBlank { stringResource(R.string.cf_monitor_title) },
        onBack = { if (node != null) selected = null else navigator.pop() },
        onRefresh = if (busy || signingIn) null else ({ revision++ }),
        accessAction = {
            if (node == null) {
                IconButton(enabled = !busy && !signingIn, onClick = soundClick {
                    if (activeApi.signedIn) {
                        adminOpen = true
                    } else {
                        adminLogin = true
                        loginError = null
                        showLogin = true
                    }
                }) {
                    Icon(Icons.Default.Settings, stringResource(R.string.cf_monitor_admin_title))
                }
                TextButton(enabled = !busy && !signingIn, onClick = soundClick {
                    if (access == null) {
                        adminLogin = false
                        loginError = null
                        showLogin = true
                    } else {
                        api = CfMonitorApi(endpoint)
                        access = null
                        nodes = null
                        history = null
                        loadError = null
                        busy = true
                        revision++
                    }
                }) {
                    Text(stringResource(if (access == null) R.string.cf_monitor_sign_in else R.string.cf_monitor_sign_out))
                }
            }
        }
    ) {
        key(node?.id) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (busy || signingIn) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                loadError?.let { message -> item { CfMonitorError(message) } }
                if (node == null) {
                    if (nodes?.isEmpty() == true && !busy && loadError == null) {
                        item { Text(stringResource(R.string.cf_monitor_no_nodes)) }
                    }
                    items(nodes.orEmpty()) { entry ->
                        Card(
                            onClick = soundClick {
                                loadError = null
                                history = null
                                selected = entry
                            },
                            enabled = !busy && !signingIn,
                            modifier = Modifier.fillMaxWidth()
                        ) { CfMonitorNodeSummary(entry) }
                    }
                } else {
                    item { Card(Modifier.fillMaxWidth()) { CfMonitorNodeSummary(node) } }
                    item {
                        Text(stringResource(R.string.cf_monitor_history), style = MaterialTheme.typography.titleMedium)
                    }
                    history?.let { samples -> item { CfMonitorHistory(samples) } }
                }
            }
        }
    }

    if (showLogin) {
        CfMonitorLoginDialog(
            busy = signingIn,
            error = loginError,
            accountOnly = adminLogin,
            onDismiss = { if (!signingIn) showLogin = false },
            onSubmit = { method, username, secret ->
                if (!signingIn) {
                    val openAdmin = adminLogin
                    signingIn = true
                    loginError = null
                    scope.launch {
                        val candidate = CfMonitorApi(endpoint, appPassword = secret.takeIf {
                            method == CfMonitorLoginMethod.AppPassword
                        })
                        try {
                            if (method == CfMonitorLoginMethod.Account) candidate.signIn(username, secret, verify)
                            val fresh = if (openAdmin) null else candidate.nodes(verify)
                            api = candidate
                            access = method
                            nodes = fresh
                            showLogin = false
                            adminOpen = openAdmin
                        } catch (error: IOException) {
                            loginError = if (error.isAccessDenied()) R.string.cf_monitor_sign_in_denied
                                else cfMonitorError(error)
                        } finally {
                            if (api !== candidate) candidate.clearSession()
                            signingIn = false
                        }
                    }
                }
            }
        )
    }

    verification?.let { (challenge, result) ->
        key(challenge) {
            CfMonitorTurnstileDialog(
                challenge = challenge,
                onResult = { result.complete(it) },
                onFailure = { error ->
                    result.completeExceptionally(
                        if (error.reason == MonitorAdminException.Reason.EDGE_CHALLENGE) {
                            PublicMonitorEdgeChallengeException()
                        } else {
                            PublicMonitorVerificationException()
                        }
                    )
                },
                onCancel = { result.completeExceptionally(PublicMonitorVerificationException()) }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CfMonitorPage(
    title: String,
    onBack: () -> Unit,
    onRefresh: (() -> Unit)? = null,
    accessAction: @Composable () -> Unit = {},
    content: @Composable () -> Unit
) {
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = {
                IconButton(onClick = soundClick(onBack)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
                }
            },
            actions = {
                accessAction()
                IconButton(enabled = onRefresh != null, onClick = soundClick { onRefresh?.invoke() }) {
                    Icon(Icons.Default.Refresh, stringResource(R.string.cf_monitor_refresh))
                }
            }
        )
    }) { padding ->
        AdaptiveContentPane(modifier = Modifier.padding(padding)) { content() }
    }
}

private fun IOException.isAccessDenied(): Boolean = this is PublicMonitorLoginException ||
    (this is PublicMonitorHttpException && statusCode in listOf(401, 403))

internal fun cfMonitorError(error: IOException, fallback: Int = R.string.cf_monitor_load_failed): Int = when {
    error is PublicMonitorEdgeChallengeException -> R.string.cf_monitor_edge_challenge
    error is PublicMonitorVerificationException -> R.string.cf_monitor_verify_incomplete
    error.isAccessDenied() -> R.string.cf_monitor_access_denied
    else -> fallback
}

@Composable
internal fun CfMonitorError(message: Int) {
    Text(stringResource(message), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp))
}

private val cfMonitorMetrics = listOf<Pair<Int, (PublicMonitorMetrics) -> Double?>>(
    R.string.node_detail_cpu to { it.cpu },
    R.string.node_detail_ram to { it.memory },
    R.string.node_detail_disk to { it.disk }
)

@Composable
private fun CfMonitorNodeSummary(node: PublicMonitorNode) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(node.name, style = MaterialTheme.typography.titleMedium)
        val status = stringResource(if (node.online) R.string.node_status_online else R.string.node_status_offline)
        Text(
            listOf(status, node.region, node.os).filter(String::isNotBlank).joinToString(" · "),
            color = if (node.online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium
        )
        val metrics = cfMonitorMetrics.map { (label, value) ->
            "${stringResource(label)} ${value(node.metrics)?.let { "%.1f%%".format(it) } ?: "—"}"
        }
        Text(metrics.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun CfMonitorHistory(samples: List<PublicMonitorSample>) {
    val series = remember(samples) {
        cfMonitorMetrics.mapNotNull { (label, value) ->
            val points = samples.mapNotNull { sample -> value(sample.metrics)?.let { sample.time.toString() to it } }
            points.takeIf { it.isNotEmpty() }?.let { label to it.unzip() }
        }
    }
    if (series.isEmpty()) {
        Text(stringResource(R.string.node_detail_no_records))
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            series.forEach { (label, data) ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        ChartCard(stringResource(label), data.second, data.first, MaterialTheme.colorScheme.primary, "%")
                    }
                }
            }
        }
    }
}
