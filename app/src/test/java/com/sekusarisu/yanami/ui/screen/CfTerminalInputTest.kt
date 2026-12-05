package com.sekusarisu.yanami.ui.screen

import com.sekusarisu.yanami.data.remote.MonitorTerminal
import com.sekusarisu.yanami.ui.screen.server.cfTerminalInput
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class CfTerminalInputTest {
    @Test
    fun nativeKeyboardBytesBecomeCfJsonTextOnlyAfterReady() {
        val frames = mutableListOf<String>()
        val protocol = MonitorTerminal.Protocol(send = { frames.add(it) }, output = {})
        val unicode = "显示".encodeToByteArray()
        protocol.input(cfTerminalInput(unicode, ctrl = false, alt = false))
        assertEquals(emptyList<String>(), frames)

        protocol.receive("""{"type":"agent_online"}""")
        protocol.receive("""{"type":"ready"}""")
        protocol.input(cfTerminalInput(unicode, ctrl = false, alt = false))
        protocol.input(cfTerminalInput(byteArrayOf(99), ctrl = true, alt = false))
        protocol.input(cfTerminalInput(unicode, ctrl = false, alt = true))
        protocol.input(cfTerminalInput("\u001bOA".encodeToByteArray(), ctrl = false, alt = false))

        val input = frames.drop(2).map { Json.parseToJsonElement(it).jsonObject }
        assertEquals(List(4) { "input" }, input.map { it.getValue("type").jsonPrimitive.content })
        assertEquals(listOf("显示", "\u0003", "\u001b显示", "\u001bOA"), input.map { it.getValue("data").jsonPrimitive.content })
    }
}
