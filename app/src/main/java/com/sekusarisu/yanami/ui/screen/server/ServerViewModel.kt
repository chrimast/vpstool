package com.sekusarisu.yanami.ui.screen.server

import android.content.Context
import cafe.adriel.voyager.core.model.screenModelScope
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.CfMonitorApi
import com.sekusarisu.yanami.data.remote.DetectedPanel
import com.sekusarisu.yanami.data.remote.InvalidPanelUrlException
import com.sekusarisu.yanami.data.remote.PanelDetector
import com.sekusarisu.yanami.data.remote.PublicMonitorEdgeChallengeException
import com.sekusarisu.yanami.data.remote.UnsupportedPanelException
import com.sekusarisu.yanami.domain.model.AuthType
import com.sekusarisu.yanami.domain.model.ServerInstance
import com.sekusarisu.yanami.domain.model.ServerType
import com.sekusarisu.yanami.domain.repository.Requires2FAException
import com.sekusarisu.yanami.domain.repository.ServerRepository
import com.sekusarisu.yanami.mvi.MviViewModel
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/** 实例列表 ViewModel */
class ServerListViewModel(private val repository: ServerRepository, private val context: Context) :
        MviViewModel<ServerContract.ListState, ServerContract.Event, ServerContract.Effect>(
                ServerContract.ListState()
        ) {

    init {
        observeServers()
    }

    private fun observeServers() {
        repository
                .getAllFlow()
                .onEach { servers -> setState { copy(servers = servers, isLoading = false) } }
                .launchIn(screenModelScope)
    }

    override fun onEvent(event: ServerContract.Event) {
        when (event) {
            is ServerContract.Event.SelectServer -> activateServer(event.id)
            is ServerContract.Event.DeleteServer -> deleteServer(event.id)
            else -> {
                /* 其他事件在 AddServerViewModel 处理 */
            }
        }
    }

    private fun activateServer(id: Long) {
        screenModelScope.launch {
            try {
                val server = repository.getById(id)
                if (server == null) {
                    sendEffect(ServerContract.Effect.ShowToast(context.getString(R.string.error_no_server_selected)))
                    return@launch
                }
                repository.setActive(id)
                sendEffect(
                        ServerContract.Effect.ShowToast(context.getString(R.string.server_switched))
                )
                sendEffect(ServerContract.Effect.OpenPanel(server))
            } catch (e: Exception) {
                sendEffect(
                        ServerContract.Effect.ShowToast(
                                context.getString(R.string.server_switch_failed, e.message)
                        )
                )
            }
        }
    }

    private fun deleteServer(id: Long) {
        screenModelScope.launch {
            try {
                repository.remove(id)
                sendEffect(
                        ServerContract.Effect.ShowToast(context.getString(R.string.server_deleted))
                )
            } catch (e: Exception) {
                sendEffect(
                        ServerContract.Effect.ShowToast(
                                context.getString(R.string.server_delete_failed, e.message)
                        )
                )
            }
        }
    }
}

