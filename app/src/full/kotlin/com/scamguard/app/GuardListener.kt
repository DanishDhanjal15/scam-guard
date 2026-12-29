package com.scamguard.app

import android.app.Notification
import android.content.ComponentName
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import com.scamguard.core.*

/** Full version: reads call and message notifications. Android keeps a listener bound, so no permanent notification is needed. */
class GuardListener : NotificationListenerService() {
    private companion object {
        private val CALL_APPS = setOf(
            "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.thoughtcrime.securesms",
            "com.google.android.apps.tachyon", "com.google.android.dialer", "com.android.dialer",
            "com.android.incallui", "com.samsung.android.incallui", "com.truecaller", "com.android.server.telecom")
        private val CHAT_APPS = setOf(
            "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.thoughtcrime.securesms",
            "com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.mms", "com.truecaller")
        private val MISSED = Regex("(?i)missed|मिस्ड|छूटी|छूटा|मिस कॉल")
        private val VIDEO = Regex("(?i)video|वीडियो|विडियो")
    }

    private val main = Handler(Looper.getMainLooper())
    private class Session(val pkg: String, val title: String, var video: Boolean, var start: Long?, val keys: MutableSet<String>)
    private var session: Session? = null
    private lateinit var w: Watcher

    override fun onCreate() {
        super.onCreate()
        w = Watcher(this)
        w.beforePoll = { session?.let { if (it.start == null && w.inCallAudio()) { it.start = System.currentTimeMillis(); publish() } } }
    }

    override fun onListenerConnected() {
        w.start()
        runCatching { activeNotifications }.getOrNull()?.forEach { if (isCall(it.notification)) onCall(it) }
    }

    override fun onListenerDisconnected() {
        session = null; w.waiting = false; w.disconnected()
        requestRebind(ComponentName(this, GuardListener::class.java))
    }

    override fun onDestroy() { main.removeCallbacksAndMessages(null); w.close(); super.onDestroy() }

    private fun publish() {
        val s = session ?: return
        val start = s.start
        w.waiting = start == null
        if (start == null) w.schedule()
        else w.setCall(ActiveCall(CallerId.key(s.title), w.stranger(s.title), s.video, start), s.title)
    }

    private fun finish() { session = null; w.waiting = false; w.endCall(); w.schedule() }

    // ---- notifications ----

    override fun onNotificationPosted(s: StatusBarNotification) {
        if (!Store.monitoring || s.packageName == packageName) return
        val n = s.notification
        val pkg = s.packageName
        val test = BuildConfig.DEBUG && pkg == Apps.TESTKIT
        if (pkg in AppRisk.remoteApps && n.flags and Notification.FLAG_ONGOING_EVENT != 0) {
            w.once("remote:$pkg", 10 * 60_000) { w.record(EventType.REMOTE_APP_ACTIVE, pkg) }
            return
        }
        val callApp = test || pkg in CALL_APPS || pkg == getSystemService(TelecomManager::class.java).defaultDialerPackage
        if (callApp && isCall(n)) { onCall(s); return }
        if (callApp && onMissed(s)) return
        if (test || pkg in CHAT_APPS || pkg == Telephony.Sms.getDefaultSmsPackage(this)) onMessage(s)
    }

    override fun onNotificationRemoved(s: StatusBarNotification) {
        val cur = session ?: return
        cur.keys.remove(s.key)
        // Apps swap the ringing notification for the in-call one, so wait briefly before ending.
        if (cur.keys.isEmpty()) main.postDelayed({ if (session === cur && cur.keys.isEmpty()) finish() }, 3000)
    }

    private fun isCall(n: Notification) = n.category == Notification.CATEGORY_CALL && n.flags and Notification.FLAG_GROUP_SUMMARY == 0
    private fun Notification.str(k: String) = extras.getCharSequence(k)?.toString().orEmpty()

    /**
     * Android 15+ replaces the title with the app's name and blanks the text when it thinks a notification
     * holds a one-time code. A caller shown as a phone number triggers this; a saved name does not.
     */
    private fun hidden(s: StatusBarNotification) = Build.VERSION.SDK_INT >= 35 &&
        s.notification.str(Notification.EXTRA_TITLE).let { it.isNotBlank() && it == Apps.label(this, s.packageName) }

    private fun onCall(s: StatusBarNotification) {
        val n = s.notification
        val hidden = hidden(s)
        // Empty title: a stranger whose identity we were not given, so it is never matched across calls.
        val title = if (hidden) "" else n.str(Notification.EXTRA_TITLE)
        val chrono = n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
        val answered = chrono || n.extras.getInt("android.callType") == 2 || w.inCallAudio() ||
            (hidden && n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        val now = System.currentTimeMillis()
        // The chronometer base is the true start of the call, useful if we were restarted midway.
        val began = if ((chrono || hidden) && n.`when` in (now - 24 * 3_600_000L)..now) n.`when` else now
        var cur = session
        if (cur != null && (cur.pkg != s.packageName || CallerId.key(cur.title) != CallerId.key(title)) && answered) { finish(); cur = null }
        if (cur == null) { cur = Session(s.packageName, title, false, null, mutableSetOf()); session = cur }
        cur.keys += s.key
        if (VIDEO.containsMatchIn(n.str(Notification.EXTRA_TEXT) + " " + title)) cur.video = true
        // "Video call" is hidden too. In chat apps assume video, the riskier case with the shorter limit.
        if (hidden && s.packageName != getSystemService(TelecomManager::class.java).defaultDialerPackage) cur.video = true
        if (answered && cur.start == null) cur.start = began
        publish()
    }

    private fun onMissed(s: StatusBarNotification): Boolean {
        val n = s.notification
        val title = n.str(Notification.EXTRA_TITLE); val text = n.str(Notification.EXTRA_TEXT)
        val hit = n.category == "missed_call" || MISSED.containsMatchIn(title) || (MISSED.containsMatchIn(text) && text.length < 40)
        if (!hit) return false
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return true
        val who = if (MISSED.containsMatchIn(title)) text else title
        if (who.isNotBlank() && !w.stranger(who))
            w.once("missed:${s.key}:${n.`when`}:$text", 60_000) { w.record(EventType.MISSED_KNOWN_CALL, CallerId.key(who), who) }
        return true
    }

    private fun onMessage(s: StatusBarNotification) {
        val n = s.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0 || n.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        if (hidden(s)) { if (!Store.hiddenSeen) Store.hiddenSeen = true; return }
        val from = n.str(Notification.EXTRA_TITLE)
        val text = n.str(Notification.EXTRA_BIG_TEXT).ifBlank { n.str(Notification.EXTRA_TEXT) }
        if (text.length < 8) return
        val r = TextAnalyzer.analyze(text)
        val stranger = w.stranger(from)
        // From saved people only the clearly dangerous asks count: their account may be hijacked.
        val hard = r.flags.any { it == TextFlag.OTP_REQUEST || it == TextFlag.REMOTE_ACCESS || it == TextFlag.APK_FILE }
        // The message text itself is never stored, only which warning signs were found.
        w.once("msg:${text.hashCode()}", 10 * 60_000) {
            if (r.verdict == Verdict.SCAM_SIGNS && (stranger || hard)) {
                w.record(EventType.SCAM_MESSAGE, from, r.flags.joinToString(",") { it.name })
                val c = localized()
                Notify.show(this, 2, c.getString(R.string.n_message), c.getString(R.string.n_message_text, from, r.flags.joinToString(", ") { c.getString(it.label()) }), true)
            }
            if (TextFlag.SECRECY in r.flags && stranger) w.record(EventType.SECRECY_MESSAGE, from)
        }
    }
}
