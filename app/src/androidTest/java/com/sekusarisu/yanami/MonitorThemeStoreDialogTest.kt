package com.sekusarisu.yanami

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.sekusarisu.yanami.data.remote.MonitorThemeStore
import com.sekusarisu.yanami.ui.screen.server.MonitorThemeStoreDialog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MonitorThemeStoreDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun resetRequiresConfirmationEvenWhenCatalogFails() {
        val writes = mutableListOf<String>()
        val store = MonitorThemeStore({ throw java.io.IOException() }, { _, settings ->
            writes += ((settings["settings"] as JsonObject)["theme_url"] as JsonPrimitive).content
            Json.parseToJsonElement("""{"success":true}""") as JsonObject
        })
        compose.setContent { MonitorThemeStoreDialog(store, onDismiss = {}) }
        compose.onNodeWithText("恢复默认主题").performClick()
        compose.onNodeWithText("现用的自定义主题会被移除，恢复面板内置主题。").assertIsDisplayed()
        compose.runOnIdle { assertEquals(emptyList<String>(), writes) }
        compose.onNodeWithText("确认").performClick()
        compose.onNodeWithText("已恢复默认主题").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(""), writes) }
    }
}
