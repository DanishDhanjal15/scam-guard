package com.scamguard.app

import android.Manifest
import android.app.AppOpsManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat

/** The permissions the app works with, each checked live and never assumed. */
enum class Access(val title: Int, val why: Int, val runtime: String? = null) {
    NOTIFICATIONS(R.string.acc_listen, R.string.acc_listen_why),
    USAGE(R.string.acc_usage, R.string.acc_usage_why),
    OVERLAY(R.string.acc_overlay, R.string.acc_overlay_why),
    ALERTS(R.string.acc_alerts, R.string.acc_alerts_why, "android.permission.POST_NOTIFICATIONS"),
    SMS(R.string.acc_sms, R.string.acc_sms_why, Manifest.permission.SEND_SMS),
    CONTACTS(R.string.acc_contacts, R.string.acc_contacts_why, Manifest.permission.READ_CONTACTS),
    CALL_SCREEN(R.string.acc_calls, R.string.acc_calls_why);

    companion object {
        val used = entries.filter {
            when (it) { NOTIFICATIONS -> !BuildConfig.LITE; CALL_SCREEN -> BuildConfig.LITE && Build.VERSION.SDK_INT >= 29; else -> true }
        }
    }

    fun granted(c: Context): Boolean = when (this) {
        NOTIFICATIONS -> c.packageName in NotificationManagerCompat.getEnabledListenerPackages(c)
        USAGE -> {
            val ops = c.getSystemService(AppOpsManager::class.java)
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
        }
        OVERLAY -> Settings.canDrawOverlays(c)
        ALERTS -> NotificationManagerCompat.from(c).areNotificationsEnabled()
        CALL_SCREEN -> Build.VERSION.SDK_INT >= 29 && c.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
        SMS, CONTACTS -> c.checkSelfPermission(runtime!!) == PackageManager.PERMISSION_GRANTED
    }

    /** Settings screen for special access; also the fallback when a runtime request was refused for good. */
    fun settings(c: Context): Intent {
        val app = Uri.parse("package:${c.packageName}")
        return when (this) {
            NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= 30)
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(c.packageName, "com.scamguard.app.GuardListener").flattenToString())
            else Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            USAGE -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, app)
            else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)
        }
    }

    val essential get() = this == NOTIFICATIONS || this == USAGE || this == OVERLAY
}
