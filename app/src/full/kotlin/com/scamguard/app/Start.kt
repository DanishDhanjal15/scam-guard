package com.scamguard.app

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
import android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
import android.content.pm.PackageManager.DONT_KILL_APP
import android.os.Handler
import android.os.Looper

private val main = Handler(Looper.getMainLooper())

/**
 * Android starts the listener by itself, but Xiaomi without Autostart leaves it stopped after an update or a kill.
 * Switching the component off and on makes Android bind it again; the person's permission is kept.
 */
fun startMonitor(c: Context) {
    val app = c.applicationContext
    main.removeCallbacksAndMessages(null)
    main.postDelayed({
        if (GuardState.live.value.connected || !Access.NOTIFICATIONS.granted(app)) return@postDelayed
        val listener = ComponentName(app, GuardListener::class.java)
        runCatching {
            app.packageManager.setComponentEnabledSetting(listener, COMPONENT_ENABLED_STATE_DISABLED, DONT_KILL_APP)
            app.packageManager.setComponentEnabledSetting(listener, COMPONENT_ENABLED_STATE_ENABLED, DONT_KILL_APP)
        }
    }, 1500) // a normal start connects within this time
}
