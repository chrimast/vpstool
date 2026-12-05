package com.sekusarisu.yanami.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class ServerType {
    KOMARI,
    CF_MONITOR
}