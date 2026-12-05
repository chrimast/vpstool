package com.sekusarisu.yanami.ui.screen.server

import androidx.compose.runtime.*
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.*
import com.sekusarisu.yanami.domain.model.ServerInstance
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal object CfPanelSession {
    internal class Login(
        val server: ServerInstance,
        val admin: Boolean,
        val username: String = "",
        val secret: String = ""
    ) {
        val result = CompletableDeferred<CfMonitorApi>()
    }

    internal class Verification(val challenge: MonitorTurnstile.Challenge) {
        val result = CompletableDeferred<String>()
    }

    private val loginLock = Mutex()
    private val verificationLock = Mutex()
    internal var login by mutableStateOf<Login?>(null)
        private set
    internal var verification by mutableStateOf<Verification?>(null)
        private set
    private var owner: Pair<Long, String>? = null
    private var current: CfMonitorApi? = null

    private fun use(server: ServerInstance): CfMonitorApi {
        val key = server.id to server.baseUrl
        if (key != owner) {
            clear()
            owner = key
        }
        return current ?: CfMonitorApi(
            server.baseUrl,
            appPassword = server.apiKey.takeIf { server.authType == com.sekusarisu.yanami.domain.model.AuthType.API_KEY }
        ).also { current = it }
    }

    fun clear() {
        current?.clearSession()
        current = null
        owner = null
        login?.result?.cancel()
        verification?.result?.cancel()
    }

    // The editor has already authenticated against this exact endpoint.
    fun adopt(server: ServerInstance, api: CfMonitorApi) {
        clear()
        owner = server.id to server.baseUrl
        current = api
    }

    suspend fun api(server: ServerInstance, admin: Boolean = false): CfMonitorApi =
        withContext(Dispatchers.Main.immediate) {
            val api = use(server)
            if (admin && !api.signedIn) authenticate(server, api, admin = true) else api
        }

    suspend fun <T> read(server: ServerInstance, block: suspend (CfMonitorApi) -> T): T {
        val api = api(server)
        return try {
            block(api)
        } catch (error: IOException) {
            if (!error.isCfAccessDenied()) throw error
            val signedIn = withContext(Dispatchers.Main.immediate) { authenticate(server, api, admin = false) }
            block(signedIn)
        }
    }

    private suspend fun authenticate(server: ServerInstance, failed: CfMonitorApi, admin: Boolean): CfMonitorApi =
        loginLock.withLock {
            val api = use(server)
            if ((admin && api.signedIn) || (!admin && api !== failed)) return@withLock api
            var request = Login(
                server,
                admin,
                username = server.username,
                secret = if (server.authType == com.sekusarisu.yanami.domain.model.AuthType.PASSWORD)
                    server.password else server.apiKey.orEmpty()
            )
            if (server.authType == com.sekusarisu.yanami.domain.model.AuthType.API_KEY && api.appPassword != null) {
                if (admin) {
                    request = Login(server, admin = true, username = server.username, secret = "")
                }
            }
            val existingLoginCanOnlyRead = server.authType == com.sekusarisu.yanami.domain.model.AuthType.API_KEY &&
                api.appPassword != null
            if (server.authType == com.sekusarisu.yanami.domain.model.AuthType.PASSWORD &&
                server.username.isNotBlank() && server.password.isNotBlank() && !api.signedIn
            ) {
                val candidate = CfMonitorApi(server.baseUrl)
                try {
                    candidate.signIn(server.username, server.password, ::verify)
                    current = candidate
                    return@withLock candidate
                } catch (e: IOException) {
                    candidate.clearSession()
                    if (!e.isCfAccessDenied()) throw e
                    request = Login(server, admin, server.username, server.password)
                }
            } else if (server.authType == com.sekusarisu.yanami.domain.model.AuthType.API_KEY &&
                !existingLoginCanOnlyRead
            ) {
                request = Login(server, admin)
            }
            login = request
            try {
                val replacement = request.result.await()
                if (owner != (server.id to server.baseUrl) || current !== api) {
                    replacement.clearSession()
                    throw PublicMonitorHttpException(401)
                }
                api.clearSession()
                current = replacement
                replacement
            } finally {
                request.result.cancel()
                if (login === request) login = null
            }
        }

    suspend fun verify(challenge: MonitorTurnstile.Challenge): String = withContext(Dispatchers.Main.immediate) {
        verificationLock.withLock {
            val request = Verification(challenge)
            verification = request
            try {
                request.result.await()
            } finally {
                request.result.cancel()
                if (verification === request) verification = null
            }
        }
    }
}

@Composable
internal fun CfPanelDialogs() {
    DisposableEffect(Unit) { onDispose { CfPanelSession.clear() } }
    CfPanelSession.login?.let { request ->
        key(request) {
            val scope = rememberCoroutineScope()
            var busy by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf<Int?>(null) }
            CfMonitorLoginDialog(
                busy = busy,
                error = error,
                accountOnly = request.admin,
                initialUsername = request.username,
                initialSecret = request.secret,
                onDismiss = {
                    if (!busy) request.result.completeExceptionally(PublicMonitorHttpException(401))
                },
                onSubmit = submit@{ method, username, secret ->
                    if (busy || request.result.isCompleted) return@submit
                    busy = true
                    error = null
                    scope.launch {
                        val api = if (secret.isEmpty() && request.server.authType == com.sekusarisu.yanami.domain.model.AuthType.API_KEY) {
                            CfMonitorApi(request.server.baseUrl, appPassword = request.server.apiKey)
                        } else {
                            CfMonitorApi(request.server.baseUrl, appPassword = secret.takeIf {
                                method == CfMonitorLoginMethod.AppPassword
                            })
                        }
                        var accepted = false
                        try {
                            if (method == CfMonitorLoginMethod.Account && secret.isNotEmpty()) {
                                api.signIn(username, secret, CfPanelSession::verify)
                            }
                            if (!request.admin) api.nodes(CfPanelSession::verify)
                            accepted = request.result.complete(api)
                        } catch (failure: IOException) {
                            error = if (failure.isCfAccessDenied()) R.string.cf_monitor_sign_in_denied else cfMonitorError(failure)
                        } finally {
                            if (!accepted) api.clearSession()
                            busy = false
                        }
                    }
                })
        }
    }
    CfPanelSession.verification?.let { request ->
        key(request) {
            CfMonitorTurnstileDialog(request.challenge,
                onResult = { request.result.complete(it) },
                onFailure = {
                    request.result.completeExceptionally(if (it.reason == MonitorAdminException.Reason.EDGE_CHALLENGE)
                        PublicMonitorEdgeChallengeException() else PublicMonitorVerificationException())
                },
                onCancel = { request.result.completeExceptionally(PublicMonitorVerificationException()) })
        }
    }
}

private fun IOException.isCfAccessDenied() = this is PublicMonitorLoginException ||
    this is PublicMonitorHttpException && statusCode in listOf(401, 403)

internal fun cfMonitorError(error: IOException, fallback: Int = R.string.cf_monitor_load_failed): Int = when {
    error is PublicMonitorEdgeChallengeException -> R.string.cf_monitor_edge_challenge
    error is PublicMonitorVerificationException -> R.string.cf_monitor_verify_incomplete
    error.isCfAccessDenied() -> R.string.cf_monitor_access_denied
    else -> fallback
}
