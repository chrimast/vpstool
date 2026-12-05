package com.sekusarisu.yanami.data.remote

import okhttp3.HttpUrl

internal object MonitorTurnstile {
    enum class Purpose { LOGIN, GLOBAL }

    class Challenge(base: HttpUrl, val purpose: Purpose) {
        val page = requireNotNull(base.resolve("verify/turnstile"))
        val origin = requireNotNull(base.resolve("/"))

        init {
            require(origin.isHttps)
        }

        fun matches(url: String?): Boolean = page.toString() == url
    }

    class Callback(private val challenge: Challenge) {
        private var ready = false
        private var completed = false

        fun receive(url: String?, message: String?): String? {
            if (completed || !challenge.matches(url)) return null
            if (message == "ready") ready = true
            if (!ready) return null
            return result(message)?.also { completed = true }
        }
    }

    fun isToken(token: String): Boolean = token.length in 1..2048 && token.all { it in '!'..'~' }

    fun result(message: String?): String? = message?.takeIf { it.startsWith("token:") }
        ?.removePrefix("token:")?.takeIf(::isToken)

    fun rejected(status: Int? = null): MonitorAdminException =
        MonitorAdminException(status, MonitorAdminException.Reason.TURNSTILE)
}
