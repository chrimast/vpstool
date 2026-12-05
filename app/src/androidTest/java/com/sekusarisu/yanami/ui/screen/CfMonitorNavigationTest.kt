package com.sekusarisu.yanami.ui.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.Navigator
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.CfMonitorApi
import com.sekusarisu.yanami.ui.screen.server.CfMonitorRoutes
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CfMonitorNavigationTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun accountSurvivesAdminBackAndReentryButNotPanelTabReplacement() {
        val endpoint = "https://example.test/"
        val token = "fixture-account-token"
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val json = when (request.url.encodedPath) {
                "/api/config" -> "{}"
                "/api/servers" -> """{"servers":[]}"""
                "/admin/api" -> {
                    val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                    if ("\"action\":\"login\"" in body) {
                        """{"success":true,"token":"$token"}"""
                    } else {
                        assertTrue(request.header("Authorization") == "Bearer $token")
                        """{"success":true,"servers":[{"id":"one","name":"Fixture client"}]}"""
                    }
                }
                else -> error("Unexpected route: ${request.url.encodedPath}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(json.toResponseBody()).build()
        }.build()
        val anonymous = CfMonitorApi(endpoint, client = http, elapsedMillis = { 0L })
        val account = CfMonitorApi(endpoint, client = http, elapsedMillis = { 0L })
        var builds = 0
        val panel = object : Screen {
            @Composable override fun Content() {
                CfMonitorRoutes("CF fixture", endpoint) { if (builds++ == 0) anonymous else account }
            }
        }
        val otherTab = object : Screen {
            @Composable override fun Content() { Text("Other tab") }
        }
        lateinit var admin: String
        lateinit var back: String
        lateinit var username: String
        lateinit var password: String
        lateinit var signIn: String
        compose.setContent {
            admin = stringResource(R.string.cf_monitor_admin_title)
            back = stringResource(R.string.action_back)
            username = stringResource(R.string.cf_monitor_username)
            password = stringResource(R.string.auth_type_password)
            signIn = stringResource(R.string.cf_monitor_sign_in)
            Navigator(panel) { navigator ->
                Column {
                    TextButton(onClick = { navigator.replaceAll(otherTab) }) { Text("Switch tab") }
                    navigator.lastItem.Content()
                }
            }
        }

        fun openAdmin() {
            val action = hasContentDescription(admin) and isEnabled()
            compose.waitUntil(5_000) { compose.onAllNodes(action).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(action).performClick()
        }
        fun assertClientVisible() {
            compose.waitUntil(5_000) {
                compose.onAllNodes(hasText("Fixture client")).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Fixture client").assertIsDisplayed()
        }

        openAdmin()
        compose.onNodeWithText(username).performTextInput("admin")
        compose.onNodeWithText(password).performTextInput("secret")
        compose.onNode(hasText(signIn) and hasClickAction()).performClick()
        assertClientVisible()
        compose.onNodeWithContentDescription(back).performClick()
        compose.onNodeWithText("CF fixture").assertIsDisplayed()
        compose.runOnIdle { assertTrue(account.signedIn) }
        openAdmin()
        assertClientVisible()
        compose.onNodeWithText("Switch tab").performClick()
        compose.onNodeWithText("Other tab").assertIsDisplayed()
        compose.runOnIdle { assertFalse(account.signedIn) }
    }
}
