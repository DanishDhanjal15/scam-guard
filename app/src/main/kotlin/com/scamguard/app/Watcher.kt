package com.scamguard.app

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.ContactsContract
import android.provider.Settings
import com.scamguard.core.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.TimeZone

/** @param unsure an internet call whose caller the Lite version cannot see: it may well be a relative. */
data class LiveState(val call: ActiveCall? = null, val caller: String = "", val connected: Boolean = false, val unsure: Boolean = false)

object GuardState {
    val live = MutableStateFlow(LiveState())
    /** The running monitor, so that the stop screen can report the answer to "do you know this person?". */
    var watcher: Watcher? = null
    var guardVisible = false
    private val passes = mutableMapOf<String, Long>()
    /** The person chose to continue: do not interrupt that app again for ten minutes. */
    fun pass(pkg: String) { passes[pkg] = System.currentTimeMillis() + 10 * 60_000 }
    fun passed(pkg: String) = (passes[pkg] ?: 0) >= System.currentTimeMillis()

    fun engine() = if (Store.fastTest) RiskEngine(Thresholds(20_000, 30_000, 60_000, 10_000, 3_000, 30_000)) else RiskEngine()

    fun assess(now: Long = System.currentTimeMillis()): Assessment = engine().assess(
        Store.events(now - 8 * 86_400_000L), live.value.call, now, Store.trustedCallers,
        TimeZone.getDefault().getOffset(now).toLong())
}

/**
 * Shared by both versions: follows one call, sees which app is in front around it, watches new apps, and
 * decides when to warn. What feeds it calls differs (notifications in Full, audio state in Lite).
 */
