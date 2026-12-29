package com.scamguard.app

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.telecom.Call
import android.telecom.CallScreeningService
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.scamguard.core.ActiveCall
import com.scamguard.core.CallerId

fun startMonitor(c: Context) {
    runCatching { c.startForegroundService(Intent(c, LiteService::class.java)) }
}

/**
 * Lite version: does not ask for notification access. It only learns that the phone is in a call, from the
 * audio state. For phone calls the number comes from [NumberScreen]; for internet calls the caller is unknown.
 */
class LiteService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var w: Watcher
    private lateinit var audio: AudioManager
    private var mode = AudioManager.MODE_NORMAL
    private var stopListening: () -> Unit = {}

    private val slowPoll = object : Runnable { override fun run() { onMode(audio.mode); main.postDelayed(this, 5000) } }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val c = localized()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("on", c.getString(R.string.ch_on), NotificationManager.IMPORTANCE_MIN))
        val n = NotificationCompat.Builder(this, "on").setSmallIcon(R.drawable.ic_shield).setContentTitle(c.getString(R.string.lite_on))
            .setOngoing(true).setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()
        ServiceCompat.startForeground(this, 9, n, if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        audio = getSystemService(AudioManager::class.java)
        w = Watcher(this); w.start()
        if (Build.VERSION.SDK_INT >= 31) {
            val l = AudioManager.OnModeChangedListener { onMode(it) }
            audio.addOnModeChangedListener(mainExecutor, l)
            stopListening = { audio.removeOnModeChangedListener(l) }
            onMode(audio.mode)
        } else main.post(slowPoll)
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY

    override fun onDestroy() {
        stopListening(); main.removeCallbacksAndMessages(null)
        w.disconnected(); w.close(); super.onDestroy()
    }

    private fun onMode(m: Int) {
        if (m == mode) return
        mode = m
        main.removeCallbacks(end)
        val phone = m == AudioManager.MODE_IN_CALL
        if (!phone && m != AudioManager.MODE_IN_COMMUNICATION) { main.postDelayed(end, 3000); return } // may be a brief switch
        if (!Store.monitoring || GuardState.live.value.call != null) return
        val now = System.currentTimeMillis()
        if (phone) {
            val number = NumberScreen.recent(now)
            // No number reported means a saved contact or no access. Do not alarm on ordinary phone calls.
            val stranger = number != null && w.stranger(number)
            w.setCall(ActiveCall(CallerId.key(number.orEmpty()), stranger, false, now), number.orEmpty())
        } else w.setCall(ActiveCall("", unknown = true, video = true, start = now), "", unsure = true)
    }

    private val end = Runnable { w.endCall() }
}

/** Told the number of phone calls by Android. Always lets the call through. */
class NumberScreen : CallScreeningService() {
    companion object {
        private var number: String? = null
        private var at = 0L
        fun recent(now: Long) = number?.takeIf { now - at < 120_000 }
    }
    override fun onScreenCall(d: Call.Details) {
        number = d.handle?.schemeSpecificPart; at = System.currentTimeMillis()
        if (Build.VERSION.SDK_INT < 29 || d.callDirection == Call.Details.DIRECTION_INCOMING) respondToCall(d, CallResponse.Builder().build())
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { if (Store.introDone) startMonitor(c) }
}
