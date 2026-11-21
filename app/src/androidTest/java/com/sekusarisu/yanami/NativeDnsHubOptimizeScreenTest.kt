package com.sekusarisu.yanami

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.sekusarisu.yanami.ui.screen.server.NativeDnsHubScreen
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class NativeDnsHubOptimizeScreenTest {
    @get:Rule val compose = createComposeRule()
    private fun text(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test fun zonePreviewIsReadOnlyAndApplyWaitsForConfirmation() {
        val writes = mutableListOf<String>()
        compose.setContent {
            NativeDnsHubScreen({ path, method, _ ->
                if (method != "GET") writes += path
                Json.parseToJsonElement(when {
                    path.endsWith("/accounts") -> """{"success":true,"data":[{"id":"a","name":"Edge DNS","provider":"cloudflare"}]}"""
                    path.endsWith("/providers") -> """{"success":true,"data":[]}"""
                    "/domains?" in path -> """{"success":true,"data":{"total":1,"list":[{"Domain":"example.test","DomainId":"zone"}]}}"""
                    "/records?" in path -> """{"success":true,"data":{"total":0,"list":[]}}"""
                    "/lines?" in path || path.endsWith("/jobs") -> """{"success":true,"data":[]}"""
                    "/preview?" in path -> """{"success":true,"data":{"DEF":[{"ip":"192.0.2.123"}]}}"""
                    path.endsWith("/apply") -> """{"success":true,"data":{"added":1,"changed":0,"deleted":0}}"""
                    else -> error("Unexpected route: $path")
                })
            }, onBack = {})
        }
        compose.onNodeWithText("Edge DNS").performClick()
        compose.onNodeWithText("example.test").performClick()
        compose.onNodeWithText(text(R.string.native_dns_opt_title)).performClick()
        compose.onNodeWithText(text(R.string.native_dns_opt_preview)).performClick()
        compose.onNodeWithText("192.0.2.123").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.native_dns_opt_apply)).performClick()
        compose.runOnIdle { assertEquals(emptyList<String>(), writes) }
        compose.onNodeWithText(text(R.string.monitor_feature_cancel)).performClick()
        compose.runOnIdle { assertEquals(emptyList<String>(), writes) }
        compose.onNodeWithText(text(R.string.native_dns_opt_apply)).performClick()
        compose.onNodeWithText(text(R.string.monitor_feature_confirm)).performClick()
        compose.runOnIdle { assertEquals(listOf("/api/dnshub/optimize/apply"), writes) }
    }
}
