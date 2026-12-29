package com.scamguard.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.VibrationEffect
import android.os.Vibrator
import android.service.quicksettings.TileService
import android.telephony.SmsManager
import androidx.core.app.NotificationCompat
import com.scamguard.core.Assessment
import com.scamguard.core.EventType
import com.scamguard.core.GuardEvent
import com.scamguard.core.Level
import com.scamguard.core.Reason
import com.scamguard.core.Signal
import java.util.concurrent.TimeUnit

fun Context.explain(s: Signal): String = when (s.reason) {
    Reason.SCAM_MESSAGE -> getString(R.string.r_scam_message)
    Reason.SECRECY_MESSAGE -> getString(R.string.r_secrecy)
    Reason.LONG_UNKNOWN_CALL -> getString(if (GuardState.live.value.unsure) R.string.r_long_unsure else R.string.r_long_call, s.value)
    Reason.VERY_LONG_UNKNOWN_CALL -> getString(R.string.r_very_long)
    Reason.MISSED_FAMILY -> getString(R.string.r_missed, s.value)
    Reason.REPEAT_CALLER -> getString(R.string.r_repeat, s.value)
    Reason.REMOTE_APP -> getString(R.string.r_remote)
    Reason.RISKY_APP -> getString(R.string.r_risky_app)
    Reason.ACCESSIBILITY -> getString(R.string.r_accessibility)
    Reason.MONEY_APP_DURING_CALL -> getString(R.string.r_money_call)
    Reason.MONEY_APP_AFTER_CALL -> getString(R.string.r_money_after)
}

object Notify {
    private const val WATCH = "watch"
    private const val DANGER = "danger"

    fun createChannels(ctx: Context) {
        val c = ctx.localized()
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            NotificationChannel(WATCH, c.getString(R.string.ch_watch), NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(DANGER, c.getString(R.string.ch_danger), NotificationManager.IMPORTANCE_HIGH),
        ))
    }

    fun show(ctx: Context, id: Int, title: String, text: String, urgent: Boolean) {
        if (!Access.ALERTS.granted(ctx)) return
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, if (urgent) DANGER else WATCH)
            .setSmallIcon(R.drawable.ic_shield).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(if (urgent) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open).setAutoCancel(true).build()
        ctx.getSystemService(NotificationManager::class.java).notify(id, n)
    }

    fun level(ctx: Context, a: Assessment) {
        val c = ctx.localized()
        val title = c.getString(when (a.level) {
            Level.EMERGENCY -> R.string.n_emergency; Level.DANGER -> R.string.n_danger; else -> R.string.n_watch
        })
        show(ctx, 1, title, a.signals.joinToString("\n") { c.explain(it) }, a.level >= Level.DANGER)
    }
}

object FamilyAlert {
    private val COOLDOWN = TimeUnit.MINUTES.toMillis(30)

    /** Automatic alert: at most one per half hour, unless the danger has grown since the last one. */
    fun auto(ctx: Context, a: Assessment) {
        if (!Store.autoAlert || Store.contacts.isEmpty() || a.level < Level.DANGER) return
        val now = System.currentTimeMillis()
        val last = runCatching { Level.valueOf(Store.lastAlertLevel) }.getOrDefault(Level.SAFE)
        if (now - Store.lastAlertAt < COOLDOWN && a.level <= last) return
        Store.lastAlertAt = now; Store.lastAlertLevel = a.level.name
        val c = ctx.localized()
        val why = a.signals.take(3).joinToString("; ") { c.explain(it) }
        send(ctx, c.getString(R.string.sms_auto, owner(c), why), a.level.name)
    }

    /** Pressed by the person. No screen, no sound: only a short vibration. */
    fun silentSos(ctx: Context): Boolean {
        Store.add(GuardEvent(EventType.SOS_PRESSED, System.currentTimeMillis()))
        val c = ctx.localized()
        val ok = send(ctx, c.getString(R.string.sms_sos, owner(c)), "SOS")
        val v = ctx.getSystemService(Vibrator::class.java)
        // One short buzz: sending. Two long buzzes: it could not be sent.
        v.vibrate(if (ok) VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE)
            else VibrationEffect.createWaveform(longArrayOf(0, 350, 200, 350), -1))
        return ok
    }

    private fun owner(c: Context) = Store.ownerName.ifBlank { c.getString(R.string.sms_owner_default) }

    private fun send(ctx: Context, text: String, kind: String): Boolean {
        val to = Store.contacts
        if (to.isEmpty() || !Access.SMS.granted(ctx)) {
            Store.add(GuardEvent(EventType.ALERT_FAILED, System.currentTimeMillis(), detail = if (to.isEmpty()) "NO_CONTACT" else "NO_PERMISSION"))
            return false
        }
        @Suppress("DEPRECATION")
        val sms = (if (android.os.Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java) else SmsManager.getDefault())
        var any = false
        for (t in to) {
            runCatching {
                val parts = sms.divideMessage(text)
                // Only the last part reports back, so each contact gives one timeline entry.
                val done = PendingIntent.getBroadcast(ctx, 0,
                    Intent(ctx, SmsResultReceiver::class.java).setData(Uri.fromParts("sms", t.phone, System.nanoTime().toString()))
                        .putExtra("name", t.name).putExtra("kind", kind),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
                val sent = ArrayList<PendingIntent?>(List(parts.size) { if (it == parts.size - 1) done else null })
                sms.sendMultipartTextMessage(t.phone, null, parts, sent, null)
                any = true
            }.onFailure {
                Store.add(GuardEvent(EventType.ALERT_FAILED, System.currentTimeMillis(), t.name, "ERROR"))
            }
        }
        return any
    }
}

class SmsResultReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val ok = resultCode == android.app.Activity.RESULT_OK
        Store.add(GuardEvent(if (ok) EventType.ALERT_SENT else EventType.ALERT_FAILED, System.currentTimeMillis(),
            i.getStringExtra("name").orEmpty(), if (ok) i.getStringExtra("kind").orEmpty() else "NETWORK"))
    }
}

/** Quick Settings button with a neutral name, reachable without opening the app. */
class SosTile : TileService() {
    override fun onStartListening() {
        qsTile?.apply { state = android.service.quicksettings.Tile.STATE_INACTIVE; label = getString(R.string.tile_label); updateTile() }
    }
    override fun onClick() { FamilyAlert.silentSos(applicationContext) }
}
