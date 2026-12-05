package com.sekusarisu.yanami.ui.screen.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.sekusarisu.yanami.R

internal enum class CfMonitorLoginMethod(val label: Int) {
    AppPassword(R.string.cf_monitor_app_password),
    Account(R.string.cf_monitor_account)
}

private val appPasswordFormat = Regex("[0-9a-f]{64}")

@Composable
internal fun CfMonitorLoginDialog(
    busy: Boolean,
    error: Int?,
    accountOnly: Boolean = false,
    initialUsername: String = "",
    initialSecret: String = "",
    onDismiss: () -> Unit,
    onSubmit: (CfMonitorLoginMethod, String, String) -> Unit
) {
    var method by remember(accountOnly, initialUsername, initialSecret) {
        mutableStateOf(when {
            accountOnly || initialUsername.isNotBlank() -> CfMonitorLoginMethod.Account
            initialSecret.isNotBlank() -> CfMonitorLoginMethod.AppPassword
            else -> CfMonitorLoginMethod.AppPassword
        })
    }
    var username by remember(initialUsername) { mutableStateOf(initialUsername) }
    var secret by remember(method, initialSecret) { mutableStateOf(initialSecret) }
    val account = method == CfMonitorLoginMethod.Account
    val invalidAppPassword = !account && secret.isNotEmpty() && !appPasswordFormat.matches(secret.trim())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (accountOnly) R.string.cf_monitor_admin_sign_in else R.string.cf_monitor_sign_in)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!accountOnly) Column(Modifier.selectableGroup()) {
                    CfMonitorLoginMethod.entries.forEach { option ->
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                selected = option == method,
                                enabled = !busy,
                                role = Role.RadioButton,
                                onClick = { method = option }
                            ),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = option == method, onClick = null, enabled = !busy)
                            Text(stringResource(option.label))
                        }
                    }
                }
                if (account) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.cf_monitor_username)) },
                        singleLine = true
                    )
                }
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(if (account) R.string.auth_type_password else R.string.cf_monitor_app_password)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    isError = invalidAppPassword,
                    supportingText = if (invalidAppPassword) {
                        { Text(stringResource(R.string.cf_monitor_app_password_format)) }
                    } else null
                )
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (error != null) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && if (account) username.isNotBlank() && secret.isNotEmpty()
                    else appPasswordFormat.matches(secret.trim()),
                onClick = {
                    onSubmit(method, username.trim(), if (account) secret else secret.trim())
                    secret = ""
                }
            ) { Text(stringResource(R.string.cf_monitor_sign_in)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}
