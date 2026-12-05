package com.sekusarisu.yanami.ui.screen.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.DnsHubAccount
import com.sekusarisu.yanami.data.remote.DnsHubDomain
import com.sekusarisu.yanami.data.remote.DnsHubOptimizeInput
import com.sekusarisu.yanami.data.remote.DnsHubOptimizeJob
import com.sekusarisu.yanami.data.remote.DnsHubOptimizeResult
import com.sekusarisu.yanami.data.remote.MonitorFeatureRequest
import com.sekusarisu.yanami.data.remote.NativeDnsHubOptimizeApi
import com.sekusarisu.yanami.data.remote.dnsHubCdnChoices
import com.sekusarisu.yanami.data.remote.dnsHubIpChoices
import com.sekusarisu.yanami.data.remote.supportsOptimize

private data class OptimizeConfirmation(
    val title: Int,
    val target: String,
    val warning: Int,
    val intervalHours: Int? = null,
    val action: suspend () -> Unit
)

@Composable
internal fun NativeDnsHubOptimizeScreen(
    request: MonitorFeatureRequest,
    accounts: List<DnsHubAccount>,
    account: DnsHubAccount?,
    zone: DnsHubDomain?,
    onBack: () -> Unit
) {
    val api = remember(request) { NativeDnsHubOptimizeApi(request) }
    val operation = rememberFeatureOperation()
    var input by remember { mutableStateOf(DnsHubOptimizeInput()) }
    var preview by remember { mutableStateOf<Map<String, List<String>>?>(null) }
    var jobs by remember { mutableStateOf<List<DnsHubOptimizeJob>?>(null) }
    var result by remember { mutableStateOf<DnsHubOptimizeResult?>(null) }
    var saved by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var existing by remember { mutableStateOf<DnsHubOptimizeJob?>(null) }
    var confirm by remember { mutableStateOf<OptimizeConfirmation?>(null) }
    val busy = operation.busy
    val manual = account != null && zone != null

    suspend fun loadJobs() {
        jobs = null
        jobs = api.jobs()
    }

    fun refresh() = operation.submit {
        if (manual) {
            preview = null
            preview = api.preview(input.cdnType, input.ipType)
        } else loadJobs()
    }

    fun changeInput(next: DnsHubOptimizeInput) {
        if (input.cdnType != next.cdnType || input.ipType != next.ipType) preview = null
        input = next
        result = null
        saved = false
    }

    LaunchedEffect(api) { if (!manual) refresh() }
    NativeMonitorFeaturePage(
        stringResource(if (manual) R.string.native_dns_opt_title else R.string.native_dns_opt_jobs),
        operation, onBack, ::refresh
    ) {
        result?.let { counts -> item { Text(optimizeCounts(counts)) } }
        if (saved) item { Text(stringResource(R.string.native_dns_opt_saved)) }
        if (account != null && zone != null) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${account.name} · ${zone.name}", style = MaterialTheme.typography.titleMedium)
                    OptimizeSources(input, busy, onChange = ::changeInput)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !busy, onClick = ::refresh) { Text(stringResource(R.string.native_dns_opt_preview)) }
                        TextButton(enabled = !busy && input.valid && preview?.isNotEmpty() == true, onClick = {
                            val requested = input
                            confirm = OptimizeConfirmation(R.string.native_dns_opt_apply, optimizeTarget(account, zone, requested),
                                R.string.native_dns_opt_apply_warning) {
                                preview = null
                                result = api.apply(account, zone, requested)
                            }
                        }) { Text(stringResource(R.string.native_dns_opt_apply)) }
                        TextButton(enabled = !busy && input.valid, onClick = { existing = null; editing = true }) {
                            Text(stringResource(R.string.native_dns_opt_create))
                        }
                    }
                }
            }
            if (preview?.isEmpty() == true) item { Text(stringResource(R.string.native_dns_opt_no_ips)) }
            preview?.forEach { (group, ips) ->
                item {
                    Column {
                        Text(group, style = MaterialTheme.typography.titleSmall)
                        ips.forEach { Text(it) }
                    }
                }
            }
            item { OptimizeRecordFields(input, busy, ::changeInput) }
        } else {
            item { Text(stringResource(R.string.native_dns_opt_jobs_hint)) }
            if (jobs?.isEmpty() == true) item { Text(stringResource(R.string.native_dns_opt_no_jobs)) }
            items(jobs.orEmpty(), key = DnsHubOptimizeJob::id) { job ->
                val owner = accounts.firstOrNull { it.id == job.accountId }
                val canWriteDns = owner?.supportsOptimize == true && job.input.valid
                val target = optimizeTarget(owner, job.domain, job.input)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(target, style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.native_dns_opt_interval_display, job.intervalHours))
                    Text(stringResource(if (job.enabled) R.string.monitor_feature_enabled else R.string.monitor_feature_disabled))
                    if (owner == null) Text(stringResource(R.string.native_dns_opt_missing_account))
                    if (job.lastRunAt.isNotBlank()) Text(stringResource(R.string.native_dns_opt_last_run, job.lastRunAt))
                    val counts = job.lastCounts
                    Text(when {
                        counts != null -> optimizeCounts(counts)
                        job.lastFailed -> stringResource(R.string.native_dns_opt_run_failed)
                        job.lastRunAt.isBlank() -> stringResource(R.string.native_dns_opt_never_run)
                        else -> stringResource(R.string.native_dns_opt_unknown_result)
                    })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(enabled = !busy && owner?.supportsOptimize == true, onClick = { existing = job; editing = true }) {
                            Text(stringResource(R.string.monitor_feature_edit))
                        }
                        TextButton(enabled = !busy && canWriteDns, onClick = {
                            confirm = OptimizeConfirmation(R.string.native_dns_opt_run, target, R.string.native_dns_opt_apply_warning) {
                                jobs = null
                                result = api.runJob(job.id)
                                loadJobs()
                            }
                        }) { Text(stringResource(R.string.native_dns_opt_run)) }
                        val toggle = if (job.enabled) R.string.monitor_feature_disable else R.string.monitor_feature_enable
                        TextButton(enabled = !busy && (job.enabled || canWriteDns), onClick = {
                            confirm = OptimizeConfirmation(toggle, target,
                                if (job.enabled) R.string.native_dns_opt_pause_warning else R.string.native_dns_opt_schedule_warning) {
                                jobs = null
                                api.setEnabled(job.id, !job.enabled)
                                loadJobs()
                            }
                        }) { Text(stringResource(toggle)) }
                        TextButton(enabled = !busy, onClick = {
                            confirm = OptimizeConfirmation(R.string.native_dns_opt_delete, target, R.string.native_dns_opt_delete_warning) {
                                jobs = null
                                api.deleteJob(job.id)
                                loadJobs()
                            }
                        }) { Text(stringResource(R.string.monitor_feature_remove)) }
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    if (editing) {
        val job = existing
        val owner = if (job == null) account else accounts.firstOrNull { it.id == job.accountId }
        val domain = job?.domain ?: zone
        if (owner != null && domain != null) {
            OptimizeJobEditor(job, job?.input ?: input, owner, domain, onClose = { editing = false }) { settings, interval, enabled ->
                editing = false
                confirm = OptimizeConfirmation(
                    if (job == null) R.string.native_dns_opt_create else R.string.native_dns_opt_edit,
                    optimizeTarget(owner, domain, settings),
                    if (enabled) R.string.native_dns_opt_schedule_warning else R.string.native_dns_opt_disabled_warning,
                    intervalHours = interval
                ) {
                    if (!manual) jobs = null
                    api.saveJob(owner, domain, settings, interval, enabled, job)
                    saved = true
                    if (!manual) loadJobs()
                }
            }
        }
    }

    confirm?.let { pending ->
        NativeMonitorDialog(stringResource(pending.title), stringResource(R.string.monitor_feature_confirm),
            onClose = { confirm = null }, onConfirm = {
                operation.submit(write = true) {
                    confirm = null
                    result = null
                    saved = false
                    pending.action()
                }
            }, busy = busy) {
            Text(pending.target)
            pending.intervalHours?.let { Text(stringResource(R.string.native_dns_opt_interval_display, it)) }
            Text(stringResource(pending.warning))
        }
    }
}

