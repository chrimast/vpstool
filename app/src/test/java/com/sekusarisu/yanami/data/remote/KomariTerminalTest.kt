package com.sekusarisu.yanami.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KomariTerminalTest {
    @Test fun officialRoutePreservesBasePathAndOrigin() {
        val endpoint = buildKomariTerminalEndpoint("https://panel.example:8443/monitor/", "node-123")
        assertEquals("/monitor/api/admin/client/node-123/terminal", endpoint.path)
        assertEquals("https://panel.example:8443", endpoint.origin)
    }

    @Test fun officialTerminalWaitsForAgentReady() {
        assertEquals(KomariTerminalControl.IGNORE, komariTerminalControl("""{"type":"assigned","request_id":"xyz"}"""))
        assertEquals(KomariTerminalControl.READY, komariTerminalControl("""{"type":"ready"}"""))
        assertEquals(KomariTerminalControl.ABORT, komariTerminalControl("""{"type":"abort"}"""))
        assertEquals(KomariTerminalControl.TERMINATE, komariTerminalControl("""{"type":"terminate"}"""))
        assertEquals(KomariTerminalControl.IGNORE, komariTerminalControl("""{"type":"future"}"""))
    }

    @Test fun nodeIdCannotChangeWebSocketRoute() {
        val error = runCatching {
            buildKomariTerminalEndpoint("https://panel.example", "../other?x=1")
        }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }
}
