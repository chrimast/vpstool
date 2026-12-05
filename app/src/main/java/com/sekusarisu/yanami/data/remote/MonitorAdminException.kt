package com.sekusarisu.yanami.data.remote

import java.io.IOException

internal class MonitorAdminException(
    val status: Int? = null,
    val reason: Reason? = null,
    cause: IOException? = null
) : IOException(if (status == null) "Invalid monitor admin response" else "HTTP $status", cause) {
    enum class Reason { TWO_FACTOR, TURNSTILE, EDGE_CHALLENGE, HTML_CHALLENGE, CLIENT_LIST }
}
