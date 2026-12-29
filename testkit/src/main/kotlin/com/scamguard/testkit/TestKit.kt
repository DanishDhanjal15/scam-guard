package com.scamguard.testkit

import android.app.*
import android.content.*
import android.os.Bundle
import android.widget.*

/** Posts SIMULATED call and message notifications. Only debug builds of Scam Guard listen to this app. */
object Sim {
    fun run(c: Context, cmd: String, who: String, text: String, ageMin: Int) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("sim", "Simulated", NotificationManager.IMPORTANCE_LOW))
        fun b(title: String, body: String) = Notification.Builder(c, "sim").setSmallIcon(android.R.drawable.ic_menu_call).setContentTitle(title).setContentText(body)
        val id = (System.nanoTime() % 100000).toInt() + 10
        when (cmd) {
            "call" -> nm.notify(1, b(who, text.ifBlank { "Ongoing video call" }).setCategory(Notification.CATEGORY_CALL).setOngoing(true)
                .setUsesChronometer(true).setShowWhen(true).setWhen(System.currentTimeMillis() - ageMin * 60_000L).build())
            "voip" -> Voip.start(c)
            "end" -> { nm.cancel(1); Voip.stop(c) }
            "missed" -> nm.notify(id, b("Missed call", who).setCategory("missed_call").build())
            "msg" -> nm.notify(id, b(who, text).setStyle(Notification.BigTextStyle().bigText(text)).setCategory(Notification.CATEGORY_MESSAGE).build())
        }
    }
}

class Cmd : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) =
        Sim.run(c, i.getStringExtra("cmd").orEmpty(), i.getStringExtra("who").orEmpty(), i.getStringExtra("text").orEmpty(), i.getIntExtra("age", 0))
}

class MainActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 160, 40, 40) }
        col.addView(TextView(this).apply { text = "SIMULATION ONLY. Nothing here is a real call, message or bank." })
        fun add(t: String, f: () -> Unit) = col.addView(Button(this).apply { text = t; setOnClickListener { f() } })
        add("1. Unknown video call, already 25 min") { Sim.run(this, "call", "+91 98765 43210", "", 25) }
        add("2. Scam message") { Sim.run(this, "msg", "+91 98765 43210", "This is CBI. You are under digital arrest. Do not tell anyone.", 0) }
        add("3. Missed call from Mummy") { Sim.run(this, "missed", "Mummy", "", 0) }
        add("4. Open Demo Bank") { startActivity(Intent(this, BankActivity::class.java)) }
        add("Internet call (for Lite)") { Sim.run(this, "voip", "", "", 0) }
        add("5. End call") { Sim.run(this, "end", "", "", 0) }
        setContentView(ScrollView(this).apply { addView(col) })
    }
}

class BankActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContentView(TextView(this).apply { text = "DEMO BANK (fake)\n\nBalance: ₹1,00,000"; textSize = 26f; setPadding(60, 240, 60, 60) })
    }
}

/** Puts the phone in the "internet call" audio state with silence. No audio is recorded. */
object Voip {
    private var track: android.media.AudioTrack? = null
    fun start(c: Context) {
        val am = c.getSystemService(android.media.AudioManager::class.java)
        val size = 16000
        track = android.media.AudioTrack.Builder()
            .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION).build())
            .setAudioFormat(android.media.AudioFormat.Builder().setSampleRate(8000).setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).build())
            .setTransferMode(android.media.AudioTrack.MODE_STATIC).setBufferSizeInBytes(size).build().apply {
                write(ShortArray(size / 2), 0, size / 2); setLoopPoints(0, size / 2, -1); play()
            }
        am.mode = android.media.AudioManager.MODE_IN_COMMUNICATION
    }
    fun stop(c: Context) { track?.release(); track = null; c.getSystemService(android.media.AudioManager::class.java).mode = android.media.AudioManager.MODE_NORMAL }
}
