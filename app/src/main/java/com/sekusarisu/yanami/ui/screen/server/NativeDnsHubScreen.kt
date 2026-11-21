package com.sekusarisu.yanami.ui.screen.server

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.DnsHubAccount
import com.sekusarisu.yanami.data.remote.DnsHubDomain
import com.sekusarisu.yanami.data.remote.DnsHubLine
import com.sekusarisu.yanami.data.remote.DnsHubPage
import com.sekusarisu.yanami.data.remote.DnsHubProvider
import com.sekusarisu.yanami.data.remote.DnsHubRecord
import com.sekusarisu.yanami.data.remote.DnsHubRecordDraft
import com.sekusarisu.yanami.data.remote.MonitorFeatureRequest
import com.sekusarisu.yanami.data.remote.NativeDnsHubApi
import com.sekusarisu.yanami.data.remote.supportsOptimize

private sealed interface DnsDialog {
    data class Account(val account: DnsHubAccount? = null) : DnsDialog
    data object AddDomain : DnsDialog
    data class Record(val record: DnsHubRecord? = null) : DnsDialog
    data class Confirm(val label: Int, val target: String, val action: suspend () -> Unit) : DnsDialog
}

@Composable
internal fun NativeDnsHubScreen(request: MonitorFeatureRequest, onBack: () -> Unit) {
    val api = remember(request) { NativeDnsHubApi(request) }
    val operation = rememberFeatureOperation()
    var accounts by remember(api) { mutableStateOf<List<DnsHubAccount>?>(null) }
    var providers by remember(api) { mutableStateOf(emptyList<DnsHubProvider>()) }
    var account by remember(api) { mutableStateOf<DnsHubAccount?>(null) }
    var domain by remember(api) { mutableStateOf<DnsHubDomain?>(null) }
    var domains by remember(api) { mutableStateOf<DnsHubPage<DnsHubDomain>?>(null) }
    var records by remember(api) { mutableStateOf<DnsHubPage<DnsHubRecord>?>(null) }
    var lines by remember(api) { mutableStateOf<List<DnsHubLine>?>(null) }
    var domainPage by remember(api) { mutableStateOf(1) }
    var recordPage by remember(api) { mutableStateOf(1) }
    var query by remember(api) { mutableStateOf("") }
    var appliedQuery by remember(api) { mutableStateOf("") }
    var dialog by remember(api) { mutableStateOf<DnsDialog?>(null) }
    var optimize by remember(api) { mutableStateOf(false) }
    val selectedAccount = account
    val selectedDomain = domain

    suspend fun loadAccounts() {
        accounts = api.accounts()
        providers = api.providers()
    }

    suspend fun loadDomains(target: DnsHubAccount, page: Int, filter: String) {
        val result = api.domains(target, page, filter)
        if (page > 1 && result.rows.isEmpty()) {
            domains = api.domains(target, page - 1, filter)
            domainPage = page - 1
        } else {
            domains = result
            domainPage = page
        }
        appliedQuery = filter
    }

    suspend fun loadRecords(target: DnsHubAccount, zone: DnsHubDomain, page: Int, refreshLines: Boolean = false) {
        val result = api.records(target, zone, page)
        if (page > 1 && result.rows.isEmpty()) {
            records = api.records(target, zone, page - 1)
            recordPage = page - 1
        } else {
            records = result
            recordPage = page
        }
        if (refreshLines) lines = api.lines(target, zone)
    }

    fun refresh() = operation.submit {
        when {
            selectedAccount == null -> loadAccounts()
            selectedDomain == null -> loadDomains(selectedAccount, domainPage, appliedQuery)
            else -> loadRecords(selectedAccount, selectedDomain, recordPage, refreshLines = true)
        }
    }

    LaunchedEffect(api) { refresh() }
    fun back() {
        when {
            selectedDomain != null -> { domain = null; records = null; lines = null }
            selectedAccount != null -> { account = null; domains = null }
            else -> onBack()
        }
    }

    val busy = operation.busy
    if (optimize) {
        NativeDnsHubOptimizeScreen(request, accounts.orEmpty(), selectedAccount, selectedDomain) {
            optimize = false
            if (selectedAccount != null && selectedDomain != null) {
                records = null
                refresh()
            }
        }
        return
    }
    NativeMonitorFeaturePage(selectedDomain?.name ?: selectedAccount?.name ?: stringResource(R.string.native_dnshub_title),
        operation, ::back, ::refresh) {
        when {
            selectedAccount == null -> {
                item {
                    Button(enabled = !busy && providers.isNotEmpty(), onClick = { dialog = DnsDialog.Account() }) {
                        Text(stringResource(R.string.native_dns_add_account))
                    }
                    TextButton(enabled = !busy, onClick = { optimize = true }) {
                        Text(stringResource(R.string.native_dns_opt_jobs))
                    }
                }
                if (accounts?.isEmpty() == true) item { Text(stringResource(R.string.native_dns_no_accounts)) }
                items(accounts.orEmpty(), key = DnsHubAccount::id) { row ->
                    Column {
                        ListItem(headlineContent = { Text(row.name) },
                            supportingContent = { Text(providers.firstOrNull { it.id == row.provider }?.name ?: row.provider) },
                            modifier = Modifier.clickable(enabled = !busy) {
                                account = row; query = ""; appliedQuery = ""; domainPage = 1; domains = null
                                operation.submit { loadDomains(row, 1, "") }
                            })
                        Row {
                            TextButton(enabled = !busy && providers.any { it.id == row.provider }, onClick = { dialog = DnsDialog.Account(row) }) {
                                Text(stringResource(R.string.monitor_feature_edit))
                            }
                            TextButton(enabled = !busy, onClick = {
                                dialog = DnsDialog.Confirm(R.string.native_dns_remove_account, row.name) {
                                    api.deleteAccount(row.id)
                                    dialog = null
                                    accounts = accounts?.filterNot { it.id == row.id }
                                    loadAccounts()
                                }
                            }) { Text(stringResource(R.string.monitor_feature_remove)) }
                        }
                        HorizontalDivider()
                    }
                }
            }
            selectedDomain == null -> {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        NativeMonitorField(query, { query = it }, stringResource(R.string.native_dns_search_domains))
                        Row {
                            TextButton(enabled = !busy, onClick = {
                                val filter = query.trim()
                                operation.submit { loadDomains(selectedAccount, 1, filter) }
                            }) { Text(stringResource(R.string.monitor_feature_search)) }
                            if (selectedAccount.supportsAddDomain) TextButton(enabled = !busy, onClick = { dialog = DnsDialog.AddDomain }) {
                                Text(stringResource(R.string.native_dns_add_domain))
                            }
                        }
                    }
                }
                if (domains?.rows?.isEmpty() == true) item { Text(stringResource(R.string.native_dns_no_domains)) }
                items(domains?.rows.orEmpty(), key = { "${it.id}/${it.name}" }) { zone ->
                    ListItem(headlineContent = { Text(zone.name) }, modifier = Modifier.clickable(enabled = !busy) {
                        domain = zone; recordPage = 1; records = null; lines = null
                        operation.submit { loadRecords(selectedAccount, zone, 1, refreshLines = true) }
                    })
                }
                domains?.let { page -> item {
                    DnsPaging(domainPage, page.hasNext, busy) { next ->
                        operation.submit { loadDomains(selectedAccount, next, appliedQuery) }
                    }
                } }
            }
            else -> {
                item {
                    Column {
                        Button(enabled = !busy && lines != null, onClick = { dialog = DnsDialog.Record() }) {
                            Text(stringResource(R.string.native_dns_add_record))
                        }
                        if (selectedAccount.supportsOptimize) {
                            TextButton(enabled = !busy, onClick = { optimize = true }) {
                                Text(stringResource(R.string.native_dns_opt_title))
                            }
                        }
                        if (lines == null && !busy && records != null) Text(stringResource(R.string.native_dns_lines_unavailable))
                    }
                }
                if (records?.rows?.isEmpty() == true) item { Text(stringResource(R.string.native_dns_no_records)) }
                items(records?.rows.orEmpty(), key = DnsHubRecord::id) { row ->
                    val draft = row.draft
                    val lineLabel = lines?.firstOrNull { it.id == draft.line }?.name ?: draft.line
                    Column {
                        ListItem(headlineContent = { Text("${draft.name} · ${draft.type}") }, supportingContent = {
                            Column {
                                Text(draft.value)
                                Text(stringResource(R.string.native_dns_record_details, draft.ttl, lineLabel))
                                if (draft.mx.isNotBlank()) Text(stringResource(R.string.native_dns_mx_display, draft.mx))
                                if (draft.remark.isNotBlank()) Text(draft.remark)
                                row.status?.let { Text(stringResource(if (it) R.string.monitor_feature_enabled else R.string.monitor_feature_disabled)) }
                            }
                        })
                        Row {
                            TextButton(enabled = !busy && lines != null, onClick = { dialog = DnsDialog.Record(row) }) {
                                Text(stringResource(R.string.monitor_feature_edit))
                            }
                            row.status?.takeIf { selectedAccount.supportsStatus }?.let { enabled ->
                                val label = if (enabled) R.string.monitor_feature_disable else R.string.monitor_feature_enable
                                TextButton(enabled = !busy, onClick = {
                                    dialog = DnsDialog.Confirm(label, "${draft.name} · ${draft.type}") {
                                        api.setRecordStatus(selectedAccount, selectedDomain, row.id, !enabled)
                                        dialog = null
                                        records = null
                                        loadRecords(selectedAccount, selectedDomain, recordPage)
                                    }
                                }) { Text(stringResource(label)) }
                            }
                            TextButton(enabled = !busy, onClick = {
                                dialog = DnsDialog.Confirm(R.string.native_dns_remove_record, "${draft.name} · ${draft.type}") {
                                    api.deleteRecord(selectedAccount, selectedDomain, row.id)
                                    dialog = null
                                    records = null
                                    loadRecords(selectedAccount, selectedDomain, recordPage)
                                }
                            }) { Text(stringResource(R.string.monitor_feature_remove)) }
                        }
                        HorizontalDivider()
                    }
                }
                records?.let { page -> item {
                    DnsPaging(recordPage, page.hasNext, busy) { next ->
                        operation.submit { loadRecords(selectedAccount, selectedDomain, next) }
                    }
                } }
            }
        }
    }

    val dismiss = { dialog = null }
    when (val active = dialog) {
        is DnsDialog.Account -> DnsAccountEditor(active.account, providers, operation, dismiss) { name, provider, credentials ->
            operation.submit(write = true) {
                api.saveAccount(name, provider, credentials, active.account?.id)
                dismiss()
                loadAccounts()
            }
        }
        DnsDialog.AddDomain -> if (selectedAccount != null) {
            var name by remember { mutableStateOf("") }
            NativeMonitorDialog(stringResource(R.string.native_dns_add_domain), stringResource(R.string.monitor_feature_save), dismiss,
                { operation.submit(write = true) { api.addDomain(selectedAccount, name); dismiss(); loadDomains(selectedAccount, 1, appliedQuery) } },
                enabled = name.isNotBlank(), busy = busy, error = operation.error) {
                NativeMonitorField(name, { name = it }, stringResource(R.string.native_dns_domain))
            }
        }
        is DnsDialog.Record -> if (selectedAccount != null && selectedDomain != null) {
            DnsRecordEditor(selectedAccount, active.record, lines.orEmpty(), operation, dismiss) { draft ->
                operation.submit(write = true) {
                    api.saveRecord(selectedAccount, selectedDomain, draft, active.record)
                    dismiss()
                    records = null
                    loadRecords(selectedAccount, selectedDomain, recordPage)
                }
            }
        }
        is DnsDialog.Confirm -> NativeMonitorDialog(stringResource(active.label), stringResource(R.string.monitor_feature_confirm), dismiss,
            { operation.submit(write = true, block = active.action) }, busy = busy, error = operation.error) { Text(active.target) }
        null -> Unit
    }
}

