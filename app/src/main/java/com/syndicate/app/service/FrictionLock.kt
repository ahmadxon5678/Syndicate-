package com.syndicate.app.service

import android.app.AppOpsManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.provider.Settings
import com.syndicate.app.data.repository.SyndicateRepository

/** Permission checks and on/off control for the friction lock (BlockerService). */
object FrictionLock {

    @Suppress("DEPRECATION")
    fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun hasOverlayPermission(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun permissionsGranted(context: Context): Boolean =
        hasUsageAccess(context) && hasOverlayPermission(context)

    /** Turns the lock on and starts BlockerService. Returns false if a required permission is missing. */
    fun enable(context: Context): Boolean {
        if (!permissionsGranted(context)) return false
        SyndicateRepository.setLockEnabled(true)
        BlockerService.start(context)
        return true
    }

    fun disable(context: Context) {
        SyndicateRepository.setLockEnabled(false)
        BlockerService.stop(context)
    }
}
