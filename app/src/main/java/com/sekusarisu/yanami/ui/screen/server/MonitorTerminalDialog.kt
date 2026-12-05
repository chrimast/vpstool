package com.sekusarisu.yanami.ui.screen.server

import android.content.Context
import android.graphics.Canvas
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.MonitorTerminal
import com.sekusarisu.yanami.data.remote.CfMonitorApi
import com.sekusarisu.yanami.data.remote.MonitorTerminal.Status
import com.sekusarisu.yanami.ui.screen.terminal.SpecialKeysToolbar
import com.sekusarisu.yanami.ui.screen.terminal.TerminalInputCapture
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalRenderer
import java.io.IOException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

@Composable
internal fun MonitorTerminalDialog(
    nodeName: String,
    prepare: suspend () -> CfMonitorApi.TerminalAccess,
    onDismiss: () -> Unit,
    onCleanupFailure: () -> Unit
) {
    var started by remember { mutableStateOf(false) }
    if (!started) {
        AlertDialog(onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.monitor_terminal_confirm, nodeName)) },
            text = { Text(stringResource(R.string.monitor_terminal_intro)) },
            confirmButton = { TextButton(onClick = { started = true }) { Text(stringResource(R.string.monitor_terminal_connect)) } },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.monitor_terminal_close)) } })
        return
    }

    var status by remember { mutableStateOf(Status.Waiting) }
    var disconnected by remember { mutableStateOf(false) }
    var cleaned by remember { mutableStateOf(false) }
    var cleanupFailed by remember { mutableStateOf(false) }
    var pane by remember { mutableStateOf<TerminalPane?>(null) }
    var ctrl by remember { mutableStateOf(false) }
    var alt by remember { mutableStateOf(false) }
    var fn by remember { mutableStateOf(false) }
    var socket by remember { mutableStateOf<WebSocket?>(null) }
    var pendingPaste by remember { mutableStateOf<String?>(null) }
    val sessionController = remember { TerminalSessionController() }
    val cleanupFailure by rememberUpdatedState(onCleanupFailure)
    val protocol = remember {
        MonitorTerminal.Protocol(send = { socket?.send(it) == true }, output = { pane?.append(it) })
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, sessionController) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                disconnected = true
                sessionController.cancel()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            sessionController.cancel()
        }
    }
    LaunchedEffect(disconnected) {
        if (disconnected) {
            if (status != Status.Error) status = Status.Ended
            return@LaunchedEffect
        }
        val frames = Channel<String>(64)
        var restore: (suspend (Boolean) -> Unit)? = null
        try {
            sessionController.job = currentCoroutineContext()[Job]
            val access = prepare()
            access.checkCanEnable()
            if (!access.terminalEnabled) {
                // An unsuccessful response can arrive after the server changed the flag.
                restore = access.setEnabled
                access.setEnabled(true)
            }
            currentCoroutineContext().ensureActive()
            val connection = access.connect(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.length > MonitorTerminal.MAX_FRAME || frames.trySend(text).isFailure) {
                        frames.close(IOException())
                        webSocket.cancel()
                    }
                }
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    frames.close(IOException())
                    webSocket.cancel()
                }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    frames.close()
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    frames.close(IOException())
                }
            })
            socket = connection.socket
            val expiresIn = MonitorTerminal.sessionTimeMillis(connection.expiresAtMillis, System.currentTimeMillis())
            val completed = withTimeoutOrNull(expiresIn) {
                for (frame in frames) {
                    protocol.receive(frame)
                    status = protocol.status
                    if (status == Status.Ended || status == Status.Error) break
                }
                true
            }
            if (completed == null) status = Status.Expired
            else if (status != Status.Error) status = Status.Ended
        } catch (_: IOException) {
            status = Status.Error
        } finally {
            sessionController.job = null
            val activeSocket = socket
            socket = null
            if (activeSocket != null && !activeSocket.close(1000, null)) activeSocket.cancel()
            frames.cancel()
            if (restore != null) withContext(NonCancellable) {
                try {
                    restore(false)
                } catch (_: IOException) {
                    cleanupFailed = true
                    cleanupFailure()
                }
            }
            cleaned = true
        }
    }

    fun send(bytes: ByteArray) {
        if (status != Status.Ready || disconnected) return
        protocol.input(cfTerminalInput(bytes, ctrl, alt))
        ctrl = false
        alt = false
        if (protocol.status == Status.Error) {
            status = Status.Error
            disconnected = true
        }
    }
    val canInput = status == Status.Ready && !disconnected
    Dialog(onDismissRequest = { if (cleaned) onDismiss() else disconnected = true },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE) }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text(nodeName, style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(when (status) {
                            Status.Waiting -> R.string.monitor_terminal_waiting
                            Status.Opening -> R.string.monitor_terminal_opening
                            Status.Ready -> R.string.monitor_terminal_ready
                            Status.Ended -> R.string.monitor_terminal_ended
                            Status.Error -> R.string.monitor_terminal_failed
                            Status.Expired -> R.string.monitor_terminal_expired
                        }))
                        if (cleanupFailed) Text(stringResource(R.string.monitor_terminal_cleanup_failed),
                            color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(enabled = cleaned || !disconnected,
                        onClick = { if (cleaned) onDismiss() else disconnected = true }) {
                        Text(stringResource(if (cleaned) R.string.monitor_terminal_close else R.string.monitor_terminal_disconnect))
                    }
                }
                Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black)) {
                    AndroidView(modifier = Modifier.matchParentSize(), factory = { context ->
                        TerminalPane(context, protocol::resize).also { pane = it }
                    })
                    if (canInput) {
                        AndroidView(
                            modifier = Modifier.matchParentSize(),
                            factory = { context -> TerminalInputCapture(context).apply { requestFocus() } },
                            update = { capture ->
                                capture.onInput = { bytes ->
                                    val text = bytes.decodeToString()
                                    if ('\n' in text || '\r' in text) pendingPaste = text
                                    else send(bytes)
                                }
                                capture.isCursorAppMode = { pane?.cursorAppMode == true }
                            }
                        )
                    }
                }
                if (canInput) {
                    HorizontalDivider(color = Color.DarkGray, thickness = 0.5.dp)
                    SpecialKeysToolbar(
                        ctrlActive = ctrl,
                        altActive = alt,
                        fnMode = fn,
                        onKey = ::send,
                        onToggleCtrl = { ctrl = !ctrl; alt = false },
                        onToggleAlt = { alt = !alt; ctrl = false },
                        onToggleFn = { fn = !fn },
                        isCursorAppMode = { pane?.cursorAppMode == true },
                        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer)
                    )
                }
            }
        }
    }
    pendingPaste?.let { text ->
        AlertDialog(
            onDismissRequest = { pendingPaste = null },
            title = { Text(stringResource(R.string.monitor_terminal_paste_title)) },
            text = { Text(stringResource(R.string.monitor_terminal_paste_message)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingPaste = null
                    send(text.toByteArray())
                }) { Text(stringResource(R.string.action_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingPaste = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

private class TerminalSessionController {
    var job: Job? = null

    fun cancel() {
        job?.cancel()
    }
}

internal fun cfTerminalInput(bytes: ByteArray, ctrl: Boolean, alt: Boolean): String = when {
    ctrl && bytes.size == 1 -> (bytes[0].toInt() and 0x1f).toChar().toString()
    alt -> "\u001b" + bytes.decodeToString()
    else -> bytes.decodeToString()
}

private class TerminalPane(context: Context, private val resized: (Int, Int) -> Unit) : View(context) {
    private val renderer = TerminalRenderer(
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics).toInt().coerceAtLeast(1),
        Typeface.MONOSPACE
    )
    private val emulator = TerminalEmulator(object : TerminalOutput() {
        // Remote terminal escapes cannot access the local clipboard or send bytes automatically.
        override fun write(data: ByteArray, offset: Int, count: Int) = Unit
        override fun titleChanged(oldTitle: String?, newTitle: String?) = Unit
        override fun onCopyTextToClipboard(text: String?) = Unit
        override fun onPasteTextFromClipboard() = Unit
        override fun onBell() = Unit
        override fun onColorsChanged() = Unit
    }, 80, 24, renderer.fontWidth.toInt(), renderer.fontLineSpacing, 500, QuietTerminalClient)

    fun append(text: String) {
        val bytes = text.encodeToByteArray()
        emulator.append(bytes, bytes.size)
        invalidate()
    }

    val cursorAppMode: Boolean get() = emulator.isCursorKeysApplicationMode

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val cols = (w / renderer.fontWidth).toInt().coerceIn(2, 512)
        val rows = (h / renderer.fontLineSpacing).coerceIn(2, 512)
        emulator.resize(cols, rows, renderer.fontWidth.toInt(), renderer.fontLineSpacing)
        resized(cols, rows)
    }

    override fun onDraw(canvas: Canvas) {
        renderer.render(emulator, canvas, 0, -1, -1, -1, -1)
    }
}

// The default Termux logger can include remote terminal data in Android logs.
private object QuietTerminalClient : TerminalSessionClient {
    override fun onTextChanged(changedSession: TerminalSession) = Unit
    override fun onTitleChanged(changedSession: TerminalSession) = Unit
    override fun onSessionFinished(finishedSession: TerminalSession) = Unit
    override fun onCopyTextToClipboard(session: TerminalSession, text: String?) = Unit
    override fun onPasteTextFromClipboard(session: TerminalSession?) = Unit
    override fun onBell(session: TerminalSession) = Unit
    override fun onColorsChanged(session: TerminalSession) = Unit
    override fun onTerminalCursorStateChange(state: Boolean) = Unit
    override fun setTerminalShellPid(session: TerminalSession, pid: Int) = Unit
    override fun getTerminalCursorStyle(): Int? = null
    override fun logError(tag: String?, message: String?) = Unit
    override fun logWarn(tag: String?, message: String?) = Unit
    override fun logInfo(tag: String?, message: String?) = Unit
    override fun logDebug(tag: String?, message: String?) = Unit
    override fun logVerbose(tag: String?, message: String?) = Unit
    override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) = Unit
    override fun logStackTrace(tag: String?, e: Exception?) = Unit
}