class Watcher(private val ctx: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var pollUntil = 0L
    private var front = ""
    private var frontClass = ""
    private var lastUsageQuery = 0L
    private val moneySeen = mutableMapOf<String, Long>()
    private val recent = LinkedHashMap<String, Long>()
    private var notified = Level.SAFE
    private var registered = false
    /** Lets the call source start a call that was still ringing. */
    var beforePoll: () -> Unit = {}
    var waiting = false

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

    fun start() {
        GuardState.watcher = this
        GuardState.live.value = GuardState.live.value.copy(connected = true)
        Store.add(GuardEvent(EventType.MONITORING_STARTED, System.currentTimeMillis()))
        notified = GuardState.assess().level // do not repeat old news after a restart
        if (!registered) {
            ctx.registerReceiver(packages, IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") })
            ctx.contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, accessibility)
            registered = true
        }
        catchUpApps(); checkAccessibility()
    }

    fun disconnected() {
        endCall()
        GuardState.live.value = LiveState()
        Store.add(GuardEvent(EventType.MONITORING_STOPPED, System.currentTimeMillis()))
        val c = ctx.localized()
        Notify.show(ctx, 5, c.getString(R.string.n_stopped), c.getString(R.string.n_stopped_text), true)
    }

    fun close() {
        main.removeCallbacksAndMessages(null)
        if (registered) { ctx.unregisterReceiver(packages); ctx.contentResolver.unregisterContentObserver(accessibility); registered = false }
        if (GuardState.watcher === this) GuardState.watcher = null
    }

    // ---- the call ----

    fun setCall(call: ActiveCall, caller: String, unsure: Boolean = false) {
        // A payment app that was already open must count again for a new call.
        if (GuardState.live.value.call?.start != call.start) moneySeen.clear()
        GuardState.live.value = GuardState.live.value.copy(call = call, caller = caller, unsure = unsure)
        schedule(); evaluate()
    }

    fun endCall() {
        val l = GuardState.live.value
        val call = l.call ?: return
        val now = System.currentTimeMillis()
        Store.add(GuardEvent(EventType.CALL_ENDED, now, call.key, if (l.unsure) UNSURE else l.caller, call.start, call.unknown, call.video))
        if (call.unknown) pollUntil = now + (if (Store.fastTest) 30_000 else 30 * 60_000)
        moneySeen.clear()
        GuardState.live.value = l.copy(call = null, caller = "") // unsure stays: it still describes the call just ended
        evaluate(); schedule()
    }

    /** Answer from the stop screen in Lite. */
    fun answered(known: Boolean) {
        val l = GuardState.live.value
        GuardState.live.value = l.copy(unsure = false, call = l.call?.copy(unknown = !known))
        if (!known) FamilyAlert.auto(ctx, GuardState.assess())
        notified = GuardState.assess().level
    }

    fun inCallAudio() = ctx.getSystemService(AudioManager::class.java).mode.let {
        it == AudioManager.MODE_IN_CALL || it == AudioManager.MODE_IN_COMMUNICATION
    }

    fun stranger(title: String): Boolean {
        if (Store.contacts.any { it.name.equals(title.trim(), true) || CallerId.key(it.phone) == CallerId.key(title) }) return false
        return CallerId.isUnknown(title, inContacts(title))
    }

    private fun inContacts(title: String): Boolean? {
        if (!Access.CONTACTS.granted(ctx)) return null
        val number = CallerId.isUnknown(title, null) && title.any(Char::isDigit)
        return runCatching {
            if (number) ctx.contentResolver.query(Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(title)),
                arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)
            else ctx.contentResolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts._ID),
                "${ContactsContract.Contacts.DISPLAY_NAME_PRIMARY} = ? COLLATE NOCASE", arrayOf(title.trim()), null)
        }.getOrNull()?.use { it.count > 0 }
    }

    // ---- which app is in front ----

    fun schedule() {
        main.removeCallbacks(tick)
        val now = System.currentTimeMillis()
        val watching = GuardState.live.value.call?.unknown == true || now < pollUntil
        if (Store.monitoring && (waiting || watching)) main.postDelayed(tick, 1000)
        else { lastUsageQuery = 0; GuardOverlay.hide() }
    }

    private fun poll() {
        beforePoll()
        remindCodeWord()
        if (!ctx.getSystemService(PowerManager::class.java).isInteractive) return
        if (Access.USAGE.granted(ctx)) updateFront()
        val now = System.currentTimeMillis()
        if (front in AppRisk.remoteApps) once("remote:$front", 10 * 60_000) { record(EventType.REMOTE_APP_ACTIVE, front) }
        val moneyFront = Apps.isMoney(front) && !(BuildConfig.DEBUG && front == Apps.TESTKIT && frontClass != "${Apps.TESTKIT}.BankActivity")
        if (moneyFront && now - (moneySeen[front] ?: 0) > 10 * 60_000) {
            moneySeen[front] = now
            Store.add(GuardEvent(EventType.MONEY_APP_OPENED, now, front))
        }
        if (!moneyFront) GuardOverlay.hide()
        val a = evaluate()
        if (moneyFront && GuardState.engine().shouldGuard(a) && !GuardState.passed(front)) showGuard(front, a)
    }

    /** What is said on a call cannot be heard, so this is a general reminder, once per call with a stranger. */
    private fun remindCodeWord() {
        val call = GuardState.live.value.call ?: return
        if (!call.unknown || call.key in Store.trustedCallers || Store.codeWord.isEmpty()) return
        if (System.currentTimeMillis() - call.start < (if (Store.fastTest) 3_000 else 60_000)) return
        once("code:${call.start}", 24 * 3_600_000L) {
            val c = ctx.localized()
            Notify.show(ctx, 6, c.getString(R.string.n_code), c.getString(R.string.n_code_text), false)
        }
    }

    private fun updateFront() {
        val now = System.currentTimeMillis()
        val from = if (lastUsageQuery == 0L) now - 10 * 60_000 else lastUsageQuery - 2000
        val ev = ctx.getSystemService(UsageStatsManager::class.java).queryEvents(from, now) ?: return
        lastUsageQuery = now
        val e = UsageEvents.Event()
        while (ev.getNextEvent(e)) {
            @Suppress("DEPRECATION")
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) { front = e.packageName; frontClass = e.className.orEmpty() }
        }
    }

    private fun showGuard(pkg: String, a: Assessment) {
        once("guard:$pkg", 3000) {
            if (GuardState.guardVisible || GuardOverlay.visible || !Access.OVERLAY.granted(ctx)) return@once
            // Android lets an app open a screen from the background only with "display over other apps".
            runCatching { ctx.startActivity(GuardActivity.intent(ctx, pkg, a)) }
            // Xiaomi and others drop the request without any error, so look whether the screen really came.
            main.postDelayed({ if (!GuardState.guardVisible && front == pkg) GuardOverlay.show(ctx, pkg, a) }, 1200)
        }
    }

    // ---- apps ----

    private fun catchUpApps() {
        val all = ctx.packageManager.getInstalledPackages(0).map { it.packageName }.toSet()
        val seen = Store.seenApps
        Store.seenApps = all
        if (seen.isNotEmpty()) (all - seen).forEach { newApp(it) }
    }

    private fun newApp(pkg: String) {
        Store.seenApps = Store.seenApps + pkg
        if (!Store.monitoring || pkg == ctx.packageName) return
        val r = Apps.check(ctx, pkg) ?: return
        if (r.level == Level.SAFE) return
        once("app:$pkg", 60_000) {
            record(EventType.RISKY_APP_INSTALLED, pkg, r.facts.label)
            val c = ctx.localized()
            Notify.show(ctx, 3, c.getString(R.string.n_app, r.facts.label), r.flags.joinToString(", ") { c.getString(it.label()) }, r.level >= Level.DANGER)
        }
    }

    private fun checkAccessibility() {
        val on = Apps.accessibility(ctx)
        val fresh = on - Store.seenAccessibility
        Store.seenAccessibility = on
        if (!Store.monitoring) return
        for (pkg in fresh) {
            val r = Apps.check(ctx, pkg) ?: continue
            if (AppFlag.NOT_FROM_STORE !in r.flags && AppFlag.REMOTE_CONTROL !in r.flags) continue
            record(EventType.ACCESSIBILITY_GRANTED, pkg, r.facts.label)
            val c = ctx.localized()
            Notify.show(ctx, 4, c.getString(R.string.n_accessibility, r.facts.label), c.getString(R.string.n_accessibility_text), true)
        }
    }

    // ---- decisions ----

    fun record(t: EventType, subject: String, detail: String = "") {
        Store.add(GuardEvent(t, System.currentTimeMillis(), subject, detail)); evaluate()
    }

    fun evaluate(): Assessment {
        val a = GuardState.assess()
        if (a.level > notified) {
            // Caller not visible: a long chat with a relative looks the same, so ask the person before telling others.
            val unsure = GuardState.live.value.unsure
            if (!unsure || a.level >= Level.DANGER) Notify.level(ctx, a)
            if (!unsure) FamilyAlert.auto(ctx, a)
            if (!unsure && a.level >= Level.DANGER) Voice.warn(ctx, if (a.level == Level.EMERGENCY) R.string.voice_stop else R.string.voice_danger)
        }
        notified = a.level
        return a
    }

    fun once(key: String, forMs: Long, block: () -> Unit) {
        val now = System.currentTimeMillis()
        if (now < (recent[key] ?: 0)) return
        recent[key] = now + forMs
        recent.entries.removeAll { it.value < now }
        block()
    }

    companion object { const val UNSURE = "UNSURE" }
}