@Composable
private fun DnsPaging(page: Int, next: Boolean, busy: Boolean, onPage: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(enabled = !busy && page > 1, onClick = { onPage(page - 1) }) { Text(stringResource(R.string.monitor_feature_previous)) }
        Text(stringResource(R.string.monitor_feature_page, page), modifier = Modifier.align(androidx.compose.ui.Alignment.CenterVertically))
        TextButton(enabled = !busy && next, onClick = { onPage(page + 1) }) { Text(stringResource(R.string.monitor_feature_next)) }
    }
}

@Composable
private fun DnsAccountEditor(
    account: DnsHubAccount?, providers: List<DnsHubProvider>, operation: FeatureOperation, onClose: () -> Unit,
    onSave: (String, DnsHubProvider, Map<String, String>) -> Unit
) {
    var name by remember(account) { mutableStateOf(account?.name.orEmpty()) }
    var provider by remember(account, providers) { mutableStateOf(providers.firstOrNull { it.id == account?.provider } ?: providers.firstOrNull()) }
    var credentials by remember(provider) { mutableStateOf(emptyMap<String, String>()) }
    val selected = provider
    NativeMonitorDialog(stringResource(if (account == null) R.string.native_dns_add_account else R.string.native_dns_edit_account),
        stringResource(R.string.monitor_feature_save), onClose, { if (selected != null) onSave(name, selected, credentials) },
        enabled = selected != null && name.isNotBlank() && (account != null || credentials.values.any(String::isNotBlank)),
        busy = operation.busy, error = operation.error) {
        NativeMonitorField(name, { name = it }, stringResource(R.string.monitor_feature_name))
        if (selected != null) {
            if (account == null) NativeMonitorPicker(stringResource(R.string.native_dns_provider), selected.name,
                providers.map { it.id to it.name }) { id -> provider = providers.firstOrNull { it.id == id } }
            else Text(selected.name, style = MaterialTheme.typography.titleSmall)
            selected.fields.forEach { field ->
                NativeMonitorField(credentials[field.id].orEmpty(), { credentials = credentials + (field.id to it) }, field.label,
                    keyboard = if (field.secret) KeyboardType.Password else KeyboardType.Text, placeholder = field.placeholder)
            }
            if (account != null) Text(stringResource(R.string.monitor_feature_keep_secrets))
        }
    }
}

