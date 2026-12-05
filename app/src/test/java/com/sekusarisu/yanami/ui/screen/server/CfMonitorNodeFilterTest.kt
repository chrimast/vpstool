package com.sekusarisu.yanami.ui.screen.server

import com.sekusarisu.yanami.data.remote.PublicMonitorMetrics
import com.sekusarisu.yanami.data.remote.PublicMonitorNode
import com.sekusarisu.yanami.ui.screen.nodelist.NodeListContract.StatusFilter
import org.junit.Assert.assertEquals
import org.junit.Test

class CfMonitorNodeFilterTest {
    private val frankfurt = PublicMonitorNode("1", "Edge Alpha", "Frankfurt", "Debian", true, PublicMonitorMetrics())
    private val paris = PublicMonitorNode("2", "Edge Beta", "Paris", "Ubuntu", false, PublicMonitorMetrics())
    private val unlabelled = PublicMonitorNode("3", "Core", "", "", true, PublicMonitorMetrics())
    private val nodes = listOf(paris, frankfurt, unlabelled)

    @Test
    fun `blank search with all statuses preserves server order`() {
        assertEquals(nodes, filterCfMonitorNodes(nodes, "  ", StatusFilter.ALL))
    }

    @Test
    fun `search matches name region or OS ignoring case and outer spaces`() {
        assertEquals(listOf(frankfurt), filterCfMonitorNodes(nodes, "  ALPHA  ", StatusFilter.ALL))
        assertEquals(listOf(paris), filterCfMonitorNodes(nodes, "pArIs", StatusFilter.ALL))
        assertEquals(listOf(frankfurt), filterCfMonitorNodes(nodes, "DEBIAN", StatusFilter.ALL))
    }

    @Test
    fun `online and offline filters narrow the search results`() {
        assertEquals(listOf(frankfurt), filterCfMonitorNodes(nodes, "edge", StatusFilter.ONLINE))
        assertEquals(listOf(paris), filterCfMonitorNodes(nodes, "edge", StatusFilter.OFFLINE))
        assertEquals(emptyList<PublicMonitorNode>(), filterCfMonitorNodes(nodes, "Paris", StatusFilter.ONLINE))
    }
}