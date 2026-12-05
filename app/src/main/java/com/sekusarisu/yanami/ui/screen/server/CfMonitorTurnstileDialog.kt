package com.sekusarisu.yanami.ui.screen.server

import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.MonitorAdminException
import com.sekusarisu.yanami.data.remote.MonitorTurnstile
import kotlinx.coroutines.delay

@Composable
internal fun CfMonitorTurnstileDialog(
    challenge: MonitorTurnstile.Challenge,
    onResult: (String) -> Unit,
    onFailure: (MonitorAdminException) -> Unit,
    onCancel: () -> Unit
) {
    var ready by remember { mutableStateOf(false) }
    val result by rememberUpdatedState(onResult)
    val failure by rememberUpdatedState(onFailure)
    LaunchedEffect(ready) {
        delay(if (ready) 300_000L else 30_000L)
        failure(MonitorTurnstile.rejected())
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.cf_monitor_verify_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(when (challenge.purpose) {
                    MonitorTurnstile.Purpose.LOGIN -> R.string.cf_monitor_verify_login
                    MonitorTurnstile.Purpose.GLOBAL -> R.string.cf_monitor_verify_dashboard
                }))
                if (!ready) LinearProgressIndicator(Modifier.fillMaxWidth())
                AndroidView(
                    modifier = Modifier.fillMaxWidth().height(152.dp),
                    factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            importantForAutofill = WebView.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            webViewClient = TurnstileWebClient(challenge, { ready = true }, { result(it) }, { failure(it) })
                            loadUrl(challenge.page.toString())
                        }
                    },
                    onReset = null,
                    onRelease = { view ->
                        (view.webViewClient as? TurnstileWebClient)?.close()
                        view.stopLoading()
                        view.destroy()
                    }
                )
            }
        },
        confirmButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) } }
    )
}

private class TurnstileWebClient(
    private val challenge: MonitorTurnstile.Challenge,
    private val onReady: () -> Unit,
    private val onResult: (String) -> Unit,
    private val onFailure: (MonitorAdminException) -> Unit
) : WebViewClient() {
    private val callback = MonitorTurnstile.Callback(challenge)
    private var port: WebMessagePort? = null
    private var closed = false

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (!request.isForMainFrame) return false
        fail()
        return true
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (closed || port != null || !challenge.matches(url) || !challenge.matches(view.url)) return
        // Android posts this port to the main frame at the explicit target origin only.
        val channel = view.createWebMessageChannel()
        port = channel[0]
        channel[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
            override fun onMessage(port: WebMessagePort, message: WebMessage) {
                if (closed || !challenge.matches(view.url)) return
                when (message.data) {
                    "ready" -> {
                        callback.receive(view.url, message.data)
                        onReady()
                    }
                    "failed" -> fail()
                    else -> callback.receive(view.url, message.data)?.let {
                        close()
                        onResult(it)
                    } ?: fail()
                }
            }
        })
        view.postWebMessage(WebMessage("vpstool-turnstile-v1", arrayOf(channel[1])), Uri.parse(challenge.origin.toString()))
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
        if (request.isForMainFrame) {
            val edge = errorResponse.responseHeaders.orEmpty().any { (key, value) ->
                key.equals("cf-mitigated", ignoreCase = true) && value.equals("challenge", ignoreCase = true)
            }
            fail(if (edge) MonitorAdminException(errorResponse.statusCode, MonitorAdminException.Reason.EDGE_CHALLENGE)
                else MonitorTurnstile.rejected(errorResponse.statusCode))
        }
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame) fail()
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        fail()
        return true
    }

    fun close() {
        closed = true
        port?.close()
        port = null
    }

    private fun fail(error: MonitorAdminException = MonitorTurnstile.rejected()) {
        if (closed) return
        close()
        onFailure(error)
    }
}