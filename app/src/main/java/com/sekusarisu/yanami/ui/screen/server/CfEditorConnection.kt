package com.sekusarisu.yanami.ui.screen.server

import com.sekusarisu.yanami.data.remote.CfMonitorApi
import com.sekusarisu.yanami.data.remote.DetectedPanel
import com.sekusarisu.yanami.data.remote.MonitorTurnstile
import com.sekusarisu.yanami.domain.model.AuthType
import com.sekusarisu.yanami.domain.model.ServerInstance
import com.sekusarisu.yanami.domain.model.ServerType

internal suspend fun DetectedPanel.Cf.openEditorSession(
    state: ServerContract.AddState,
    verify: suspend (MonitorTurnstile.Challenge) -> String,
    createApi: (String?) -> CfMonitorApi = { CfMonitorApi(baseUrl, appPassword = it) }
): CfMonitorApi? {
    // A private panel can be saved as a guest profile and signed into when opened.
    if (state.authType == AuthType.GUEST && !isPublic) return null

    val api = createApi(state.apiKey.trim().takeIf { state.authType == AuthType.API_KEY })
    var accepted = false
    try {
        if (state.authType == AuthType.PASSWORD) api.signIn(state.username.trim(), state.password, verify)
        api.nodes(verify)
        accepted = true
        return api
    } finally {
        if (!accepted) api.clearSession()
    }
}

internal fun ServerContract.AddState.toServerInstance(panel: DetectedPanel): ServerInstance {
    val isKomari = panel is DetectedPanel.Komari
    return ServerInstance(
        name = name.trim(),
        baseUrl = panel.baseUrl,
        username = username.trim().takeIf { isKomari && authType == AuthType.PASSWORD }.orEmpty(),
        password = password.takeIf { isKomari && authType == AuthType.PASSWORD }.orEmpty(),
        requires2fa = isKomari && authType == AuthType.PASSWORD && show2faField,
        authType = if (isKomari) authType else AuthType.GUEST,
        apiKey = apiKey.takeIf { isKomari && authType == AuthType.API_KEY },
        serverType = if (isKomari) ServerType.KOMARI else ServerType.CF_MONITOR
    )
}
