package com.sekusarisu.yanami.ui.screen.client

import com.sekusarisu.yanami.data.remote.MonitorAdminApi
import com.sekusarisu.yanami.data.remote.MonitorClient
import com.sekusarisu.yanami.data.remote.MonitorServerConfig
import com.sekusarisu.yanami.domain.model.ManagedClient
import com.sekusarisu.yanami.domain.model.ManagedClientDraft
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

internal val cfBillingCycles = listOf("month", "quarter", "half_year", "year", "two_years", "three_years", "four_years", "five_years")
internal val cfTrafficTypes = listOf("total", "ul", "dl", "max")

internal fun MonitorClient.toManagedClient(): ManagedClient {
    val draft = toClientDraft()
    return ManagedClient(
        uuid = id, token = "", name = name.ifBlank { id }, group = group,
        cpuName = displayFields.text("cpu_info"), virtualization = "",
        arch = displayFields.text("arch"), cpuCores = displayFields.text("cpu_cores").toIntOrNull() ?: 0,
        os = displayFields.text("os"), kernelVersion = displayFields.text("kernel_version"),
        gpuName = displayFields.text("gpu_info"), version = displayFields.text("agent_version"),
        ipv4 = displayFields.text("ip_v4").takeUnless { it == "0" }.orEmpty(),
        ipv6 = displayFields.text("ip_v6").takeUnless { it == "0" }.orEmpty(),
        region = displayFields.text("region"), remark = draft.remark, publicRemark = "",
        memTotal = displayFields.text("ram_total").toLongOrNull() ?: 0,
        swapTotal = displayFields.text("swap_total").toLongOrNull() ?: 0,
        diskTotal = displayFields.text("disk_total").toLongOrNull() ?: 0,
        weight = displayFields.text("sort_order").toIntOrNull() ?: 0,
        price = draft.price.toDoubleOrNull() ?: 0.0, billingCycle = 0,
        autoRenewal = draft.autoRenewal, currency = draft.currency, expiredAt = draft.expiredAt,
        tags = draft.tags, hidden = hidden, trafficLimit = draft.trafficLimit.toLongOrNull() ?: 0,
        trafficLimitType = draft.trafficLimitType, createdAt = "", updatedAt = ""
    )
}

internal fun MonitorClient.toClientDraft(): ManagedClientDraft = ManagedClientDraft(
    name = name, group = group, tags = cfSettings.text("tags"), remark = cfSettings.text("note"),
    price = cfSettings.text("price"), billingCycle = cfSettings.text("billing_cycle"),
    autoRenewal = cfSettings.text("auto_renewal") in listOf("1", "true"), currency = cfSettings.text("currency"),
    expiredAt = cfSettings.text("expire_date"), hidden = hidden, trafficLimit = cfSettings.text("traffic_limit"),
    trafficLimitType = cfSettings.text("traffic_calc_type")
)

internal suspend fun MonitorAdminApi.editManagedClient(
    client: MonitorClient,
    draft: ManagedClientDraft
) {
    val original = client.toClientDraft()
    val config = MonitorServerConfig.from(client).copy(
        name = draft.name, group = draft.group, tags = draft.tags, note = draft.remark,
        hidden = draft.hidden
    )
    if (draft.price != original.price && draft.price.isNotBlank()) {
        val price = draft.price.trim().toDoubleOrNull()
        require(price != null && price.isFinite() && (price >= 0 || price == -1.0))
    }
    if (draft.expiredAt != original.expiredAt && draft.expiredAt.isNotBlank()) {
        try {
            LocalDate.parse(draft.expiredAt.trim())
        } catch (_: DateTimeParseException) {
            throw IllegalArgumentException("Expected an ISO date")
        }
    }
    if (draft.trafficLimit != original.trafficLimit && draft.trafficLimit.isNotBlank()) {
        require(draft.trafficLimit.trim().toLongOrNull()?.let { it >= 0 } == true)
    }
    val changes = buildJsonObject {
        if (draft.price != original.price) put("price", draft.price.trim())
        if (draft.billingCycle != original.billingCycle) put("billing_cycle", draft.billingCycle)
        if (draft.autoRenewal != original.autoRenewal) put("auto_renewal", if (draft.autoRenewal) "1" else "0")
        if (draft.currency != original.currency) put("currency", draft.currency.trim())
        if (draft.expiredAt != original.expiredAt) put("expire_date", draft.expiredAt.trim())
        if (draft.trafficLimit != original.trafficLimit) put("traffic_limit", draft.trafficLimit.trim())
        if (draft.trafficLimitType != original.trafficLimitType) put("traffic_calc_type", draft.trafficLimitType)
    }
    edit(client, config, changes)
}

private fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
