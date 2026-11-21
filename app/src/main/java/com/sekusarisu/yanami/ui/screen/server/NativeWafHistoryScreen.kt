package com.sekusarisu.yanami.ui.screen.server

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.MonitorAdminException
import com.sekusarisu.yanami.data.remote.NativeWafApi
import com.sekusarisu.yanami.data.remote.WafHistoryPage
import com.sekusarisu.yanami.data.remote.WafNode

@Composable
internal fun NativeWafHistoryScreen(api: NativeWafApi, node: WafNode, onBack: () -> Unit) {
    val operation = rememberFeatureOperation()
    var history by remember(api, node.id) { mutableStateOf<WafHistoryPage?>(null) }
    var requestedPage by remember(api, node.id) { mutableIntStateOf(1) }
    var unavailable by remember(api, node.id) { mutableStateOf(false) }

    fun load(page: Int) = operation.submit {
        requestedPage = page
        unavailable = false
        try {
            val loaded = api.history(node.id, page)
            history = loaded
            requestedPage = loaded.page
        } catch (failure: MonitorAdminException) {
            if (failure.status != 404) throw failure
            unavailable = true
        }
    }

    LaunchedEffect(api, node.id) { load(1) }
    NativeMonitorFeaturePage(
        stringResource(R.string.native_waf_history_title, node.name), operation, onBack,
        onRefresh = { load(requestedPage) }
    ) {
        if (unavailable) item {
            Text(stringResource(R.string.native_waf_history_unavailable), color = MaterialTheme.colorScheme.error)
        }
        if (unavailable || operation.error != null) item {
            TextButton(enabled = !operation.busy, onClick = { load(requestedPage) }) {
                Text(stringResource(R.string.native_waf_history_retry))
            }
        }
        history?.let { page ->
            item {
                Text(stringResource(R.string.native_waf_history_page, page.page, page.pages))
                Row {
                    TextButton(enabled = !operation.busy && page.page > 1, onClick = { load(page.page - 1) }) {
                        Text(stringResource(R.string.monitor_feature_previous))
                    }
                    TextButton(enabled = !operation.busy && page.page < page.pages, onClick = { load(page.page + 1) }) {
                        Text(stringResource(R.string.monitor_feature_next))
                    }
                }
            }
            if (page.rows.isEmpty()) item { Text(stringResource(R.string.native_waf_history_empty)) }
            items(page.rows) { row ->
                ListItem(headlineContent = { Text(row.ip ?: "—") }, supportingContent = {
                    Column {
                        Text(stringResource(R.string.native_waf_history_count, row.count))
                        if (!row.rule.isNullOrBlank()) Text(row.rule)
                        Text(stringResource(R.string.native_waf_history_first, row.firstSeen ?: "—"))
                        Text(stringResource(R.string.native_waf_history_last, row.lastSeen ?: "—"))
                    }
                })
            }
        }
    }
}
