package com.sekusarisu.yanami.ui.screen.server

import com.sekusarisu.yanami.data.remote.PublicMonitorMetrics
import com.sekusarisu.yanami.data.remote.PublicMonitorNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CfMonitorNavigationTest {
    @Test
    fun `back closes selected detail before exiting the dashboard`() {
        var selected: PublicMonitorNode? = PublicMonitorNode(
            id = "node-1", name = "Node 1", region = "", os = "", online = true, metrics = PublicMonitorMetrics()
        )
        var exits = 0
        val back = { cfMonitorBack(selected, onCloseDetail = { selected = null }, onExit = { exits++ }) }

        back()
        assertNull(selected)
        assertEquals(0, exits)

        back()
        assertEquals(1, exits)
    }
}