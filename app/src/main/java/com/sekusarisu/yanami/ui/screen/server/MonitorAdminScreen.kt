package com.sekusarisu.yanami.ui.screen.server

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

import androidx.compose.ui.Modifier

import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.MonitorAdminApi
import com.sekusarisu.yanami.data.remote.MonitorAdminException
import com.sekusarisu.yanami.data.remote.MonitorClient
import com.sekusarisu.yanami.data.remote.MonitorDeployment
import com.sekusarisu.yanami.data.remote.MonitorThemeStore
import com.sekusarisu.yanami.data.remote.MonitorTurnstile
import com.sekusarisu.yanami.data.remote.MonitorFeatureRequest
import com.sekusarisu.yanami.ui.screen.AdaptiveContentPane
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

internal class MonitorAdminScreen(private val initialUrl: String) : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val context = LocalContext.current
        var section by remember { mutableStateOf<AdminSection?>(null) }
        var themesOpen by remember { mutableStateOf(false) }
        var terminal by remember { mutableStateOf<MonitorClient?>(null) }

        var url by rememberSaveable { mutableStateOf(initialUrl) }
        var username by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var accountNotice by remember { mutableStateOf<Int?>(null) }
        var session by remember { mutableStateOf<MonitorAdminApi?>(null) }
        var clients by remember { mutableStateOf(emptyList<MonitorClient>()) }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<IOException?>(null) }
        var dialog by remember { mutableStateOf<ClientAction?>(null) }
        var deployment by remember { mutableStateOf<MonitorDeployment?>(null) }
        var order by remember { mutableStateOf<List<MonitorClient>?>(null) }
        var selection by remember { mutableStateOf<Set<String>?>(null) }

        var loginFailed by remember { mutableStateOf(false) }
        var verification by remember { mutableStateOf<Pair<MonitorTurnstile.Challenge, CompletableDeferred<String>>?>(null) }
        val base = remember(url) { MonitorAdminApi.parseBase(url) }
        val active = session

        suspend fun verifyTurnstile(challenge: MonitorTurnstile.Challenge): String {
            val result = CompletableDeferred<String>()
            verification = challenge to result
            try {
                return result.await()
            } finally {
                verification = null
                result.cancel()
            }
        }

        verification?.let { (challenge, result) ->
            key(challenge) {
                MonitorTurnstileDialog(
                    challenge,
                    onResult = { result.complete(it) },
                    onFailure = { result.completeExceptionally(it) },
                    onCancel = { result.cancel() }
                )
            }
        }


        fun submit(block: suspend () -> Unit) {
            if (busy) return
            busy = true
            error = null
            loginFailed = active == null
            scope.launch {
                try {
                    block()
                } catch (e: IOException) {
                    error = e
                } finally {
                    if (session?.signedIn == false) {
                        session = null
                        clients = emptyList()
                        dialog = null
                        order = null
                        deployment = null
                        selection = null
                    }
                    busy = false
                }
            }
        }

        if (active != null) {
            val leaveSection: () -> Unit = {
                section = null
                if (!active.signedIn) {
                    session = null
                    clients = emptyList()
                    selection = null
                }
            }
            val changed: () -> Unit = { submit { clients = active.clients(); selection = null } }
            val request: MonitorFeatureRequest = remember(active) { active::featureRequest }
            section?.let { current ->
                BackHandler(onBack = leaveSection)
                when (current) {
                    AdminSection.Settings -> MonitorSettingsScreen(active, leaveSection)
                    AdminSection.AccountSecurity -> MonitorAccountSecurityScreen(active, username.trim(), leaveSection, ::verifyTurnstile) { notice ->
                        error = null
                        accountNotice = notice
                        if (notice == R.string.monitor_account_credentials_saved) username = ""
                        leaveSection()
                    }
                    AdminSection.Database -> MonitorDatabaseScreen(active, leaveSection, changed)
                    AdminSection.Batch -> MonitorBatchEditScreen(active, leaveSection, changed, selection.orEmpty())
                    AdminSection.Dns -> NativeDnsHubScreen(request, leaveSection)
                    AdminSection.Waf -> NativeWafScreen(request, leaveSection)
                }
                return
            }
            if (themesOpen && base != null) {
                val store = remember(active, base) { MonitorThemeStore.forEndpoint(base, active::cf) }
                MonitorThemeStoreDialog(store, onDismiss = { themesOpen = false; if (!active.signedIn) leaveSection() })
            }
            terminal?.let { node ->
                MonitorTerminalDialog(
                    nodeName = node.name.ifBlank { node.id },
                    checkCanEnable = active::checkCanEnableTerminal,
                    setEnabled = { active.setTerminalEnabled(node.id, it) },
                    connect = { active.connectTerminal(node.id, it) },
                    onDismiss = { terminal = null; if (!active.signedIn) leaveSection() },
                    onCleanupFailure = {
                        android.widget.Toast.makeText(context, R.string.monitor_terminal_cleanup_failed, android.widget.Toast.LENGTH_LONG).show()
                    }
                )
            }
        }

        Scaffold(topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.monitor_admin_title, stringResource(R.string.server_type_cf_monitor)), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = { navigator.pop() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
                    }
                },
                actions = {
                    if (active != null) {
                        IconButton(enabled = !busy, onClick = { submit { clients = active.clients(); selection = null } }) {
                            Icon(Icons.Default.Refresh, stringResource(R.string.public_monitor_refresh))
                        }
                    }
                }
            )
        }) { padding ->
            AdaptiveContentPane(Modifier.padding(padding).imePadding()) {
                LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    if (active == null) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                AdminField(url, { url = it }, R.string.add_server_url_label,
                                    !busy, KeyboardType.Uri, invalid = url.isNotBlank() && base == null)
                                AdminField(username, { username = it }, R.string.add_server_username_label, !busy)
                                AdminField(password, { password = it }, R.string.add_server_password_label, !busy, KeyboardType.Password)
                                accountNotice?.let { Text(stringResource(it)) }
                                error?.let { AdminError(it, signingIn = loginFailed) }
                                Text(stringResource(R.string.monitor_admin_session_only), style = MaterialTheme.typography.bodySmall)
                                Button(enabled = !busy && base != null && username.isNotBlank() && password.isNotEmpty(), onClick = {
                                    if (base == null) return@Button
                                    accountNotice = null
                                    val endpoint = url
                                    submit {
                                        val api = MonitorAdminApi(endpoint)
                                        val secret = password
                                        password = ""
                                        clients = api.signIn(username.trim(), secret, ::verifyTurnstile)
                                        session = api
                                    }
                                }) { Text(stringResource(R.string.monitor_admin_sign_in)) }
                            }
                        }
                    } else {
                        item {
                            Column {
                                Text(url, style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(enabled = !busy && selection == null, onClick = { error = null; dialog = ClientAction.Add }) {
                                        Text(stringResource(R.string.monitor_admin_add))
                                    }
                                    TextButton(enabled = !busy, onClick = { submit { active.signOut() } }) {
                                        Text(stringResource(R.string.monitor_admin_sign_out))
                                    }
                                }
                                TextButton(enabled = !busy && selection == null && clients.size > 1, onClick = {
                                    error = null
                                    order = clients
                                }) { Text(stringResource(R.string.native_admin_order)) }
                                androidx.compose.foundation.layout.FlowRow {
                                    AdminSection.entries.forEach { target ->
                                        TextButton(enabled = !busy, onClick = { section = target }) {
                                            Text(stringResource(target.label))
                                        }
                                    }
                                    TextButton(enabled = !busy, onClick = { themesOpen = true }) {
                                        Text(stringResource(R.string.monitor_theme_store_title))
                                    }
                                }
                                val selected = selection
                                if (selected == null) {
                                    TextButton(enabled = !busy && clients.isNotEmpty(), onClick = { selection = emptySet() }) {
                                        Text(stringResource(R.string.native_admin_select))
                                    }
                                } else {
                                    TextButton(enabled = !busy && selected.isNotEmpty(), onClick = {
                                        error = null
                                        dialog = ClientAction.Delete(clients.filter { it.id in selected }, batch = true)
                                    }) { Text(stringResource(R.string.native_admin_delete_selected, selected.size)) }
                                    TextButton(enabled = !busy, onClick = { selection = null }) { Text(stringResource(R.string.action_cancel)) }
                                }
                            }
                        }
                        if (dialog == null) error?.let { failure -> item { AdminError(failure) } }
                        if (clients.isEmpty()) item { Text(stringResource(R.string.monitor_admin_empty)) }
                        items(clients) { client ->
                            val label = client.name.ifBlank { client.id }
                            val selected = selection
                            val toggleSelection = {
                                if (selected != null) {
                                    selection = if (client.id in selected) selected - client.id else selected + client.id
                                }
                            }
                            ListItem(
                                headlineContent = { Text(label) },
                                leadingContent = if (selected != null) ({ Checkbox(checked = client.id in selected, onCheckedChange = null, enabled = !busy) }) else null,
                                supportingContent = {
                                    Column {
                                        Text(client.id)
                                        if (client.group.isNotBlank()) Text(client.group)
                                        if (client.hidden) Text(stringResource(R.string.monitor_admin_hidden))
                                    }
                                },
                                modifier = if (selected != null) {
                                    Modifier.toggleable(client.id in selected, enabled = !busy, role = Role.Checkbox) { toggleSelection() }
                                } else {
                                    Modifier.clickable(enabled = !busy, role = Role.Button, onClickLabel = stringResource(R.string.action_edit)) {
                                        error = null
                                        dialog = ClientAction.Edit(client)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
        val action = dialog
        deployment?.let { NativeDeploymentDialog(it) { deployment = null } }
        if (active != null) order?.let { draft ->
            NativeOrderDialog(draft, busy, error, onChange = { order = it },
                onDismiss = { if (!busy) { order = null; error = null } }, onSave = {
                    submit {
                        active.saveOrder(draft.map { it.id })
                        clients = draft
                        order = null
                        clients = active.clients()
                    }
                })
        }
        if (active != null && action != null) {
            when (action) {
                is ClientAction.Delete -> AlertDialog(
                    onDismissRequest = { if (!busy) dialog = null },
                    title = { Text(stringResource(R.string.action_delete)) },
                    text = {
                        Column {
                            Text(if (action.batch) stringResource(R.string.native_admin_confirm_batch, action.clients.size)
                                else action.clients.single().let { stringResource(R.string.monitor_admin_confirm_delete, it.name.ifBlank { it.id }) })
                            error?.let { AdminError(it) }
                        }
                    },
                    confirmButton = {
                        TextButton(enabled = !busy, onClick = {
                            submit {
                                val ids = action.clients.map { it.id }.toSet()
                                if (action.batch) active.deleteBatch(ids) else active.delete(action.clients.single())
                                dialog = null
                                selection = null
                                clients = clients.filterNot { it.id in ids }
                                clients = active.clients()
                            }
                        }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
                    },
                    dismissButton = {
                        TextButton(enabled = !busy, onClick = { dialog = null }) { Text(stringResource(R.string.action_cancel)) }
                    }
                )
                else -> NativeServerEditor(
                    client = (action as? ClientAction.Edit)?.client,
                    busy = busy,
                    error = error,
                    onDismiss = { if (!busy) dialog = null },
                    onDelete = { error = null; dialog = ClientAction.Delete(listOf(it)) },
                    onTerminal = { target -> dialog = null; terminal = target },
                    onDisableTerminal = { target ->
                        submit {
                            active.setTerminalEnabled(target.id, false)
                            dialog = null
                            android.widget.Toast.makeText(context, R.string.monitor_terminal_disabled, android.widget.Toast.LENGTH_SHORT).show()
                        }
                    },
                    onDeploy = { target ->
                        submit {
                            deployment = active.deployment(target)
                            dialog = null
                        }
                    },
                    onSave = { client, config ->
                        submit {
                            if (client == null) active.add(config) else active.edit(client, config)
                            dialog = null
                            clients = active.clients()
                        }
                    }
                )
            }
        }
    }
}

private enum class AdminSection(val label: Int) {
    Settings(R.string.monitor_ops_settings), AccountSecurity(R.string.monitor_account_title), Database(R.string.monitor_ops_database),
    Batch(R.string.monitor_ops_batch), Dns(R.string.native_dnshub_title), Waf(R.string.native_waf_title)
}

private sealed interface ClientAction {
    data object Add : ClientAction
    data class Edit(val client: MonitorClient) : ClientAction
    data class Delete(val clients: List<MonitorClient>, val batch: Boolean = false) : ClientAction
}

@Composable
private fun AdminField(
    value: String, onChange: (String) -> Unit, label: Int, enabled: Boolean,
    keyboard: KeyboardType = KeyboardType.Text, invalid: Boolean = false
) {
    OutlinedTextField(
        value = value, onValueChange = onChange,
        label = { Text(stringResource(label)) },
        modifier = Modifier.fillMaxWidth(), enabled = enabled, singleLine = true, isError = invalid,
        supportingText = if (invalid) ({ Text(stringResource(R.string.public_monitor_invalid_url)) }) else null,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        visualTransformation = if (keyboard == KeyboardType.Password || keyboard == KeyboardType.NumberPassword)
            PasswordVisualTransformation() else VisualTransformation.None
    )
}

@Composable
internal fun AdminError(error: IOException, signingIn: Boolean = false) {
    val failure = error as? MonitorAdminException
    val status = failure?.status
    val message = when {
        failure?.reason == MonitorAdminException.Reason.EDGE_CHALLENGE -> stringResource(R.string.monitor_edge_challenge)
        failure?.reason == MonitorAdminException.Reason.TURNSTILE -> stringResource(R.string.monitor_admin_turnstile)
        failure?.reason == MonitorAdminException.Reason.HTML_CHALLENGE -> stringResource(R.string.monitor_admin_html_challenge)
        failure?.reason == MonitorAdminException.Reason.CLIENT_LIST -> stringResource(R.string.monitor_admin_initial_list_failed)
        status == 401 && signingIn -> stringResource(R.string.monitor_admin_bad_login)
        status == 401 -> stringResource(R.string.monitor_admin_expired)
        status == 403 -> stringResource(R.string.monitor_admin_forbidden)
        status != null -> stringResource(R.string.monitor_admin_http_error, status)
        else -> stringResource(R.string.monitor_admin_failed)
    }
    Text(message, color = MaterialTheme.colorScheme.error)
}
