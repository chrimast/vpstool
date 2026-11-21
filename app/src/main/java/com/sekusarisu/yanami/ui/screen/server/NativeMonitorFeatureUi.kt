package com.sekusarisu.yanami.ui.screen.server

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.MonitorAdminException
import com.sekusarisu.yanami.ui.screen.AdaptiveContentPane
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class FeatureOperation(private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<Int?>(null)
        private set

    fun submit(write: Boolean = false, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                block()
            } catch (failure: IOException) {
                error = when {
                    failure is MonitorAdminException && failure.status == 401 -> R.string.monitor_feature_unauthorized
                    write -> R.string.monitor_feature_write_error
                    else -> R.string.monitor_feature_load_error
                }
            } catch (_: IllegalArgumentException) {
                error = R.string.monitor_feature_invalid
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun rememberFeatureOperation(): FeatureOperation {
    val scope = rememberCoroutineScope()
    return remember(scope) { FeatureOperation(scope) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NativeMonitorFeaturePage(
    title: String,
    operation: FeatureOperation,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    content: LazyListScope.() -> Unit
) {
    BackHandler { if (!operation.busy) onBack() }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = {
                IconButton(enabled = !operation.busy, onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.monitor_feature_back))
                }
            },
            actions = {
                IconButton(enabled = !operation.busy, onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, stringResource(R.string.monitor_feature_refresh))
                }
            }
        )
    }) { padding ->
        AdaptiveContentPane(Modifier.padding(padding).imePadding()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (operation.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                operation.error?.let { message ->
                    item { Text(stringResource(message), color = MaterialTheme.colorScheme.error) }
                }
                content()
            }
        }
    }
}

@Composable
internal fun NativeMonitorField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    keyboard: KeyboardType = KeyboardType.Text,
    placeholder: String = "",
    multiline: Boolean = false
) {
    OutlinedTextField(
        value, onChange, modifier = Modifier.fillMaxWidth(), label = { Text(label) },
        placeholder = if (placeholder.isBlank()) null else { { Text(placeholder) } },
        keyboardOptions = KeyboardOptions(keyboardType = keyboard), singleLine = !multiline,
        maxLines = if (multiline) 4 else 1,
        visualTransformation = if (keyboard == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None
    )
}

@Composable
internal fun NativeMonitorDialog(
    title: String,
    confirmLabel: String,
    onClose: () -> Unit,
    onConfirm: () -> Unit,
    enabled: Boolean = true,
    busy: Boolean = false,
    error: Int? = null,
    content: @Composable () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                content()
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text(stringResource(R.string.monitor_feature_cancel)) } },
        confirmButton = { TextButton(enabled = enabled && !busy, onClick = onConfirm) { Text(confirmLabel) } }
    )
}

@Composable
internal fun NativeMonitorToggle(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        supportingContent = { Text(stringResource(if (checked) R.string.monitor_feature_enabled else R.string.monitor_feature_disabled)) },
        modifier = Modifier.toggleable(checked, enabled, Role.Switch, onValueChange = onChange),
        trailingContent = { Switch(checked = checked, enabled = enabled, onCheckedChange = null) }
    )
}
