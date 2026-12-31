package com.scamguard.app

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.content.res.Configuration
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.scamguard.core.EventType
import com.scamguard.core.GuardEvent
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Notify.createChannels(this)
    }
}

data class Trusted(val name: String, val phone: String)

/** Everything stays in this app's private storage. There is no upload code and no internet permission. */
object Store {
    private lateinit var db: SQLiteDatabase
    private lateinit var prefs: android.content.SharedPreferences
    /** Bumped on every change so that screens refresh. */
    val version = MutableStateFlow(0)

    fun init(ctx: Context) {
        db = object : SQLiteOpenHelper(ctx, "guard.db", null, 1) {
            override fun onCreate(d: SQLiteDatabase) {
                d.execSQL(
                    "CREATE TABLE event(id INTEGER PRIMARY KEY, type TEXT NOT NULL, time INTEGER NOT NULL, start INTEGER NOT NULL," +
                        "subject TEXT NOT NULL, detail TEXT NOT NULL, unknown INTEGER NOT NULL, video INTEGER NOT NULL)"
                )
                d.execSQL("CREATE INDEX event_time ON event(time)")
            }
            override fun onUpgrade(d: SQLiteDatabase, o: Int, n: Int) = Unit
        }.writableDatabase
        prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        db.delete("event", "time < ?", arrayOf((System.currentTimeMillis() - TimeUnit.DAYS.toMillis(90)).toString()))
    }

    private fun changed() { version.value++ }

    @Synchronized fun add(e: GuardEvent) {
        db.insert("event", null, ContentValues().apply {
            put("type", e.type.name); put("time", e.time); put("start", e.start); put("subject", e.subject)
            put("detail", e.detail); put("unknown", if (e.unknownCaller) 1 else 0); put("video", if (e.video) 1 else 0)
        })
        changed()
    }

    @Synchronized fun events(since: Long): List<GuardEvent> =
        db.rawQuery("SELECT id,type,time,start,subject,detail,unknown,video FROM event WHERE time>=? ORDER BY time DESC", arrayOf(since.toString())).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val type = runCatching { EventType.valueOf(c.getString(1)) }.getOrNull() ?: continue
                    add(GuardEvent(type, c.getLong(2), c.getString(4), c.getString(5), c.getLong(3), c.getInt(6) == 1, c.getInt(7) == 1, c.getLong(0)))
                }
            }
        }

    @Synchronized fun clearEvents() { db.delete("event", null, null); changed() }

    private fun set(k: String, v: Any) {
        prefs.edit().apply {
            when (v) { is Boolean -> putBoolean(k, v); is Long -> putLong(k, v); is String -> putString(k, v) }
        }.apply()
        changed()
    }
    private fun strings(k: String): Set<String> = prefs.getStringSet(k, emptySet())!!.toSet()
    private fun setStrings(k: String, v: Set<String>) { prefs.edit().putStringSet(k, v).apply(); changed() }

    var lang: String get() = prefs.getString("lang", null) ?: if (Locale.getDefault().language == "hi") "hi" else "en"
        set(v) = set("lang", v)
    var introDone: Boolean get() = prefs.getBoolean("intro", false); set(v) = set("intro", v)
    var monitoring: Boolean get() = prefs.getBoolean("monitoring", true); set(v) = set("monitoring", v)
    var autoAlert: Boolean get() = prefs.getBoolean("auto", true); set(v) = set("auto", v)
    /** Android has hidden at least one message from us, so checking is incomplete. */
    var hiddenSeen: Boolean get() = prefs.getBoolean("hidden", false); set(v) = set("hidden", v)
    /** Spoken warnings. */
    var voice: Boolean get() = prefs.getBoolean("voice", true); set(v) = set("voice", v)
    /** Never put into an SMS, a notification, the timeline or the PDF. */
    var codeWord: String get() = prefs.getString("codeWord", "")!!; set(v) = set("codeWord", v)
    fun drillBest(scene: String): Int? = prefs.getLong("drill_$scene", -1).toInt().takeIf { it >= 0 }
    fun saveDrill(scene: String, score: Int) { if (score > (drillBest(scene) ?: -1)) set("drill_$scene", score.toLong()) }
    var ownerName: String get() = prefs.getString("owner", "")!!; set(v) = set("owner", v)
    /** Debug builds only: one minute counts as one second. */
    var fastTest: Boolean get() = BuildConfig.DEBUG && prefs.getBoolean("fast", false); set(v) = set("fast", v)
    var lastAlertAt: Long get() = prefs.getLong("lastAlertAt", 0); set(v) = set("lastAlertAt", v)
    var lastAlertLevel: String get() = prefs.getString("lastAlertLevel", "")!!; set(v) = set("lastAlertLevel", v)
    var trustedCallers: Set<String> get() = strings("callers"); set(v) = setStrings("callers", v)
    var extraMoneyApps: Set<String> get() = strings("money"); set(v) = setStrings("money", v)
    var seenApps: Set<String> get() = strings("seen"); set(v) = setStrings("seen", v)
    var seenAccessibility: Set<String> get() = strings("seenAcc"); set(v) = setStrings("seenAcc", v)
    var recoveryDone: Set<String> get() = strings("recovery"); set(v) = setStrings("recovery", v)

    var contacts: List<Trusted>
        get() = JSONArray(prefs.getString("contacts", "[]")).let { a ->
            List(a.length()) { a.getJSONObject(it).let { o -> Trusted(o.getString("n"), o.getString("p")) } }
        }
        set(v) = set("contacts", JSONArray(v.map { JSONObject().put("n", it.name).put("p", it.phone) }).toString())
}

/** Context that uses the language chosen inside the app. */
fun Context.localized(): Context =
    createConfigurationContext(Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(Store.lang)) })
