package com.sekusarisu.yanami.ui.screen.server

import android.content.Context
import cafe.adriel.voyager.core.model.screenModelScope
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.PublicMonitorApi
import com.sekusarisu.yanami.domain.model.ServerInstance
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
                val server = repository.getById(id) ?: return@launch
                repository.setActive(id)
                sendEffect(
                        ServerContract.Effect.ShowToast(context.getString(R.string.server_switched))
                )
                sendEffect(ServerContract.Effect.OpenPublicMonitor(server.id, server.name, server.baseUrl))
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
        when (event) {
            is ServerContract.Event.UpdateName -> setState { copy(name = event.name) }
            is ServerContract.Event.UpdateBaseUrl -> setState {
                copy(baseUrl = event.url, testResult = null, testError = null)
            }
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
        val base = PublicMonitorApi.parseBase(state.baseUrl)
        if (base == null) {
            setState { copy(testResult = null, testError = context.getString(R.string.public_monitor_invalid_url)) }
            return
        }
        setState { copy(isTesting = true, testResult = null, testError = null) }
        screenModelScope.launch {
            try {
                PublicMonitorApi().nodes(base)
                setState {
                    if (baseUrl == state.baseUrl) copy(testResult = context.getString(R.string.public_monitor_connected))
                    else this
                }
            } catch (e: IOException) {
                setState {
                    if (baseUrl == state.baseUrl) copy(testError = context.getString(publicMonitorErrorMessage(e)))
                    else this
                }
            } finally {
                setState { copy(isTesting = false) }
            }
        }
    }

    private fun saveServer() {
        val state = currentState
        if (state.isTesting || state.isSaving || state.isLoading) return
        val base = PublicMonitorApi.parseBase(state.baseUrl)
        if (base == null) {
            setState { copy(testResult = null, testError = context.getString(R.string.public_monitor_invalid_url)) }
            return
        }
        if (state.name.isBlank()) {
            sendEffect(
                    ServerContract.Effect.ShowToast(
                            context.getString(R.string.add_server_fill_all)
                    )
            )
            return
        }

        setState { copy(isSaving = true) }

        screenModelScope.launch {
            try {
                val normalizedInstance = ServerInstance(
                        name = state.name.trim(),
                        baseUrl = base.toString()
                )

                if (editingServer != null) {
                    val original = editingServer!!
                    val updated = original.copy(
                            name = normalizedInstance.name,
                            baseUrl = normalizedInstance.baseUrl
                    )
                    repository.update(updated)
                    setState { copy(isSaving = false) }
                    sendEffect(ServerContract.Effect.ServerUpdated)
                } else {
                    val id = repository.add(normalizedInstance)
                    repository.setActive(id)
                    setState { copy(isSaving = false) }
                    sendEffect(ServerContract.Effect.OpenPublicMonitor(id, normalizedInstance.name, normalizedInstance.baseUrl))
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
            val server = repository.getById(id)
            if (server == null) {
                sendEffect(ServerContract.Effect.NavigateBack)
                return@launch
            }
            editingServer = server
            setState {
                copy(
                        name = server.name,
                        baseUrl = server.baseUrl,
                        isLoading = false
                )
            }
        }
    }
}
