package com.sekusarisu.yanami.ui.screen.server

import android.content.Context
import cafe.adriel.voyager.core.model.screenModelScope
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.PublicMonitorApi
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

    private var editingServer: ServerInstance? = null

    init {
        if (editServerId != null) {
            loadEditingServer(editServerId)
        }
    }

    override fun onEvent(event: ServerContract.Event) {
        if (currentState.isLoading || currentState.isSaving) return
        when (event) {
            is ServerContract.Event.UpdateServerType -> {
                if (editServerId == null && !currentState.isTesting) {
                    setState { copy(serverType = event.serverType, testResult = null, testError = null) }
                }
            }
            is ServerContract.Event.UpdateName -> setState { copy(name = event.name) }
            is ServerContract.Event.UpdateBaseUrl -> setState {
                copy(baseUrl = event.url, testResult = null, testError = null)
            }
            is ServerContract.Event.UpdateUsername -> setState { copy(username = event.username) }
            is ServerContract.Event.UpdatePassword -> setState { copy(password = event.password) }
            is ServerContract.Event.UpdateTwoFaCode -> setState { copy(twoFaCode = event.code) }
            is ServerContract.Event.UpdateAuthType ->
                    setState {
                        copy(
                                authType = event.authType,
                                testResult = null,
                                testError = null
                        )
                    }
            is ServerContract.Event.UpdateApiKey -> setState { copy(apiKey = event.apiKey) }
            is ServerContract.Event.TestConnection -> testConnection()
            is ServerContract.Event.SaveServer -> saveServer()
            else -> {
                /* 其他事件不处理 */
            }
        }
    }

    private fun testConnection() {
        val state = currentState
        if (state.isTesting || state.isSaving || state.isLoading) return
        if (state.serverType == ServerType.CF_MONITOR) {
            testPublicConnection(state.baseUrl)
            return
        }

        when (state.authType) {
            AuthType.GUEST -> {
                if (state.baseUrl.isBlank()) {
                    sendEffect(
                            ServerContract.Effect.ShowToast(
                                    context.getString(R.string.add_server_fill_guest_url)
                            )
                    )
                    return
                }
            }
            AuthType.API_KEY -> {
                if (state.baseUrl.isBlank() || state.apiKey.isBlank()) {
                    sendEffect(
                            ServerContract.Effect.ShowToast(
                                    context.getString(R.string.add_server_fill_api_key)
                            )
                    )
                    return
                }
            }
            AuthType.PASSWORD -> {
                if (state.baseUrl.isBlank() ||
                                state.username.isBlank() ||
                                state.password.isBlank()
                ) {
                    sendEffect(
                            ServerContract.Effect.ShowToast(
                                    context.getString(R.string.add_server_fill_required)
                            )
                    )
                    return
                }
            }
        }

        setState { copy(isTesting = true, testResult = null, testError = null) }

        screenModelScope.launch {
            try {
                val version =
                        when (state.authType) {
                            AuthType.GUEST ->
                                    repository.testConnectionAsGuest(state.baseUrl)
                            AuthType.API_KEY ->
                                    repository.testConnectionWithApiKey(
                                            state.baseUrl,
                                            state.apiKey
                                    )
                            AuthType.PASSWORD -> {
                                val twoFaCode = state.twoFaCode.ifBlank { null }
                                repository.testConnection(
                                        state.baseUrl,
                                        state.username,
                                        state.password,
                                        twoFaCode
                                )
                            }
                        }
                setState {
                    copy(
                            isTesting = false,
                            testResult =
                                    context.getString(R.string.add_server_test_success, version),
                            testError = null,
                            show2faField = false
                    )
                }
            } catch (e: Requires2FAException) {
                setState {
                    copy(
                            isTesting = false,
                            testResult = null,
                            testError = e.message,
                            show2faField = true
                    )
                }
            } catch (e: Exception) {
                setState {
                    copy(
                            isTesting = false,
                            testResult = null,
                            testError = context.getString(R.string.add_server_test_fail, e.message)
                    )
                }
            }
        }
    }

    private fun testPublicConnection(url: String) {
        val base = PublicMonitorApi.parseBase(url) ?: return
        setState { copy(isTesting = true, testResult = null, testError = null) }
        screenModelScope.launch {
            try {
                PublicMonitorApi().nodes(base)
                setState {
                    if (baseUrl == url) copy(testResult = context.getString(R.string.public_monitor_connected)) else this
                }
            } catch (e: IOException) {
                setState {
                    if (baseUrl == url) copy(testError = context.getString(publicMonitorErrorMessage(e))) else this
                }
            } finally {
                setState { copy(isTesting = false) }
            }
        }
    }

    private fun saveServer() {
        val state = currentState
        if (state.isTesting || (editServerId != null && editingServer == null)) return
        if (state.serverType == ServerType.CF_MONITOR) {
            val baseUrl = PublicMonitorApi.parseBase(state.baseUrl)
            val error = when {
                state.name.isBlank() -> R.string.add_server_fill_all
                baseUrl == null -> R.string.cf_monitor_editor_invalid_url
                else -> null
            }
            if (error != null) {
                sendEffect(ServerContract.Effect.ShowToast(context.getString(error)))
                return
            }
            persistServer(
                ServerInstance(
                    name = state.name.trim(),
                    baseUrl = checkNotNull(baseUrl).toString(),
                    username = "",
                    password = "",
                    authType = AuthType.GUEST,
                    serverType = ServerType.CF_MONITOR
                ),
                twoFaCode = null
            )
            return
        }

        when (state.authType) {
            AuthType.GUEST -> {
                if (state.name.isBlank() || state.baseUrl.isBlank()) {
                    sendEffect(
                            ServerContract.Effect.ShowToast(
                                    context.getString(R.string.add_server_fill_all)
                            )
                    )
                    return
                }
            }
            AuthType.API_KEY -> {
                if (state.name.isBlank() || state.baseUrl.isBlank() || state.apiKey.isBlank()) {
                    sendEffect(
                            ServerContract.Effect.ShowToast(
                                    context.getString(R.string.add_server_fill_all)
                            )
                    )
                    return
                }
            }
            AuthType.PASSWORD -> {
                if (state.name.isBlank() ||
                                state.baseUrl.isBlank() ||
                                state.username.isBlank() ||
                                state.password.isBlank()
                ) {
                    sendEffect(
                            ServerContract.Effect.ShowToast(
                                    context.getString(R.string.add_server_fill_all)
                            )
                    )
                    return
                }
            }
        }

        persistServer(
            ServerInstance(
                name = state.name.trim(),
                baseUrl = state.baseUrl.trim().trimEnd('/'),
                username = state.username.trim(),
                password = state.password,
                requires2fa = state.show2faField,
                authType = state.authType,
                apiKey = state.apiKey.ifBlank { null },
                serverType = ServerType.KOMARI
            ),
            twoFaCode = state.twoFaCode.ifBlank { null }
        )
    }

    private fun persistServer(normalizedInstance: ServerInstance, twoFaCode: String?) {
        setState { copy(isSaving = true) }
        screenModelScope.launch {
            try {
                val original = editingServer
                if (original != null) {
                    val authChanged =
                            original.baseUrl != normalizedInstance.baseUrl ||
                                    original.username != normalizedInstance.username ||
                                    original.password != normalizedInstance.password ||
                                    original.authType != normalizedInstance.authType ||
                                    original.apiKey != normalizedInstance.apiKey

                    val updated =
                            original.copy(
                                    name = normalizedInstance.name,
                                    baseUrl = normalizedInstance.baseUrl,
                                    username = normalizedInstance.username,
                                    password = normalizedInstance.password,
                                    sessionToken = if (authChanged) null else original.sessionToken,
                                    requires2fa = normalizedInstance.requires2fa,
                                    authType = normalizedInstance.authType,
                                    apiKey = normalizedInstance.apiKey
                            )
                    repository.update(updated)
                    setState { copy(isSaving = false) }
                    sendEffect(ServerContract.Effect.ServerUpdated)
                } else {
                    val id = repository.add(normalizedInstance)
                    repository.setActive(id)

                    val savedInstance = normalizedInstance.copy(id = id, isActive = true)
                    if (savedInstance.serverType == ServerType.KOMARI) {
                        try {
                            repository.login(savedInstance, twoFaCode)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.util.Log.w("AddServerVM", "Initial login failed: ${e.message}")
                        }
                    }

                    setState { copy(isSaving = false) }
                    sendEffect(ServerContract.Effect.ServerSaved(savedInstance))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setState { copy(isSaving = false) }
                sendEffect(
                        ServerContract.Effect.ShowToast(
                                context.getString(R.string.add_server_save_failed, e.message)
                        )
                )
            }
        }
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
