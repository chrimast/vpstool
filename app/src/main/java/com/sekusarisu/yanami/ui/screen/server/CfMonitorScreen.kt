package com.sekusarisu.yanami.ui.screen.server

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.annotation.ExperimentalVoyagerApi
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.CurrentScreen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.LocalNavigatorSaver
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.NavigatorDisposeBehavior
import cafe.adriel.voyager.navigator.NavigatorSaver
import cafe.adriel.voyager.navigator.currentOrThrow
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.CfMonitorApi
import com.sekusarisu.yanami.data.remote.MonitorAdminException
import com.sekusarisu.yanami.data.remote.MonitorTurnstile
import com.sekusarisu.yanami.data.remote.PublicMonitorEdgeChallengeException
import com.sekusarisu.yanami.data.remote.PublicMonitorHttpException
import com.sekusarisu.yanami.data.remote.PublicMonitorLoginException
import com.sekusarisu.yanami.data.remote.PublicMonitorNode
import com.sekusarisu.yanami.data.remote.PublicMonitorSample
import com.sekusarisu.yanami.data.remote.PublicMonitorVerificationException
import com.sekusarisu.yanami.ui.screen.AdaptiveContentPane
import com.sekusarisu.yanami.ui.screen.nodelist.EmptyNodeList
import com.sekusarisu.yanami.ui.screen.nodelist.NodeListContract.StatusFilter
import com.sekusarisu.yanami.ui.screen.nodelist.OverviewCard
import com.sekusarisu.yanami.ui.screen.nodelist.PanelNodeCard
import com.sekusarisu.yanami.ui.screen.nodelist.SearchBar
import com.sekusarisu.yanami.ui.screen.nodelist.toPanelNodeCardModel
import com.sekusarisu.yanami.ui.screen.rememberAdaptiveLayoutInfo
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
            CfMonitorPage(name, onBack = { navigator.pop() }) { modifier ->
                AdaptiveContentPane(modifier) { CfMonitorError(R.string.cf_monitor_invalid_url) }
            }
        } else {
            key(endpoint) { CfMonitorRoutes(name, endpoint.toString()) }
        }
    }
}

// Voyager saves Screen instances by default; CF child routes hold live session state.
@OptIn(ExperimentalVoyagerApi::class)
private val inMemoryCfRoutes = object : NavigatorSaver<Unit> {
    override fun saver(
        initialScreens: List<Screen>,
        key: String,
        stateHolder: SaveableStateHolder,
        disposeBehavior: NavigatorDisposeBehavior,
        parent: Navigator?
    ): Saver<Navigator, Unit> = Saver(save = { null }, restore = { null })
}

@OptIn(ExperimentalVoyagerApi::class)
@Composable
internal fun CfMonitorRoutes(
    name: String,
    endpoint: String,
    newApi: (String?) -> CfMonitorApi = { CfMonitorApi(endpoint, appPassword = it) }
) {
    val parent = LocalNavigator.currentOrThrow
    val session = remember { CfMonitorSession(newApi) }
    DisposableEffect(session) { onDispose { session.api.clearSession() } }
    val dashboard = remember { CfMonitorDashboardRoute(name, session) { parent.pop() } }
    CompositionLocalProvider(LocalNavigatorSaver provides inMemoryCfRoutes) {
        Navigator(dashboard) { CurrentScreen() }
    }
}

private class CfMonitorSession(private val newApi: (String?) -> CfMonitorApi) {
    var api by mutableStateOf(newApi(null))
        private set
    var access by mutableStateOf<CfMonitorLoginMethod?>(null)
    var adminNeedsAccount by mutableStateOf(false)

    fun candidate(appPassword: String? = null) = newApi(appPassword)

    fun replace(api: CfMonitorApi, access: CfMonitorLoginMethod?) {
        this.api.clearSession()
        this.api = api
        this.access = access
    }
}

private class CfMonitorDashboardRoute(
    private val name: String,
    private val session: CfMonitorSession,
    private val onExit: () -> Unit
) : Screen {
    @Composable override fun Content() = CfMonitorDashboard(name, session, onExit)
}