@Composable
private fun DnsRecordEditor(
    account: DnsHubAccount, record: DnsHubRecord?, lines: List<DnsHubLine>, operation: FeatureOperation, onClose: () -> Unit,
    onSave: (DnsHubRecordDraft) -> Unit
) {
    var draft by remember(record, lines) { mutableStateOf(record?.draft ?: DnsHubRecordDraft(line = lines.firstOrNull()?.id ?: "0")) }
    NativeMonitorDialog(stringResource(if (record == null) R.string.native_dns_add_record else R.string.native_dns_edit_record),
        stringResource(R.string.monitor_feature_save), onClose, { onSave(draft) },
        enabled = draft.valid && account.supportsType(draft.type), busy = operation.busy, error = operation.error) {
        NativeMonitorField(draft.name, { draft = draft.copy(name = it) }, stringResource(R.string.native_dns_hostname), placeholder = "@")
        NativeMonitorField(draft.type, { draft = draft.copy(type = it) }, stringResource(R.string.native_dns_type), placeholder = "A / AAAA / CNAME / MX / TXT")
        NativeMonitorField(draft.value, { draft = draft.copy(value = it) }, stringResource(R.string.native_dns_value), multiline = true)
        val choices = (lines + DnsHubLine(draft.line, draft.line)).distinctBy(DnsHubLine::id)
        NativeMonitorPicker(stringResource(R.string.native_dns_line), choices.first { it.id == draft.line }.name,
            choices.map { it.id to it.name }) { draft = draft.copy(line = it) }
        NativeMonitorField(draft.ttl, { draft = draft.copy(ttl = it) }, stringResource(R.string.native_dns_ttl), KeyboardType.Number)
        if (draft.type.trim().equals("MX", true) || draft.mx.isNotBlank()) {
            NativeMonitorField(draft.mx, { draft = draft.copy(mx = it) }, stringResource(R.string.native_dns_mx), KeyboardType.Number)
        }
        NativeMonitorField(draft.remark, { draft = draft.copy(remark = it) }, stringResource(R.string.native_dns_remark))
    }
}

@Composable
internal fun NativeMonitorPicker(label: String, selection: String, items: List<Pair<String, String>>, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        TextButton(onClick = { expanded = true }) { Text(stringResource(R.string.monitor_feature_choice, label, selection)) }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            items.forEach { (value, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { onSelect(value); expanded = false }) }
        }
    }
}
