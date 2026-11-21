package com.sekusarisu.yanami.ui.screen.server

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.koin.koinScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.ui.screen.AdaptiveContentPane
import com.sekusarisu.yanami.ui.screen.rememberAdaptiveLayoutInfo
import com.sekusarisu.yanami.ui.screen.soundClick
import org.koin.core.parameter.parametersOf

/** 添加服务器实例页面（CF-Monitor 公开面板） */
class AddServerScreen(private val editServerId: Long? = null) : Screen {

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val viewModel = koinScreenModel<AddServerViewModel> { parametersOf(editServerId) }
        val state by viewModel.state.collectAsState()
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val isEditMode = editServerId != null

        LaunchedEffect(Unit) {
            viewModel.effect.collect { effect ->
                when (effect) {
                    is ServerContract.Effect.ShowToast -> {
                        Toast.makeText(context, effect.message, Toast.LENGTH_SHORT).show()
                    }
                    is ServerContract.Effect.OpenPublicMonitor -> {
                        Toast.makeText(context, R.string.add_server_saved, Toast.LENGTH_SHORT).show()
                        navigator.replace(effect.screen())
                    }
                    is ServerContract.Effect.NavigateBack -> {
                        navigator.pop()
                    }
                    is ServerContract.Effect.ServerUpdated -> {
                        Toast.makeText(
                                        context,
                                        context.getString(R.string.server_updated),
                                        Toast.LENGTH_SHORT
                                )
                                .show()
                        navigator.pop()
                    }
                    else -> {}
                }
            }
        }

        AddServerContent(
            isEditMode = isEditMode,
            state = state,
            onEvent = viewModel::onEvent,
            onBack = { navigator.pop() }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddServerContent(
    isEditMode: Boolean,
    state: ServerContract.AddState,
    onEvent: (ServerContract.Event) -> Unit,
    onBack: () -> Unit
) {
    val adaptiveInfo = rememberAdaptiveLayoutInfo()
    val canInteract = !state.isLoading && !state.isTesting && !state.isSaving
    Scaffold(
            topBar = {
                TopAppBar(
                        title = {
                            Text(
                                    stringResource(
                                            if (isEditMode) R.string.server_edit
                                            else R.string.server_add
                                    )
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = soundClick { onBack() }) {
                                Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription =
                                                stringResource(R.string.action_back)
                                )
                            }
                        }
                )
            }
    ) { innerPadding ->
        AdaptiveContentPane(
                modifier = Modifier.padding(innerPadding),
                maxWidth = if (adaptiveInfo.isTabletLandscape) 900.dp else 840.dp
        ) {
            Column(
                    modifier =
                            Modifier.fillMaxSize()
                                    .padding(horizontal = 16.dp)
                                    .verticalScroll(rememberScrollState())
            ) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(stringResource(R.string.public_monitor_hint))
                Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                    value = state.name,
                    onValueChange = { onEvent(ServerContract.Event.UpdateName(it)) },
                    label = { Text(stringResource(R.string.add_server_name_label)) },
                    placeholder = { Text(stringResource(R.string.add_server_name_hint)) },
                    leadingIcon = { Icon(Icons.Default.Storage, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
            )

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                    value = state.baseUrl,
                    onValueChange = {
                        onEvent(ServerContract.Event.UpdateBaseUrl(it))
                    },
                    label = { Text(stringResource(R.string.add_server_url_label)) },
                    placeholder = { Text("https://monitor.example.com") },
                    leadingIcon = { Icon(Icons.Default.Link, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions =
                            KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Done
                            )
            )

            Spacer(modifier = Modifier.height(24.dp))

            val testEnabled = canInteract && state.baseUrl.isNotBlank()

            FilledTonalButton(
                    onClick = soundClick { onEvent(ServerContract.Event.TestConnection) },
                    enabled = testEnabled,
                    modifier = Modifier.fillMaxWidth()
            ) {
                if (state.isTesting) {
                    CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                    )
                } else {
                    Icon(Icons.Default.Wifi, contentDescription = null)
                }
                Spacer(modifier = Modifier.padding(horizontal = 8.dp))
                Text(stringResource(R.string.add_server_test_connection))
            }

            state.testResult?.let { result ->
                Spacer(modifier = Modifier.height(12.dp))
                Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors =
                                CardDefaults.cardColors(
                                        containerColor =
                                                MaterialTheme.colorScheme.primaryContainer
                                )
                ) {
                    Text(
                            text = result,
                            modifier = Modifier.padding(16.dp),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            state.testError?.let { error ->
                Spacer(modifier = Modifier.height(12.dp))
                Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors =
                                CardDefaults.cardColors(
                                        containerColor =
                                                MaterialTheme.colorScheme.errorContainer
                                )
                ) {
                    Text(
                            text = error,
                            modifier = Modifier.padding(16.dp),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            val saveEnabled = canInteract && state.name.isNotBlank() && state.baseUrl.isNotBlank()

            Button(
                    onClick = soundClick { onEvent(ServerContract.Event.SaveServer) },
                    enabled = saveEnabled,
                    modifier = Modifier.fillMaxWidth()
            ) {
                if (state.isSaving) {
                    CircularProgressIndicator(
                            modifier = Modifier.height(20.dp),
                            strokeWidth = 2.dp
                    )
                } else {
                    Icon(Icons.Default.Save, contentDescription = null)
                }
                Spacer(modifier = Modifier.padding(horizontal = 8.dp))
                Text(stringResource(R.string.action_save))
            }

                Spacer(modifier = Modifier.height(32.dp))
            }
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(showBackground = true)
@Composable
fun AddServerScreenPreview() {
    MaterialTheme {
        AddServerContent(
            isEditMode = false,
            state = ServerContract.AddState(),
            onEvent = {},
            onBack = {}
        )
    }
}
