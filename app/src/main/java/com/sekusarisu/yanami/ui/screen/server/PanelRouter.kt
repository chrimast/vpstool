package com.sekusarisu.yanami.ui.screen.server

import cafe.adriel.voyager.core.screen.Screen
import com.sekusarisu.yanami.domain.model.ServerInstance
import com.sekusarisu.yanami.ui.screen.nodelist.NodeListScreen

internal fun panelScreen(server: ServerInstance): Screen =
    NodeListScreen()
