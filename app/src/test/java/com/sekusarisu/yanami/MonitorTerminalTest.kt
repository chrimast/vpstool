package com.sekusarisu.yanami

import com.sekusarisu.yanami.data.remote.MonitorTerminal
import com.sekusarisu.yanami.data.remote.MonitorTerminal.Status
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class MonitorTerminalTest {
    @Test fun alreadyEnabledTerminalIsLeftEnabled() = runBlocking {
        val calls = mutableListOf<String>()
        MonitorTerminal.withTemporaryEnable(
            readEnabled = { calls.add("read"); true },
            checkCanEnable = { fail("no enable needed") },
            setEnabled = { fail("must not modify an already enabled terminal") },
            onCleanupFailure = { fail("no cleanup needed") }
        ) { calls.add("connect") }
        assertEquals(listOf("read", "connect"), calls)
    }

    @Test fun failedEnableAcknowledgementStillRestoresDisabledState() = runBlocking {
        val calls = mutableListOf<Boolean>()
        val failure = runCatching {
            MonitorTerminal.withTemporaryEnable(
                readEnabled = { false },
                checkCanEnable = {},
                setEnabled = {
                    calls.add(it)
                    if (it) throw java.io.IOException("lost acknowledgement")
                },
                onCleanupFailure = { fail("cleanup succeeded") }
            ) { fail("must not connect after a failed enable") }
        }.exceptionOrNull()
        assertTrue(failure is java.io.IOException)
        assertEquals(listOf(true, false), calls)
    }

    @Test fun cancellationRestoresAFlagEnabledForTheSession() = runBlocking {
        val calls = mutableListOf<Boolean>()
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val task = launch {
            MonitorTerminal.withTemporaryEnable(
                readEnabled = { false },
                checkCanEnable = {},
                setEnabled = { kotlinx.coroutines.yield(); calls.add(it) },
                onCleanupFailure = { fail("cleanup succeeded") }
            ) { started.complete(Unit); kotlinx.coroutines.awaitCancellation() }
        }
        started.await()
        task.cancel()
        task.join()
        assertEquals(listOf(true, false), calls)
    }

    @Test fun toggleSendsOnlyNodeAndBooleanAndChecksServerAcknowledgement() = runBlocking {
        val writes = mutableListOf<String>()
        MonitorTerminal.toggle("node-1", true) { body ->
            writes.add(body.toString())
            Json.parseToJsonElement("""{"success":true,"id":"node-1","terminal_enabled":"1"}""") as JsonObject
        }
        assertEquals(listOf("""{"id":"node-1","enabled":true}"""), writes)
        assertThrows(java.io.IOException::class.java) {
            runBlocking {
                MonitorTerminal.toggle("node-1", false) {
                    Json.parseToJsonElement("""{"success":true,"id":"another-node","terminal_enabled":"0"}""") as JsonObject
                }
            }
        }
        Unit
    }
    @Test fun bearerUpgradeUsesSameOriginAndEncodesOnlyNodeIdInUrl() {
        val request = MonitorTerminal.request("https://example.test/prefix/".toHttpUrl(), "n&token=oops", "abc.def.sig")
        assertEquals("https://example.test/prefix/api/term?id=n%26token%3Doops", request.url.toString())
        assertEquals("Bearer abc.def.sig", request.header("Authorization"))
        assertThrows(IllegalArgumentException::class.java) {
            MonitorTerminal.request("http://example.test/".toHttpUrl(), "node", "abc.def.sig")
        }
    }

    @Test fun opensOnceWhenAgentArrivesAndAllowsOnlyManualInputOncePtyReady() {
        val sent = mutableListOf<String>()
        val output = mutableListOf<String>()
        val protocol = MonitorTerminal.Protocol({ sent.add(it) }, output::add)
        protocol.resize(92, 31)
        protocol.input("ignored")
        protocol.receive("""{"type":"waiting"}""")
        protocol.receive("""{"type":"agent_online"}""")
        protocol.input("still ignored")
        protocol.receive("""{"type":"ready"}""")
        protocol.input("手动\r")
        protocol.resize(91, 30)
        protocol.receive("""{"type":"data","data":"prompt"}""")
        assertEquals(listOf("""{"type":"open","cols":92,"rows":31}""",
            """{"type":"resize","cols":92,"rows":31}""", // Agent clamps initial PTY to at least 80×24.
            """{"type":"input","data":"手动\r"}""", """{"type":"resize","cols":91,"rows":30}"""), sent)
        assertEquals(listOf("prompt"), output)
        assertEquals(Status.Ready, protocol.status)
        protocol.receive("""{"type":"exit","data":"shell exit"}""")
        protocol.receive("""{"type":"ready"}""")
        protocol.input("ignored again")
        assertEquals(Status.Ended, protocol.status)
        assertEquals(4, sent.size)
    }

    @Test fun ignoresFileFramesAndDoesNotResendInputAfterAgentLeaves() {
        val sent = mutableListOf<String>()
        val protocol = MonitorTerminal.Protocol({ sent.add(it) }) { fail("unexpected output") }
        protocol.receive("""{"type":"ready","message":"agent connected"}""")
        protocol.receive("""{"type":"data","data":42}""")
        protocol.receive("""{"type":"fs_data","data":"file"}""")
        protocol.receive("""{"type":"agent_offline"}""")
        protocol.input("ignored")
        assertEquals(Status.Ended, protocol.status)
        assertEquals(1, sent.size)
    }

    @Test fun readsCfMonitorJwtExpiryWithoutTreatingItAsAuthorization() {
        val jwt = "e30.eyJleHAiOjE3MDAwMDAwMDB9.signature"
        assertEquals(1_700_000_000_000L, MonitorTerminal.expiryMillis(jwt))
        assertNull(MonitorTerminal.expiryMillis("malformed"))
    }

    @Test fun reservesTimeForTerminalCleanupAndRejectsNearExpiryStart() {
        val jwt = "e30.eyJleHAiOjEwMH0.signature"
        assertEquals(10_000L, MonitorTerminal.sessionTimeMillis(100_000L, 60_000L))
        assertEquals(0L, MonitorTerminal.sessionTimeMillis(100_000L, 90_000L))
        MonitorTerminal.requireTimeForEnable(jwt, 39_999L)
        assertThrows(java.io.IOException::class.java) { MonitorTerminal.requireTimeForEnable(jwt, 40_000L) }
    }

    @Test fun refusesExpiredSessionsBeforeSchedulingANetworkHandshake() {
        assertThrows(java.io.IOException::class.java) {
            MonitorTerminal.connect("https://example.invalid/".toHttpUrl(), "node",
                "e30.eyJleHAiOjF9.signature", object : okhttp3.WebSocketListener() {})
        }
    }
}