@Composable
private fun CfMonitorDashboard(name: String, session: CfMonitorSession, onExit: () -> Unit) {
    val navigator = LocalNavigator.currentOrThrow
    val scope = rememberCoroutineScope()
    var nodes by remember { mutableStateOf<List<PublicMonitorNode>?>(null) }
    var query by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf(StatusFilter.ALL) }
    var selected by remember { mutableStateOf<PublicMonitorNode?>(null) }
    var history by remember { mutableStateOf<List<PublicMonitorSample>?>(null) }
    var revision by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<Int?>(null) }
    var showLogin by remember { mutableStateOf(false) }
    var adminLogin by remember { mutableStateOf(false) }
    var signingIn by remember { mutableStateOf(false) }
    var loginError by remember { mutableStateOf<Int?>(null) }
    val needsAccount = session.adminNeedsAccount
    LaunchedEffect(needsAccount) {
        if (needsAccount) {
            adminLogin = true
            loginError = R.string.cf_monitor_admin_account_required
            showLogin = true
            session.adminNeedsAccount = false
        }
    }
    val activeApi = session.api
    val verify = rememberCfMonitorVerification()
    fun openAdmin(api: CfMonitorApi) {
        navigator.push(CfMonitorAdminScreen(api, onAccountRequired = {
            if (session.access == CfMonitorLoginMethod.Account) session.access = null
            session.adminNeedsAccount = true
        }))
    }

    val node = selected
    LaunchedEffect(node?.id, revision) {
        busy = true
        loadError = null
        try {
            if (node == null) {
                nodes = activeApi.nodes(verify)
            } else {
                val refreshedNode = activeApi.node(node.id, verify)
                if (refreshedNode == null) {
                    selected = null
                    nodes = activeApi.nodes(verify)
                    history = null
                } else {
                    selected = refreshedNode
                    history = activeApi.history(refreshedNode.id, verify)
                }
            }
        } catch (error: IOException) {
            loadError = cfMonitorError(error)
            if (error.isAccessDenied()) {
                nodes = null
                history = null
                if (session.access == CfMonitorLoginMethod.Account && !activeApi.signedIn) session.access = null
            }
        } finally {
            busy = false
        }
    }

    val onBack: () -> Unit = {
        cfMonitorBack(selected, onCloseDetail = { selected = null }, onExit = onExit)
    }
    val refresh: () -> Unit = {
        if (!busy && !signingIn) {
            busy = true
            revision++
        }
    }
    BackHandler(enabled = node != null, onBack = onBack)
    CfMonitorPage(
        title = node?.name ?: name.ifBlank { stringResource(R.string.cf_monitor_title) },
        onBack = onBack,
        onRefresh = refresh.takeUnless { busy || signingIn },
        accessAction = {
            if (node == null) {
                IconButton(enabled = !busy && !signingIn, onClick = soundClick {
                    if (activeApi.signedIn) {
                        openAdmin(activeApi)
                    } else {
                        adminLogin = true
                        loginError = null
                        showLogin = true
                    }
                }) {
                    Icon(Icons.Default.Settings, stringResource(R.string.cf_monitor_admin_title))
                }
                TextButton(enabled = !busy && !signingIn, onClick = soundClick {
                    if (session.access == null) {
                        adminLogin = false
                        loginError = null
                        showLogin = true
                    } else {
                        session.replace(session.candidate(), null)
                        nodes = null
                        history = null
                        loadError = null
                        busy = true
                        revision++
                    }
                }) {
                    Text(stringResource(if (session.access == null) R.string.cf_monitor_sign_in else R.string.cf_monitor_sign_out))
                }
            }
        }
    ) { modifier ->
        if (node == null) {
            CfMonitorNodeList(
                nodes = nodes,
                query = query,
                onQueryChange = { query = it },
                statusFilter = statusFilter,
                onStatusFilterSelected = { statusFilter = it },
                busy = busy,
                signingIn = signingIn,
                loadError = loadError,
                onRefresh = refresh,
                onNodeClick = { entry ->
                    loadError = null
                    history = null
                    busy = true
                    selected = entry
                },
                modifier = modifier
            )
        } else {
            CfMonitorDetailContent(
                node = node,
                history = history,
                isLoading = busy,
                error = loadError?.let { stringResource(it) },
                onRefresh = refresh,
                onRetry = refresh,
                modifier = modifier
            )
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
                    val manageClients = adminLogin
                    signingIn = true
                    loginError = null
                    scope.launch {
                        val candidate = session.candidate(secret.takeIf {
                            method == CfMonitorLoginMethod.AppPassword
                        })
                        try {
                            if (method == CfMonitorLoginMethod.Account) candidate.signIn(username, secret, verify)
                            val fresh = if (manageClients) null else candidate.nodes(verify)
                            session.replace(candidate, method)
                            nodes = fresh
                            showLogin = false
                            if (manageClients) openAdmin(candidate)
                        } catch (error: IOException) {
                            loginError = if (error.isAccessDenied()) R.string.cf_monitor_sign_in_denied
                                else cfMonitorError(error)
                        } finally {
                            if (session.api !== candidate) candidate.clearSession()
                            signingIn = false
                        }
                    }
                }
            }
        )
    }
}