/** 添加/编辑实例 ViewModel */
class AddServerViewModel(
        private val editServerId: Long?,
        private val repository: ServerRepository,
        private val context: Context
) :
        MviViewModel<ServerContract.AddState, ServerContract.Event, ServerContract.Effect>(
                ServerContract.AddState(isLoading = editServerId != null)
        ) {

    private val detector = PanelDetector()
    private var editingServer: ServerInstance? = null
    private var testedCf: Pair<DetectedPanel.Cf, CfMonitorApi?>? = null

    init {
        if (editServerId != null) loadEditingServer(editServerId)
    }

    override fun onDispose() {
        discardTestedSession()
        super.onDispose()
    }

    override fun onEvent(event: ServerContract.Event) {
        if (currentState.isLoading || currentState.isSaving || currentState.isTesting) return
        when (event) {
            is ServerContract.Event.UpdateName -> setState { copy(name = event.name) }
            is ServerContract.Event.UpdateBaseUrl -> editConnection {
                copy(baseUrl = event.url, serverType = null, show2faField = false, twoFaCode = "")
            }
            is ServerContract.Event.UpdateUsername -> editConnection { copy(username = event.username) }
            is ServerContract.Event.UpdatePassword -> editConnection { copy(password = event.password) }
            is ServerContract.Event.UpdateTwoFaCode -> editConnection { copy(twoFaCode = event.code) }
            is ServerContract.Event.UpdateApiKey -> editConnection { copy(apiKey = event.apiKey) }
            is ServerContract.Event.UpdateAuthType -> editConnection {
                copy(authType = event.authType, show2faField = false, twoFaCode = "")
            }
            ServerContract.Event.TestConnection -> connect(save = false)
            ServerContract.Event.SaveServer -> connect(save = true)
            else -> Unit
        }
    }

    private fun editConnection(edit: ServerContract.AddState.() -> ServerContract.AddState) {
        discardTestedSession()
        setState { edit().copy(testResult = null, testError = null) }
    }

    private fun discardTestedSession() {
        testedCf?.second?.clearSession()
        testedCf = null
    }

    private fun connect(save: Boolean) {
        val state = currentState
        if (save && ((editServerId != null && editingServer == null) || state.name.isBlank())) return
        if (state.baseUrl.isBlank() || !state.hasRequiredCredentials()) return
        if (!save) discardTestedSession()
        setState { copy(isTesting = !save, isSaving = save, testResult = null, testError = null) }

        screenModelScope.launch {
            try {
                val panel = testedCf?.first ?: detector.detect(state.baseUrl)
                setState {
                    when (panel) {
                        is DetectedPanel.Cf -> copy(serverType = ServerType.CF_MONITOR, show2faField = false, twoFaCode = "")
                        is DetectedPanel.Komari -> copy(serverType = ServerType.KOMARI)
                    }
                }
                val version = when (panel) {
                    is DetectedPanel.Cf -> {
                        if (state.authType == AuthType.API_KEY && !cfAppPasswordFormat.matches(state.apiKey.trim())) {
                            setState { copy(testError = context.getString(R.string.cf_monitor_app_password_format)) }
                            return@launch
                        }
                        if (testedCf == null) {
                            testedCf = panel to panel.openEditorSession(state, CfPanelSession::verify)
                        }
                        panel.version
                    }
                    is DetectedPanel.Komari -> if (save) panel.version else testKomari(panel.baseUrl, state)
                }
                if (save) {
                    persistServer(currentState.toServerInstance(panel), state.twoFaCode.ifBlank { null })
                } else {
                    val message = if (panel is DetectedPanel.Cf && !panel.isPublic && state.authType == AuthType.GUEST) {
                        R.string.cf_monitor_editor_private_detected
                    } else {
                        R.string.add_server_test_success
                    }
                    setState { copy(testResult = context.getString(message, version)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Requires2FAException) {
                setState { copy(testError = e.message, show2faField = true) }
            } catch (e: Exception) {
                val error = when (e) {
                    is InvalidPanelUrlException -> context.getString(R.string.cf_monitor_editor_invalid_url)
                    is UnsupportedPanelException -> context.getString(R.string.cf_monitor_editor_unsupported_panel)
                    is PublicMonitorEdgeChallengeException -> context.getString(R.string.cf_monitor_edge_challenge)
                    is IOException -> {
                        val cfError = if (currentState.serverType == ServerType.CF_MONITOR) cfMonitorError(e, fallback = 0) else 0
                        if (cfError == 0) context.getString(R.string.add_server_test_fail, e.message)
                        else context.getString(cfError)
                    }
                    else -> context.getString(R.string.add_server_test_fail, e.message)
                }
                setState { copy(testError = error) }
            } finally {
                setState { copy(isTesting = false, isSaving = false) }
            }
        }
    }

    private suspend fun testKomari(baseUrl: String, state: ServerContract.AddState): String = when (state.authType) {
        AuthType.GUEST -> repository.testConnectionAsGuest(baseUrl)
        AuthType.API_KEY -> repository.testConnectionWithApiKey(baseUrl, state.apiKey)
        AuthType.PASSWORD -> repository.testConnection(
            baseUrl, state.username.trim(), state.password, state.twoFaCode.ifBlank { null }
        )
    }

    private suspend fun persistServer(normalizedInstance: ServerInstance, twoFaCode: String?) {
        try {
            val original = editingServer
            if (original != null) {
                val authChanged = original.serverType != normalizedInstance.serverType ||
                        original.baseUrl != normalizedInstance.baseUrl ||
                        original.username != normalizedInstance.username ||
                        original.password != normalizedInstance.password ||
                        original.authType != normalizedInstance.authType ||
                        original.apiKey != normalizedInstance.apiKey
                val updated = normalizedInstance.copy(
                    id = original.id,
                    isActive = original.isActive,
                    createdAt = original.createdAt,
                    sessionToken = original.sessionToken.takeIf { !authChanged && normalizedInstance.serverType == ServerType.KOMARI }
                )
                repository.update(updated)
                val openPanel = updated.isActive && testedCf?.second != null
                if (openPanel) handOffSession(updated) else discardTestedSession()
                sendEffect(ServerContract.Effect.ServerUpdated(updated.takeIf { openPanel }))
            } else {
                val id = repository.add(normalizedInstance)
                val saved = normalizedInstance.copy(id = id, isActive = true)
                repository.setActive(id)
                handOffSession(saved)
                if (saved.serverType == ServerType.KOMARI) {
                    try {
                        repository.login(saved, twoFaCode)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        android.util.Log.w("AddServerVM", "Initial login failed: ${e.message}")
                    }
                }
                sendEffect(ServerContract.Effect.ServerSaved(saved))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            setState { copy(testError = context.getString(R.string.add_server_save_failed, e.message)) }
        }
    }

    private fun handOffSession(server: ServerInstance) {
        testedCf?.second?.let { CfPanelSession.adopt(server, it) }
        testedCf = null
    }

    private fun loadEditingServer(id: Long) {
        screenModelScope.launch {
            val server = try {
                repository.getById(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (server == null) {
                sendEffect(ServerContract.Effect.ShowToast(context.getString(R.string.error_no_server_selected)))
                sendEffect(ServerContract.Effect.NavigateBack)
                return@launch
            }
            editingServer = server
            setState {
                copy(
                        isLoading = false,
                        serverType = server.serverType,
                        name = server.name,
                        baseUrl = server.baseUrl,
                        username = server.username,
                        password = server.password,
                        show2faField = server.requires2fa,
                        authType = server.authType,
                        apiKey = server.apiKey ?: ""
                )
            }
        }
    }
}
