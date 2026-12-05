package com.sekusarisu.yanami.data.remote

import java.io.IOException
import java.security.SecureRandom
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal enum class MonitorTurnstileMode { OFF, LOGIN, GLOBAL }

internal data class MonitorAccountStatus(
    val username: String?,
    val passwordConfigured: Boolean,
    val publicDashboard: Boolean,
    val turnstile: MonitorTurnstileMode
) {
    companion object {
        fun from(reply: JsonObject): MonitorAccountStatus {
            val settings = reply["settings"] as? JsonObject ?: throw MonitorAdminException()
            fun flag(key: String, default: Boolean? = null): Boolean = when (settings[key]) {
                JsonPrimitive(true), JsonPrimitive("true") -> true
                JsonPrimitive(false), JsonPrimitive("false") -> false
                null -> default ?: throw MonitorAdminException()
                else -> throw MonitorAdminException()
            }
            val username = (settings["username"] as? JsonPrimitive)
                ?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }
            val globalTurnstile = flag("turnstile_enabled", false)
            val loginTurnstile = flag("turnstile_login_enabled", false)
            return MonitorAccountStatus(username, flag("password_configured"), flag("is_public"), when {
                globalTurnstile -> MonitorTurnstileMode.GLOBAL
                loginTurnstile -> MonitorTurnstileMode.LOGIN
                else -> MonitorTurnstileMode.OFF
            })
        }
    }
}

internal class MonitorAccountReauthException(cause: IOException) : IOException("Account reauthentication failed", cause)
internal class MonitorAccountStaleException : IOException("Account settings changed")

internal sealed interface MonitorAccountChange {
    class Credentials(val username: String, val newPassword: String) : MonitorAccountChange
    data object MakePrivate : MonitorAccountChange
    data object RotateSessions : MonitorAccountChange

    fun patch(current: MonitorAccountStatus, loginUsername: String): JsonObject = buildJsonObject {
        when (val change = this@MonitorAccountChange) {
            is Credentials -> {
                require(change.username.isNotBlank() && change.username == change.username.trim())
                require(change.newPassword.isEmpty() || change.newPassword.isNotBlank())
                val unchangedUser = current.username ?: loginUsername
                if (change.username != unchangedUser) put("username", change.username)
                if (change.newPassword.isNotEmpty()) put("password", change.newPassword)
                require(current.passwordConfigured || change.newPassword.isNotEmpty())
            }
            MakePrivate -> {
                require(current.passwordConfigured && current.publicDashboard)
                put("is_public", "false")
            }
            RotateSessions -> {
                require(current.passwordConfigured)
                val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
                val digits = "0123456789abcdef"
                put("jwt_secret", buildString(64) {
                    bytes.forEach { byte ->
                        val value = byte.toInt() and 0xff
                        append(digits[value ushr 4])
                        append(digits[value and 0xf])
                    }
                })
            }
        }
    }.also { require(it.isNotEmpty()) }
}
