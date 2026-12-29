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
            "end" -> nm.cancel(1)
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
