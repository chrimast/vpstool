package com.sekusarisu.yanami.ui.screen.client

import android.content.Context
import com.sekusarisu.yanami.R
import com.sekusarisu.yanami.data.remote.PublicMonitorHttpException

internal fun Context.cfClientError(error: Throwable): String = getString(
    if (error is IllegalArgumentException) R.string.cf_monitor_admin_invalid
    else when ((error as? PublicMonitorHttpException)?.statusCode) {
        400, 422 -> R.string.cf_monitor_admin_invalid
        401 -> R.string.cf_monitor_admin_account_required
        403 -> R.string.cf_monitor_admin_denied
        404 -> R.string.cf_monitor_admin_missing
        else -> R.string.cf_monitor_admin_failed
    }
)