@Composable
private fun OptimizeJobEditor(
    job: DnsHubOptimizeJob?, initial: DnsHubOptimizeInput, account: DnsHubAccount, domain: DnsHubDomain,
    onClose: () -> Unit, onSave: (DnsHubOptimizeInput, Int, Boolean) -> Unit
) {
    var draft by remember { mutableStateOf(initial) }
    var hours by remember { mutableStateOf(job?.intervalHours?.toString() ?: "6") }
    var enabled by remember { mutableStateOf(job?.enabled ?: false) }
    val interval = hours.trim().toIntOrNull()
    NativeMonitorDialog(
        stringResource(if (job == null) R.string.native_dns_opt_create else R.string.native_dns_opt_edit),
        stringResource(R.string.native_dns_opt_review), onClose,
        { if (interval != null) onSave(draft, interval, enabled) }, enabled = draft.valid && interval in 1..168
    ) {
        Text("${account.name} · ${domain.name}")
        OptimizeRecordFields(draft, false) { draft = it }
        OptimizeSources(draft, false, ipv6Locked = job?.input?.ipType == "v6") { draft = it }
        NativeMonitorField(hours, { hours = it }, stringResource(R.string.native_dns_opt_interval), KeyboardType.Number)
        NativeMonitorToggle(stringResource(R.string.native_dns_opt_auto), enabled) { enabled = it }
    }
}

