package com.sekusarisu.yanami

import com.sekusarisu.yanami.data.remote.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class MonitorOperationsTest {
    @Test fun settingsSaveSendsOnlyChangedSiteFieldsWithoutSecrets() = runBlocking {
        val api = api { path, body ->
            assertEquals("/base/admin/api", path)
            when (body.action) {
                "get_settings" -> """{"success":true,"api_secret":"report-secret","settings":{"show_price":"true","show_expire":"false","username":"admin","turnstile_enabled":"true"}}"""
                "save_settings" -> {
                    assertEquals(Json.parseToJsonElement("""{"show_price":"false"}"""), body["settings"])
                    success
                }
                else -> error("Unexpected action")
            }
        }
        val original = api.globalSettings()
        assertEquals(setOf(MonitorSetting.SHOW_PRICE, MonitorSetting.SHOW_EXPIRE), original.keys)
        api.saveGlobalSettings(original, original + (MonitorSetting.SHOW_PRICE to "false"))
        Unit
    }

    @Test fun appearancePatchPreservesFreshUneditableValuesAndNestedThemeOptions() = runBlocking {
        val api = api { _, body ->
            when (body.action) {
                "get_settings" -> """{"success":true,"settings":{"site_title":"Old","custom_bg":"fresh","custom_bg_mobile":"","favicon":"","custom_head":"<meta>","custom_script":"","csp_static":"","csp_api":"https://example.test","display_mode":"ring","preferred_theme":"light","default_language":"zh","theme_options":{"custom":3},"cloudflare_token":"SECRET"}}"""
                "save_settings" -> {
                    val settings = body.getValue("settings").jsonObject
                    assertEquals(JsonPrimitive("New"), settings["site_title"])
                    assertEquals(JsonPrimitive("fresh"), settings["custom_bg"])
                    assertEquals(JsonPrimitive("<meta>"), settings["custom_head"])
                    assertEquals(JsonPrimitive("https://example.test"), settings["csp_api"])
                    assertEquals(JsonPrimitive(3), settings["appearance_options"]?.jsonObject?.get("theme_options")?.jsonObject?.get("custom"))
                    assertFalse(settings.containsKey("cloudflare_token"))
                    success
                }
                else -> error("Unexpected action")
            }
        }
        val original = mapOf(MonitorSetting.SITE_TITLE to "Old")
        api.saveGlobalSettings(original, mapOf(MonitorSetting.SITE_TITLE to "New"))
        Unit
    }

    @Test fun invalidSettingsAndMalformedImportsNeverSendRequests() = runBlocking {
        val api = api { _, _ -> error("Unexpected request") }
        val original = mapOf(MonitorSetting.HISTORY_POINTS to "120")
        assertTrue(runCatching { api.saveGlobalSettings(original, mapOf(MonitorSetting.HISTORY_POINTS to "121")) }.isFailure)
        for (text in listOf("{}", "[]", "[null]", "[{}]")) {
            assertThrows(IllegalArgumentException::class.java) { MonitorServerBackup.parse(text) }
        }
    }

    @Test fun backupMatchesWebFormatAndRetainsSkippedCounts() = runBlocking {
        val rows = MonitorServerBackup.parse("""[{"id":"00000000-0000-0000-0000-000000000001","name":"Test","price":"1.99"}]""")
        val api = api { _, body ->
            when (body.action) {
                "export_servers" -> """{"success":true,"servers":$rows}"""
                "import_servers" -> {
                    assertEquals(rows, body["servers"])
                    """{"success":true,"imported":0,"skipped":1,"skippedIds":["00000000-0000-0000-0000-000000000001"]}"""
                }
                else -> error("Unexpected action")
            }
        }
        assertEquals(rows, api.exportServers())
        val result = api.importServers(rows)
        assertEquals(0, result.imported)
        assertEquals(1, result.skipped)
        assertEquals(1, result.skippedIds.size)
    }

    @Test fun databaseRoutesAreAuthenticatedPostAndReadFalseSuccess() = runBlocking {
        val api = api { path, body ->
            assertTrue(body.isEmpty())
            when (path) {
                "/base/updateDatabase" -> """{"success":true,"results":[{"name":"Migration","success":false}]}"""
                "/base/clearHistory" -> """{"success":false}"""
                else -> error("Unexpected path")
            }
        }
        assertEquals(1, api.upgradeDatabase())
        assertTrue(runCatching { api.clearHistory() }.exceptionOrNull() is MonitorAdminException)
    }

    @Test fun batchEditsFreshRowsAndStopsWithAnHonestPartialCount() = runBlocking {
        val edits = mutableListOf<String>()
        val api = api { _, body ->
            when (body.action) {
                "list" -> """{"success":true,"servers":[{"id":"a","name":"Fresh","server_group":"Old","region":"JP","region_override":"","price":"4.50","node_1":"ping.example.test","is_hidden":0},{"id":"b","name":"B"},{"id":"c","name":"C"}]}"""
                "edit" -> {
                    val id = body.getValue("id").jsonPrimitive.content
                    edits += id
                    assertEquals(JsonPrimitive("New"), body["server_group"])
                    if (id == "a") {
                        assertEquals(JsonPrimitive("Fresh"), body["name"])
                        assertEquals(JsonPrimitive(""), body["region"])
                        assertEquals(JsonPrimitive("4.50"), body["price"])
                        assertEquals(JsonPrimitive("ping.example.test"), body["node_1"])
                        success
                    } else """{"success":false}"""
                }
                else -> error("Unexpected action")
            }
        }
        val result = api.batchEdit(setOf("a", "b", "c"), mapOf(MonitorBatchField.GROUP to "New"))
        assertEquals(listOf("a", "b"), edits)
        assertEquals(1, result.updated)
        assertEquals("b", result.failedId)
    }

    private suspend fun api(answer: (String, JsonObject) -> String): MonitorAdminApi {
        var initialList = true
        return MonitorAdminApi("https://example.test/base/", Interceptor { chain ->
            val req = chain.request()
            assertEquals("POST", req.method)
            assertEquals("example.test", req.url.host)
            val body = Json.parseToJsonElement(Buffer().apply { req.body!!.writeTo(this) }.readUtf8()).jsonObject
            val response = if (body.action == "login") {
                """{"success":true,"token":"session"}"""
            } else {
                assertEquals("Bearer session", req.header("Authorization"))
                if (initialList && body.action == "list") {
                    initialList = false
                    """{"success":true,"servers":[]}"""
                } else answer(req.url.encodedPath, body)
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(response.toResponseBody("application/json".toMediaType())).build()
        }).also { it.signIn("operator", "example") }
    }

    private val JsonObject.action get() = this["action"]?.jsonPrimitive?.content
    private val success = """{"success":true}"""
}
