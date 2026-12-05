package com.sekusarisu.yanami

import android.content.Context
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement

import com.sekusarisu.yanami.data.remote.NativeWafApi
import com.sekusarisu.yanami.ui.screen.server.NativeWafFail2banScreen
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class NativeWafFail2banScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun changeIsOnlySubmittedAfterApplyConfirmation() {
        val posts = mutableListOf<String>()
        var config = Json.parseToJsonElement("""{"jail_name":"main","filter_name":"main-filter","enabled":true,"maxretry":5,"findtime":600,"bantime":3600,"jails":[]}""")
        val api = NativeWafApi { path, method, body ->
            val endpoint = path.substringAfterLast('/')
            if (method == "POST") posts += endpoint
            when (endpoint to method) {
                "autoban_config" to "GET" -> buildJsonObject {
                    put("config", config)
                    put("status", Json.parseToJsonElement("""{"ok":true}"""))
                    put("missing_filters", Json.parseToJsonElement("[]"))
                }
                "autoban_validate" to "POST" -> buildJsonObject { put("ok", true) }
                "autoban_config" to "POST" -> {
                    config = requireNotNull(body) as JsonObject
                    buildJsonObject { put("ok", true) }
                }
                else -> error("Unexpected request")
            }
        }
        lateinit var context: Context
        compose.setContent {
            context = LocalContext.current
            NativeWafFail2banScreen(api, "n", onBack = {})
        }
        compose.onNodeWithText("main", substring = false).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.monitor_feature_edit)).performClick()
        compose.onNodeWithText(context.getString(R.string.native_waf_max_retry)).performTextReplacement("6")
        compose.onNodeWithText(context.getString(R.string.native_waf_review)).performClick()
        compose.onNodeWithText(context.getString(R.string.native_waf_apply)).assertIsDisplayed()
        compose.runOnIdle { assertEquals(emptyList<String>(), posts) }
        compose.onNodeWithText(context.getString(R.string.native_waf_policy_saved)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.native_waf_apply)).performClick()
        compose.onNodeWithText(context.getString(R.string.native_waf_policy_saved)).assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf("autoban_validate", "autoban_config"), posts) }
    }
}
