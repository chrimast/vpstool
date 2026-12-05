package com.sekusarisu.yanami

import org.junit.Test

import org.junit.Assert.*

/**
 * Example local unit test, which will execute on the development machine (host).
 *
 * See [testing documentation](http://d.android.com/tools/testing).
 */
class ExampleUnitTest {
    @Test
    fun komariInstallSourcesAreOfficialOnAllPlatforms() {
        val source =
                java.io.File(
                                "src/main/java/com/sekusarisu/yanami/ui/screen/client/ClientInstallCommandDialog.kt"
                        )
                        .readText()
        val official = "https://raw.githubusercontent.com/komari-monitor/komari-agent/refs/heads/main"
        assertTrue(source.contains("wget -qO- $official/install.sh"))
        assertTrue(source.contains("iwr '$official/install.ps1'"))
        assertTrue(source.contains("curl -sL $official/install.sh"))
    }

    @Test
    fun komariTerminalDoesNotRequestARemoteSessionTicket() {
        val sourceRoot = java.io.File("src/main/java/com/sekusarisu/yanami")
        val viewModel = sourceRoot.resolve("ui/screen/terminal/SshTerminalViewModel.kt").readText()
        assertFalse(viewModel.contains("createRemoteSession"))
    }

    @Test
    fun nodeListExpandedViewIsPersisted() {
        val preferences =
                java.io.File(
                                "src/main/java/com/sekusarisu/yanami/data/local/preferences/UserPreferencesRepository.kt"
                        )
                        .readText()
        val viewModel =
                java.io.File(
                                "src/main/java/com/sekusarisu/yanami/ui/screen/nodelist/NodeListViewModel.kt"
                        )
                        .readText()
        val screen =
                java.io.File(
                                "src/main/java/com/sekusarisu/yanami/ui/screen/nodelist/NodeListScreen.kt"
                        )
                        .readText()

        assertTrue(preferences.contains("node_list_expanded"))
        assertTrue(preferences.contains("setNodeListExpanded"))
        assertTrue(viewModel.contains("nodeListExpanded.collect"))
        assertTrue(viewModel.contains("setNodeListExpanded"))
        assertFalse(screen.contains("var isAllExpanded by remember"))
    }

    @Test
    fun addition_isCorrect() {
        assertEquals(4, 2 + 2)
    }
}