@Composable
private fun OptimizeRecordFields(input: DnsHubOptimizeInput, busy: Boolean, onChange: (DnsHubOptimizeInput) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NativeMonitorField(input.name, { if (!busy) onChange(input.copy(name = it)) }, stringResource(R.string.native_dns_hostname))
        NativeMonitorField(input.recordNum, { if (!busy) onChange(input.copy(recordNum = it)) },
            stringResource(R.string.native_dns_opt_record_count), KeyboardType.Number)
        NativeMonitorField(input.ttl, { if (!busy) onChange(input.copy(ttl = it)) },
            stringResource(R.string.native_dns_ttl), KeyboardType.Number)
    }
}

@Composable
private fun OptimizeSources(
    input: DnsHubOptimizeInput, busy: Boolean, ipv6Locked: Boolean = false, onChange: (DnsHubOptimizeInput) -> Unit
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val cdn = dnsHubCdnChoices.toMap()[input.cdnType] ?: input.cdnType
        val ip = dnsHubIpChoices.toMap()[input.ipType] ?: input.ipType
        if (busy) Text(cdn)
        else NativeMonitorPicker(stringResource(R.string.native_dns_opt_cdn), cdn, dnsHubCdnChoices) {
            onChange(input.copy(cdnType = it))
        }
        if (ipv6Locked || busy) Text(ip)
        else NativeMonitorPicker(stringResource(R.string.native_dns_opt_family), ip, dnsHubIpChoices) {
            onChange(input.copy(ipType = it))
        }
    }
    if (ipv6Locked) Text(stringResource(R.string.native_dns_opt_ipv6_locked))
}

private fun optimizeTarget(account: DnsHubAccount?, domain: DnsHubDomain, input: DnsHubOptimizeInput): String {
    val host = input.name.trim().let { if (it == "@") domain.name else "$it.${domain.name}" }
    val cdn = dnsHubCdnChoices.toMap()[input.cdnType] ?: input.cdnType
    val ip = dnsHubIpChoices.toMap()[input.ipType] ?: input.ipType
    return listOfNotNull(account?.name, host, cdn, ip).joinToString(" · ")
}

@Composable
private fun optimizeCounts(result: DnsHubOptimizeResult) =
    stringResource(R.string.native_dns_opt_counts, result.added, result.changed, result.deleted)
