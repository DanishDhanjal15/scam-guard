package com.scamguard.app

import android.app.Notification
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.ContactsContract
import android.provider.Settings
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import com.scamguard.core.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.TimeZone

data class LiveState(val call: ActiveCall? = null, val caller: String = "", val connected: Boolean = false)

/**
 * The always-on part. Android keeps a notification listener bound, so no permanent notification or
 * wake-lock is needed. Which app is in front is polled only around a call from a stranger.
 */
class GuardListener : NotificationListenerService() {
    companion object {
        val live = MutableStateFlow(LiveState())
        private var passes = mutableMapOf<String, Long>()
        /** The person chose to continue: do not interrupt that app again for ten minutes. */
        fun pass(pkg: String) { passes[pkg] = System.currentTimeMillis() + 10 * 60_000 }

        fun engine() = if (Store.fastTest) RiskEngine(Thresholds(20_000, 30_000, 60_000, 10_000, 3_000, 30_000)) else RiskEngine()

        fun assess(now: Long = System.currentTimeMillis()): Assessment = engine().assess(
            Store.events(now - 8 * 86_400_000L), live.value.call, now, Store.trustedCallers,
            TimeZone.getDefault().getOffset(now).toLong())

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
    private class Session(val pkg: String, var title: String, var video: Boolean, var start: Long?, var keys: MutableSet<String>)
    private var session: Session? = null
    private var pollUntil = 0L
    private var front = ""
    private var lastUsageQuery = 0L
    private val moneySeen = mutableMapOf<String, Long>()
    private val recent = LinkedHashMap<String, Long>()
    private var notified = Level.SAFE
    private var registered = false

    private val packages = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (!i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) i.data?.schemeSpecificPart?.let { newApp(it) }
        }
    }
    private val accessibility = object : ContentObserver(main) {
        override fun onChange(self: Boolean) = checkAccessibility()
    }
    private val tick = object : Runnable {
        override fun run() { poll(); schedule() }
    }

    override fun onListenerConnected() {
        live.value = live.value.copy(connected = true)
        Store.add(GuardEvent(EventType.MONITORING_STARTED, System.currentTimeMillis()))
        notified = assess().level // do not repeat old news after a restart
        if (!registered) {
            registerReceiver(packages, IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") })
            contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, accessibility)
            registered = true
        }
        catchUpApps(); checkAccessibility()
        runCatching { activeNotifications }.getOrNull()?.forEach { if (isCall(it.notification)) onCall(it) }
    }

    override fun onListenerDisconnected() {
        endCall()
        live.value = LiveState()
        Store.add(GuardEvent(EventType.MONITORING_STOPPED, System.currentTimeMillis()))
        val c = localized()
        Notify.show(this, 5, c.getString(R.string.n_stopped), c.getString(R.string.n_stopped_text), true)
        requestRebind(ComponentName(this, GuardListener::class.java))
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        if (registered) { unregisterReceiver(packages); contentResolver.unregisterContentObserver(accessibility); registered = false }
        super.onDestroy()
    }

    // ---- notifications ----

    override fun onNotificationPosted(s: StatusBarNotification) {
        if (!Store.monitoring || s.packageName == packageName) return
        val n = s.notification
        val pkg = s.packageName
        val test = BuildConfig.DEBUG && pkg == Apps.TESTKIT
        if (pkg in AppRisk.remoteApps && n.flags and Notification.FLAG_ONGOING_EVENT != 0) {
            once("remote:$pkg", 10 * 60_000) { record(EventType.REMOTE_APP_ACTIVE, pkg) }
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
        if (cur.keys.isEmpty()) main.postDelayed({ if (session === cur && cur.keys.isEmpty()) endCall() }, 3000)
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
        val answered = chrono || n.extras.getInt("android.callType") == 2 || inCallAudio() ||
            (hidden && n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        val now = System.currentTimeMillis()
        // The chronometer base is the true start of the call, useful if we were restarted midway.
        val began = if ((chrono || hidden) && n.`when` in (now - 24 * 3_600_000L)..now) n.`when` else now
        var cur = session
        if (cur != null && (cur.pkg != s.packageName || CallerId.key(cur.title) != CallerId.key(title)) && answered) { endCall(); cur = null }
        if (cur == null) { cur = Session(s.packageName, title, false, null, mutableSetOf()); session = cur }
        cur.keys += s.key
        if (VIDEO.containsMatchIn(n.str(Notification.EXTRA_TEXT) + " " + title)) cur.video = true
        // "Video call" is hidden too. In chat apps assume video, the riskier case with the shorter limit.
        if (hidden && s.packageName != getSystemService(TelecomManager::class.java).defaultDialerPackage) cur.video = true
        if (answered && cur.start == null) cur.start = began
        publish(); schedule(); evaluate()
    }

    private fun inCallAudio() = getSystemService(AudioManager::class.java).mode.let {
        it == AudioManager.MODE_IN_CALL || it == AudioManager.MODE_IN_COMMUNICATION
    }

    private fun publish() {
        val s = session; val start = s?.start
        live.value = if (s == null || start == null) live.value.copy(call = null, caller = "")
        else live.value.copy(call = ActiveCall(CallerId.key(s.title), stranger(s.title), s.video, start), caller = s.title)
    }

    private fun endCall() {
        val s = session ?: return
        val call = live.value.call
        session = null
        if (call != null) {
            val now = System.currentTimeMillis()
            Store.add(GuardEvent(EventType.CALL_ENDED, now, call.key, s.title, call.start, call.unknown, call.video))
            if (call.unknown) pollUntil = now + (if (Store.fastTest) 30_000 else 30 * 60_000)
        }
        moneySeen.clear()
        publish(); evaluate(); schedule()
    }

    private fun onMissed(s: StatusBarNotification): Boolean {
        val n = s.notification
        val title = n.str(Notification.EXTRA_TITLE); val text = n.str(Notification.EXTRA_TEXT)
        val hit = n.category == "missed_call" || MISSED.containsMatchIn(title) || (MISSED.containsMatchIn(text) && text.length < 40)
        if (!hit) return false
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return true
        val who = if (MISSED.containsMatchIn(title)) text else title
        if (who.isNotBlank() && !stranger(who))
            once("missed:${s.key}:${n.`when`}:$text", 60_000) { record(EventType.MISSED_KNOWN_CALL, CallerId.key(who), who) }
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
        val stranger = stranger(from)
        // From saved people only the clearly dangerous asks count: their account may be hijacked.
        val hard = r.flags.any { it == TextFlag.OTP_REQUEST || it == TextFlag.REMOTE_ACCESS || it == TextFlag.APK_FILE }
        // The message text itself is never stored, only which warning signs were found.
        once("msg:${text.hashCode()}", 10 * 60_000) {
            if (r.verdict == Verdict.SCAM_SIGNS && (stranger || hard)) {
                record(EventType.SCAM_MESSAGE, from, r.flags.joinToString(",") { it.name })
                val c = localized()
                Notify.show(this, 2, c.getString(R.string.n_message), c.getString(R.string.n_message_text, from, r.flags.joinToString(", ") { c.getString(it.label()) }), true)
            }
            if (TextFlag.SECRECY in r.flags && stranger) record(EventType.SECRECY_MESSAGE, from)
        }
    }

    private fun stranger(title: String): Boolean {
        if (Store.contacts.any { it.name.equals(title.trim(), true) || CallerId.key(it.phone) == CallerId.key(title) }) return false
        return CallerId.isUnknown(title, inContacts(title))
    }

    private fun inContacts(title: String): Boolean? {
        if (!Access.CONTACTS.granted(this)) return null
        val number = CallerId.isUnknown(title, null) && title.any(Char::isDigit)
        return runCatching {
            if (number) contentResolver.query(Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(title)),
                arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)
            else contentResolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts._ID),
                "${ContactsContract.Contacts.DISPLAY_NAME_PRIMARY} = ? COLLATE NOCASE", arrayOf(title.trim()), null)
        }.getOrNull()?.use { it.count > 0 }
    }

    // ---- which app is in front ----

    private fun schedule() {
        main.removeCallbacks(tick)
        val now = System.currentTimeMillis()
        val waiting = session != null && session?.start == null
        val watching = live.value.call?.unknown == true || now < pollUntil
        if (Store.monitoring && (waiting || watching)) main.postDelayed(tick, 1000)
        else lastUsageQuery = 0
    }

    private fun poll() {
        val s = session
        if (s != null && s.start == null && inCallAudio()) { s.start = System.currentTimeMillis(); publish() }
        if (!getSystemService(PowerManager::class.java).isInteractive) return
        if (Access.USAGE.granted(this)) updateFront()
        val now = System.currentTimeMillis()
        if (front in AppRisk.remoteApps) once("remote:$front", 10 * 60_000) { record(EventType.REMOTE_APP_ACTIVE, front) }
        val moneyFront = Apps.isMoney(front) && !(BuildConfig.DEBUG && front == Apps.TESTKIT && frontClass != "${Apps.TESTKIT}.BankActivity")
        if (moneyFront && now - (moneySeen[front] ?: 0) > 10 * 60_000) {
            moneySeen[front] = now
            Store.add(GuardEvent(EventType.MONEY_APP_OPENED, now, front))
        }
        val a = evaluate()
        if (moneyFront && engine().shouldGuard(a) && (passes[front] ?: 0) < now) showGuard(front, a)
    }

    private var frontClass = ""
    private fun updateFront() {
        val now = System.currentTimeMillis()
        val from = if (lastUsageQuery == 0L) now - 10 * 60_000 else lastUsageQuery - 2000
        val ev = getSystemService(UsageStatsManager::class.java).queryEvents(from, now) ?: return
        lastUsageQuery = now
        val e = UsageEvents.Event()
        while (ev.getNextEvent(e)) {
            @Suppress("DEPRECATION")
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) { front = e.packageName; frontClass = e.className.orEmpty() }
        }
    }

    private fun showGuard(pkg: String, a: Assessment) {
        once("guard:$pkg", 3000) {
            Store.add(GuardEvent(EventType.GUARD_SHOWN, System.currentTimeMillis(), pkg))
            // Android lets an app open a screen from the background only with "display over other apps".
            if (Access.OVERLAY.granted(this)) startActivity(GuardActivity.intent(this, pkg, a))
        }
    }

    // ---- apps ----

    private fun catchUpApps() {
        val all = packageManager.getInstalledPackages(0).map { it.packageName }.toSet()
        val seen = Store.seenApps
        Store.seenApps = all
        if (seen.isNotEmpty()) (all - seen).forEach { newApp(it) }
    }

    private fun newApp(pkg: String) {
        Store.seenApps = Store.seenApps + pkg
        if (!Store.monitoring || pkg == packageName) return
        val r = Apps.check(this, pkg) ?: return
        if (r.level == Level.SAFE) return
        once("app:$pkg", 60_000) {
            record(EventType.RISKY_APP_INSTALLED, pkg, r.facts.label)
            val c = localized()
            Notify.show(this, 3, c.getString(R.string.n_app, r.facts.label), r.flags.joinToString(", ") { c.getString(it.label()) }, r.level >= Level.DANGER)
        }
    }

    private fun checkAccessibility() {
        val on = Apps.accessibility(this)
        val fresh = on - Store.seenAccessibility
        Store.seenAccessibility = on
        if (!Store.monitoring) return
        for (pkg in fresh) {
            val r = Apps.check(this, pkg) ?: continue
            if (AppFlag.NOT_FROM_STORE !in r.flags && AppFlag.REMOTE_CONTROL !in r.flags) continue
            record(EventType.ACCESSIBILITY_GRANTED, pkg, r.facts.label)
            val c = localized()
            Notify.show(this, 4, c.getString(R.string.n_accessibility, r.facts.label), c.getString(R.string.n_accessibility_text), true)
        }
    }

    // ---- decisions ----

    private fun record(t: EventType, subject: String, detail: String = "") {
        Store.add(GuardEvent(t, System.currentTimeMillis(), subject, detail)); evaluate()
    }

    private fun evaluate(): Assessment {
        val a = assess()
        if (a.level > notified) { Notify.level(this, a); FamilyAlert.auto(this, a) }
        notified = a.level
        return a
    }

    private fun once(key: String, forMs: Long, block: () -> Unit) {
        val now = System.currentTimeMillis()
        if (now < (recent[key] ?: 0)) return
        recent[key] = now + forMs
        recent.entries.removeAll { it.value < now }
        block()
    }
}
