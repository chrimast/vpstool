package com.sekusarisu.yanami.ui.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ClientManagementScaffoldTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun customContentFitsBetweenToolbarAndBottomBar() {
        var addClicks = 0
        compose.setContent {
            ClientManagementScaffold(
                title = "Manage clients",
                onBack = {},
                actions = { TextButton(onClick = { addClicks++ }) { Text("Add") } },
                bottomBar = { Text("Bottom tabs", Modifier.testTag("bottomBar")) }
            ) { innerPadding ->
                Box(Modifier.fillMaxSize().padding(innerPadding).testTag("content"))
            }
        }

        val title = compose.onNodeWithText("Manage clients").assertIsDisplayed()
        val content = compose.onNodeWithTag("content").getUnclippedBoundsInRoot()
        val bottomBar = compose.onNodeWithTag("bottomBar").getUnclippedBoundsInRoot()
        assertTrue(title.getUnclippedBoundsInRoot().bottom <= content.top)
        assertTrue(content.top < content.bottom)
        assertTrue(content.bottom <= bottomBar.top)

        compose.onNodeWithText("Add").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, addClicks) }
    }
}