@Composable
internal fun rememberCfMonitorVerification(): suspend (MonitorTurnstile.Challenge) -> String {
    var verification by remember { mutableStateOf<Pair<MonitorTurnstile.Challenge, CompletableDeferred<String>>?>(null) }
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
    return remember {
        { challenge ->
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
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CfMonitorNodeList(
    nodes: List<PublicMonitorNode>?,
    query: String,
    onQueryChange: (String) -> Unit,
    statusFilter: StatusFilter,
    onStatusFilterSelected: (StatusFilter) -> Unit,
    busy: Boolean,
    signingIn: Boolean,
    loadError: Int?,
    onRefresh: () -> Unit,
    onNodeClick: (PublicMonitorNode) -> Unit,
    modifier: Modifier = Modifier
) {
    val isTabletLandscape = rememberAdaptiveLayoutInfo().isTabletLandscape
    val onlineCount = remember(nodes) { nodes.orEmpty().count { it.online } }
    val filteredNodes = remember(nodes, query, statusFilter) {
        filterCfMonitorNodes(nodes.orEmpty(), query, statusFilter)
    }

    PullToRefreshBox(isRefreshing = busy, onRefresh = onRefresh, modifier = modifier.fillMaxSize()) {
        AdaptiveContentPane(maxWidth = if (isTabletLandscape) 1400.dp else 920.dp) {
            LazyVerticalGrid(
                columns = if (isTabletLandscape) GridCells.Adaptive(minSize = 360.dp) else GridCells.Fixed(1),
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (signingIn) item(span = { GridItemSpan(maxLineSpan) }) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                loadError?.let { message ->
                    item(span = { GridItemSpan(maxLineSpan) }) { CfMonitorError(message) }
                }
                if (nodes != null) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Spacer(Modifier.height(4.dp))
                        SearchBar(query, onQueryChange)
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        OverviewCard(
                            onlineCount = onlineCount,
                            offlineCount = nodes.size - onlineCount,
                            totalCount = nodes.size,
                            statusFilter = statusFilter,
                            showNetworkMetrics = false,
                            onStatusFilterSelected = onStatusFilterSelected
                        )
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusFilter.entries.forEach { filter ->
                                val label = when (filter) {
                                    StatusFilter.ALL -> R.string.node_filter_all
                                    StatusFilter.ONLINE -> R.string.node_status_online
                                    StatusFilter.OFFLINE -> R.string.node_status_offline
                                }
                                FilterChip(
                                    selected = statusFilter == filter,
                                    onClick = soundClick { onStatusFilterSelected(filter) },
                                    label = { Text(stringResource(label)) }
                                )
                            }
                        }
                    }
                    if (filteredNodes.isEmpty() && !busy && !signingIn && loadError == null) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            EmptyNodeList(
                                hasSearchQuery = query.isNotBlank(),
                                hasGroupFilter = false,
                                hasStatusFilter = statusFilter != StatusFilter.ALL
                            )
                        }
                    }
                    items(filteredNodes, key = { it.id }) { entry ->
                        PanelNodeCard(
                            node = entry.toPanelNodeCardModel(),
                            onClick = soundClick { onNodeClick(entry) },
                            enabled = !busy && !signingIn
                        )
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }
}

internal fun filterCfMonitorNodes(
    nodes: List<PublicMonitorNode>,
    query: String,
    statusFilter: StatusFilter
): List<PublicMonitorNode> {
    val term = query.trim()
    return nodes.filter { node ->
        val matchesStatus = when (statusFilter) {
            StatusFilter.ALL -> true
            StatusFilter.ONLINE -> node.online
            StatusFilter.OFFLINE -> !node.online
        }
        val matchesQuery = term.isEmpty() ||
            node.name.contains(term, ignoreCase = true) ||
            node.region.contains(term, ignoreCase = true) ||
            node.os.contains(term, ignoreCase = true)
        matchesStatus && matchesQuery
    }
}

internal fun cfMonitorBack(selected: PublicMonitorNode?, onCloseDetail: () -> Unit, onExit: () -> Unit) {
    if (selected == null) onExit() else onCloseDetail()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CfMonitorPage(
    title: String,
    onBack: () -> Unit,
    onRefresh: (() -> Unit)? = null,
    accessAction: @Composable () -> Unit = {},
    content: @Composable (Modifier) -> Unit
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
        content(Modifier.padding(padding))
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
