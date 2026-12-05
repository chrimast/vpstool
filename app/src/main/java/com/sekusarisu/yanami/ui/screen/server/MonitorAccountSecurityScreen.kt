package com.sekusarisu.yanami.ui.screen.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.*
import java.io.IOException
import kotlinx.coroutines.launch

private enum class AccountForm(val label: Int, val summary: Int) {
    Credentials(R.string.monitor_account_edit_credentials, R.string.monitor_account_credentials_note),
    Private(R.string.monitor_account_make_private, R.string.monitor_account_private_note),
    Sessions(R.string.monitor_account_revoke_sessions, R.string.monitor_account_sessions_note)
}

@Composable
internal fun MonitorAccountSecurityScreen(
    api: MonitorAdminApi,
    signedInUsername: String,
    onBack: () -> Unit,
    verifyTurnstile: (suspend (MonitorTurnstile.Challenge) -> String)?,
    onSignedOut: (Int) -> Unit
) {
    var account by remember(api) { mutableStateOf<MonitorAccountStatus?>(null) }
    var form by remember(api) { mutableStateOf<AccountForm?>(null) }
    var busy by remember(api) { mutableStateOf(true) }
    var reload by remember(api) { mutableIntStateOf(0) }
    var error by remember(api) { mutableStateOf<IOException?>(null) }
    var notice by remember(api) { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(api, reload) {
        busy = true
        try {
            account = api.accountStatus()
        } catch (e: IOException) {
            error = e
            account = null
        } finally {
            busy = false
        }
    }

    MonitorOperationLayout(R.string.monitor_account_title, busy, {
        if (form != null) {
            form = null
            error = null
        } else onBack()
    }) { padding ->
        Column(
            Modifier.imePadding().verticalScroll(rememberScrollState()).padding(padding),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val current = account
            val currentForm = form
            if (current != null && currentForm == null) {
                val accountName = current.username ?: signedInUsername
                Text(stringResource(R.string.monitor_account_username_status, accountName))
                Text(stringResource(if (current.passwordConfigured) R.string.monitor_account_password_set else R.string.monitor_account_password_unset))
                Text(stringResource(if (current.publicDashboard) R.string.monitor_account_dashboard_public else R.string.monitor_account_dashboard_private))
                Text(stringResource(when (current.turnstile) {
                    MonitorTurnstileMode.OFF -> R.string.monitor_account_turnstile_off
                    MonitorTurnstileMode.LOGIN -> R.string.monitor_account_turnstile_login
                    MonitorTurnstileMode.GLOBAL -> R.string.monitor_account_turnstile_global
                }))
                if (current.turnstile != MonitorTurnstileMode.OFF && verifyTurnstile == null) {
                    Text(stringResource(R.string.monitor_account_turnstile_read_only))
                } else if (error !is MonitorAccountStaleException) {
                    Button(enabled = !busy && api.signedIn, onClick = {
                        error = null
                        notice = null
                        form = AccountForm.Credentials
                    }) { Text(stringResource(AccountForm.Credentials.label)) }
                    if (current.passwordConfigured) {
                        if (current.publicDashboard) {
                            OutlinedButton(enabled = !busy && api.signedIn, onClick = {
                                error = null
                                notice = null
                                form = AccountForm.Private
                            }) { Text(stringResource(AccountForm.Private.label)) }
                        }
                        OutlinedButton(enabled = !busy && api.signedIn, onClick = {
                            error = null
                            notice = null
                            form = AccountForm.Sessions
                        }) { Text(stringResource(AccountForm.Sessions.label)) }
                    }
                }
            } else if (current != null && currentForm != null) {
                key(currentForm) {
                    AccountSecurityForm(currentForm, current, current.username ?: signedInUsername, busy,
                        onCancel = { form = null; error = null },
                        onSubmit = { login, password, change ->
                            busy = true
                            error = null
                            scope.launch {
                                try {
                                    api.changeAccountSecurity(current, login, password, change, verifyTurnstile)
                                    form = null
                                    when (change) {
                                        MonitorAccountChange.MakePrivate -> {
                                            account = current.copy(publicDashboard = false)
                                            notice = R.string.monitor_account_private_saved
                                        }
                                        MonitorAccountChange.RotateSessions -> onSignedOut(R.string.monitor_account_sessions_saved)
                                        is MonitorAccountChange.Credentials -> onSignedOut(R.string.monitor_account_credentials_saved)
                                    }
                                } catch (e: IOException) {
                                    when {
                                        !api.signedIn -> onSignedOut(R.string.monitor_account_change_unconfirmed)
                                        e is MonitorAccountStaleException -> { form = null; error = e }
                                        change == MonitorAccountChange.MakePrivate && e !is MonitorAccountReauthException -> {
                                            form = null
                                            account = null
                                            error = e
                                        }
                                        else -> error = e
                                    }
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    )
                }
            }
            notice?.let { Text(stringResource(it)) }
            error?.let {
                when (it) {
                    is MonitorAccountReauthException -> {
                        val cause = it.cause as IOException
                        if ((cause as? MonitorAdminException)?.reason == MonitorAdminException.Reason.TURNSTILE) {
                            Text(stringResource(R.string.monitor_account_turnstile_failed), color = MaterialTheme.colorScheme.error)
                        } else {
                            AdminError(cause, signingIn = true)
                        }
                    }
                    is MonitorAccountStaleException -> Text(stringResource(R.string.monitor_account_stale), color = MaterialTheme.colorScheme.error)
                    else -> AdminError(it)
                }
            }
            if (!busy && api.signedIn && (account == null || error is MonitorAccountStaleException)) {
                TextButton(onClick = { error = null; reload++ }) { Text(stringResource(R.string.monitor_ops_retry)) }
            }
        }
    }
}

@Composable
private fun AccountSecurityForm(
    form: AccountForm,
    current: MonitorAccountStatus,
    login: String,
    busy: Boolean,
    onCancel: () -> Unit,
    onSubmit: (String, String, MonitorAccountChange) -> Unit
) {
    var name by remember { mutableStateOf(login) }
    var password by remember { mutableStateOf("") }
    var nextPassword by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    val targetName = name.trim()
    val mismatch = confirmation.isNotEmpty() && confirmation != nextPassword
    val credentialsValid = targetName.isNotBlank() &&
        (nextPassword.isNotBlank() || (current.passwordConfigured && nextPassword.isEmpty() && targetName != login)) &&
        nextPassword == confirmation

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(form.summary))
        if (form == AccountForm.Credentials) {
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), enabled = !busy, singleLine = true,
                label = { Text(stringResource(R.string.monitor_account_new_username)) })
            AccountPasswordField(nextPassword, { nextPassword = it }, R.string.monitor_account_new_password, !busy)
            AccountPasswordField(confirmation, { confirmation = it }, R.string.monitor_account_confirm_password, !busy, mismatch)
        }
        AccountPasswordField(password, { password = it }, R.string.monitor_account_current_password, !busy)
        Button(enabled = !busy && password.isNotEmpty() && (form != AccountForm.Credentials || credentialsValid),
            onClick = {
                val change = when (form) {
                    AccountForm.Credentials -> MonitorAccountChange.Credentials(targetName, nextPassword)
                    AccountForm.Private -> MonitorAccountChange.MakePrivate
                    AccountForm.Sessions -> MonitorAccountChange.RotateSessions
                }
                val currentPassword = password
                password = ""
                nextPassword = ""
                confirmation = ""
                onSubmit(login, currentPassword, change)
            }) { Text(stringResource(form.label)) }
        TextButton(enabled = !busy, onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
    }
}

@Composable
private fun AccountPasswordField(value: String, onChange: (String) -> Unit, label: Int, enabled: Boolean, invalid: Boolean = false) {
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), enabled = enabled, singleLine = true, isError = invalid,
        label = { Text(stringResource(label)) },
        supportingText = if (invalid) ({ Text(stringResource(R.string.monitor_account_password_mismatch)) }) else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = PasswordVisualTransformation())
}
