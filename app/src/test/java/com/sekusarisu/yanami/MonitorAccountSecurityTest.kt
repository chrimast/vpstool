package com.sekusarisu.yanami

import com.sekusarisu.yanami.data.remote.*
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class MonitorAccountSecurityTest {
    @Test fun statusProjectsOnlyNonSecretAccountFields() = runBlocking {
        val (api, calls) = session()
        assertEquals(MonitorAccountStatus("admin", true, true, MonitorTurnstileMode.OFF), api.accountStatus())
        assertEquals(listOf("login", "list", "get_settings"), calls.map { it.action })
        assertEquals("Bearer initial-session", calls.last().auth)
    }

    @Test fun credentialChangeReauthenticatesAndSendsOnlyChangedFields() = runBlocking {
        val (api, calls) = session()
        val status = api.accountStatus()
        api.changeAccountSecurity(status, "admin", "old", MonitorAccountChange.Credentials("operator", " new password "))
        assertEquals(listOf("login", "list", "get_settings", "get_settings", "login", "save_settings"), calls.map { it.action })
        assertNull(calls[4].auth)
        assertEquals(json("""{"action":"login","username":"admin","password":"old"}"""), calls[4].body)
        assertEquals("Bearer initial-session", calls.last().auth)
        assertEquals(json("""{"action":"save_settings","settings":{"username":"operator","password":" new password "}}"""), calls.last().body)
        assertFalse(api.signedIn)
    }

    @Test fun freshSetupCanSetPasswordWithDeploymentCredentials() = runBlocking {
        val (api, calls) = session(settings = """{"username":"","password_configured":false,"is_public":"true"}""")
        val status = api.accountStatus()
        assertNull(status.username)
        api.changeAccountSecurity(status, "env-user", "old", MonitorAccountChange.Credentials("env-user", "new"))
        assertEquals(JsonPrimitive("env-user"), calls[calls.lastIndex - 1].body["username"])
        assertEquals(json("""{"password":"new"}"""), calls.last().body["settings"])
        assertFalse(api.signedIn)
    }

    @Test fun rejectedReauthenticationDoesNotWriteOrReplaceCurrentSession() = runBlocking {
        val (api, calls) = session(reauth = 401 to """{"error":"invalidCredentials"}""")
        val status = api.accountStatus()
        val failure = runCatching {
            api.changeAccountSecurity(status, "admin", "wrong", MonitorAccountChange.Credentials("operator", ""))
        }.exceptionOrNull() as MonitorAccountReauthException
        assertEquals(401, (failure.cause as MonitorAdminException).status)
        assertEquals("login", calls.last().action)
        assertTrue(api.signedIn)
    }

    @Test fun turnstileDenialDuringReauthenticationRemainsExplicit() = runBlocking {
        val (api, calls) = session(reauth = 403 to """{"error":"verificationFailed","code":403}""")
        val status = api.accountStatus()
        val failure = runCatching {
            api.changeAccountSecurity(status, "admin", "old", MonitorAccountChange.RotateSessions)
        }.exceptionOrNull() as MonitorAccountReauthException
        assertEquals(MonitorAdminException.Reason.TURNSTILE, (failure.cause as MonitorAdminException).reason)
        assertEquals("login", calls.last().action)
    }

    @Test fun enabledTurnstileWithoutWidgetCallbackBlocksWritesBeforeReauthentication() = runBlocking {
        for ((flag, mode) in listOf("turnstile_login_enabled" to MonitorTurnstileMode.LOGIN, "turnstile_enabled" to MonitorTurnstileMode.GLOBAL)) {
            val (api, calls) = session(settings = """{"username":"admin","password_configured":true,"is_public":"false","$flag":"true"}""")
            val status = api.accountStatus()
            assertEquals(mode, status.turnstile)
            val failure = runCatching {
                api.changeAccountSecurity(status, "admin", "old", MonitorAccountChange.RotateSessions)
            }.exceptionOrNull() as MonitorAdminException
            assertEquals(MonitorAdminException.Reason.TURNSTILE, failure.reason)
            assertTrue(calls.drop(2).all { it.action == "get_settings" })
        }
    }

    @Test fun protectedWritesUseFreshLoginProofAndKeepTheExistingBearer() = runBlocking {
        for ((flag, change, patch) in listOf(
            Triple("turnstile_enabled", MonitorAccountChange.MakePrivate, """{"is_public":"false"}"""),
            Triple("turnstile_login_enabled", MonitorAccountChange.Credentials("operator", ""), """{"username":"operator"}""")
        )) {
            val global = flag == "turnstile_enabled"
            val (api, calls) = session(settings = protectedSettings(flag), globalSignIn = global)
            val baseline = api.accountStatus()
            api.changeAccountSecurity(baseline, "admin", "old", change) { challenge ->
                assertEquals(listOf("login", "list", "get_settings", "get_settings"), calls.map { it.action })
                assertEquals(MonitorTurnstile.Purpose.LOGIN, challenge.purpose)
                assertEquals("https://example.test/base/verify/turnstile", challenge.page.toString())
                "fresh-widget-proof"
            }
            assertEquals(listOf("get_settings", "login", "save_settings"), calls.takeLast(3).map { it.action })
            val login = calls[calls.lastIndex - 1]
            assertNull(login.auth)
            assertEquals("fresh-widget-proof", login.widgetProof)
            assertEquals(json("""{"action":"login","username":"admin","password":"old"}"""), login.body)
            assertEquals("Bearer initial-session", calls.last().auth)
            assertNull(calls.last().widgetProof)
            assertEquals(json(patch), calls.last().body["settings"])
            assertEquals(change == MonitorAccountChange.MakePrivate, api.signedIn)
            if (global) api.featureRequest("/api/dnshub/accounts", "GET", null)
        }
    }

    @Test fun invalidOrCancelledWidgetNeverSendsCredentialsOrWrites() = runBlocking {
        val cancel = kotlinx.coroutines.CancellationException("user dismissed widget")
        for (verify in listOf<suspend (MonitorTurnstile.Challenge) -> String>({ "invalid token" }, { throw cancel })) {
            val (api, calls) = session(settings = protectedSettings())
            val baseline = api.accountStatus()
            val failure = runCatching {
                api.changeAccountSecurity(baseline, "admin", "old", MonitorAccountChange.RotateSessions, verify)
            }.exceptionOrNull()
            if (failure !== cancel) {
                assertEquals(MonitorAdminException.Reason.TURNSTILE,
                    ((failure as MonitorAccountReauthException).cause as MonitorAdminException).reason)
            }
            assertEquals(listOf("login", "list", "get_settings", "get_settings"), calls.map { it.action })
            assertTrue(api.signedIn)
        }
    }

    @Test fun accountChangeDuringWidgetStopsBeforeReauthentication() = runBlocking {
        val settings = protectedSettings()
        val (api, calls) = session(settings, changedAfterWidget = settings.replace("admin", "other"))
        val baseline = api.accountStatus()
        val failure = runCatching {
            api.changeAccountSecurity(baseline, "admin", "old", MonitorAccountChange.RotateSessions) { "fresh-proof" }
        }.exceptionOrNull()
        assertTrue(failure is MonitorAccountStaleException)
        assertEquals(listOf("login", "list", "get_settings", "get_settings", "get_settings"), calls.map { it.action })
        assertTrue(api.signedIn)
    }

    @Test fun backendWidgetRejectionDoesNotSaveOrRetryLogin() = runBlocking {
        val (api, calls) = session(settings = protectedSettings(), reauth = 403 to """{"error":"verificationFailed","code":403}""")
        val baseline = api.accountStatus()
        val failure = runCatching {
            api.changeAccountSecurity(baseline, "admin", "old", MonitorAccountChange.RotateSessions) { "rejected-proof" }
        }.exceptionOrNull() as MonitorAccountReauthException
        assertEquals(MonitorAdminException.Reason.TURNSTILE, (failure.cause as MonitorAdminException).reason)
        assertEquals(listOf("get_settings", "login"), calls.takeLast(2).map { it.action })
        assertTrue(api.signedIn)
    }

    @Test fun staleAccountSettingsStopBeforeSendingCredentials() = runBlocking {
        val (api, calls) = session(freshSettings = """{"username":"other","password_configured":true,"is_public":"true"}""")
        val status = api.accountStatus()
        val failure = runCatching {
            api.changeAccountSecurity(status, "admin", "old", MonitorAccountChange.RotateSessions)
        }.exceptionOrNull()
        assertTrue(failure is MonitorAccountStaleException)
        assertEquals("get_settings", calls.last().action)
    }

    @Test fun privateDashboardWritesOnlyVisibilityAndKeepsSession() = runBlocking {
        val (api, calls) = session()
        api.changeAccountSecurity(api.accountStatus(), "admin", "old", MonitorAccountChange.MakePrivate)
        assertEquals(json("""{"action":"save_settings","settings":{"is_public":"false"}}"""), calls.last().body)
        assertTrue(api.signedIn)
    }

    @Test fun rotationWritesOnlyFreshSigningKeyAndClearsSession() = runBlocking {
        val keys = List(2) {
            val (api, calls) = session()
            api.changeAccountSecurity(api.accountStatus(), "admin", "old", MonitorAccountChange.RotateSessions)
            assertFalse(api.signedIn)
            val settings = calls.last().body.getValue("settings").jsonObject
            assertEquals(setOf("jwt_secret"), settings.keys)
            settings.getValue("jwt_secret").jsonPrimitive.content.also { assertTrue(it.matches(Regex("[0-9a-f]{64}"))) }
        }
        assertNotEquals(keys.first(), keys.last())
    }

    @Test fun rejectedSaveCannotReportSuccess() = runBlocking {
        val (api, _) = session(save = 400 to """{"error":"passwordRequired"}""")
        val failure = runCatching {
            api.changeAccountSecurity(api.accountStatus(), "admin", "old", MonitorAccountChange.RotateSessions)
        }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertFalse(api.signedIn)
    }

    @Test fun adminEndpointsRejectPlainHttp() {
        assertNull(MonitorAdminApi.parseBase("http://example.test/base/"))
        assertNull(MonitorAdminApi.parseBase("http://example.test/base/admin"))
    }

    private data class Call(val body: JsonObject, val auth: String?, val widgetProof: String?) {
        val action get() = body.getValue("action").jsonPrimitive.content
    }

    private suspend fun session(
        settings: String = """{"username":"admin","password_configured":true,"is_public":"true","turnstile_secret_key":"discard","jwt_secret":"discard","password":"discard"}""",
        freshSettings: String = settings,
        reauth: Pair<Int, String> = 200 to """{"success":true,"token":"reauth-session"}""",
        save: Pair<Int, String> = 200 to """{"success":true,"message":"updateSuccess"}""",
        changedAfterWidget: String = freshSettings,
        globalSignIn: Boolean = false
    ): Pair<MonitorAdminApi, List<Call>> {
        val calls = mutableListOf<Call>()
        val api = MonitorAdminApi("https://example.test/base/", Interceptor { chain ->
            val req = chain.request()
            if (req.method == "GET") {
                check(globalSignIn)
                val reply = when (req.url.encodedPath) {
                    "/base/api/config" -> {
                        assertNull(req.header("Authorization"))
                        assertNull(req.header("X-Turnstile-Verified"))
                        when (req.header("X-Turnstile-Token")) {
                            null -> """{"turnstile_enabled":true,"turnstile_site_key":"public-site-key"}"""
                            "initial-global-widget" -> """{"verified":true,"turnstile_verified":"global-api-proof"}"""
                            else -> error("Unexpected config proof")
                        }
                    }
                    "/base/api/dnshub/accounts" -> {
                        assertEquals("Bearer initial-session", req.header("Authorization"))
                        assertEquals("global-api-proof", req.header("X-Turnstile-Verified"))
                        assertNull(req.header("X-Turnstile-Token"))
                        """{"success":true,"data":[]}"""
                    }
                    else -> error("Unexpected account GET")
                }
                return@Interceptor Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                    .body(reply.toResponseBody()).build()
            }
            assertEquals("POST", req.method)
            assertEquals("/base/admin/api", req.url.encodedPath)
            assertNull(req.header("X-Turnstile-Verified"))
            val call = Call(json(Buffer().apply { req.body!!.writeTo(this) }.readUtf8()), req.header("Authorization"), req.header("X-Turnstile-Token"))
            if (call.action != "login") assertNull(call.widgetProof)
            calls += call
            val (status, body) = when (call.action) {
                "login" -> if (calls.size == 1) 200 to """{"success":true,"token":"initial-session"}""" else reauth
                "list" -> 200 to """{"success":true,"servers":[]}"""
                "get_settings" -> {
                    val value = when (calls.count { it.action == "get_settings" }) {
                        1 -> settings
                        2 -> freshSettings
                        else -> changedAfterWidget
                    }
                    200 to """{"success":true,"settings":$value,"api_secret":"discard"}"""
                }
                "save_settings" -> save
                else -> error("Unexpected account action")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(status).message("fixture")
                .body(body.toResponseBody()).build()
        })
        if (globalSignIn) {
            api.signIn("admin", "old") { if (it.purpose == MonitorTurnstile.Purpose.LOGIN) "initial-login-widget" else "initial-global-widget" }
        } else {
            api.signIn("admin", "old")
        }
        return api to calls
    }

    private fun protectedSettings(flag: String = "turnstile_login_enabled") =
        """{"username":"admin","password_configured":true,"is_public":"true","$flag":"true"}"""

    private fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject
}
