package com.scamguard.app

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.scamguard.core.Assessment
import com.scamguard.core.EventType
import com.scamguard.core.GuardEvent

/**
 * The stop screen as a plain window, for phones (Xiaomi and others) that refuse to open [GuardActivity]
 * from the background. Payment apps may hide such windows, so the activity is always tried first.
 */
object GuardOverlay {
    private val main = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var left = 0
    val visible get() = view != null

    fun show(ctx: Context, pkg: String, a: Assessment) {
        if (visible || !Access.OVERLAY.granted(ctx)) return
        val c = ctx.localized()
        val d = c.resources.displayMetrics.density
        fun dp(n: Int) = (n * d).toInt()
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(56), dp(24), dp(56)) }
        fun text(s: String, size: Float) = col.addView(TextView(c).apply { text = s; textSize = size; setTextColor(Color.WHITE); setPadding(0, 0, 0, dp(14)) })
        fun button(s: String, tap: () -> Unit) = Button(c).apply {
            text = s; textSize = 17f; isAllCaps = false; minHeight = dp(60); setTextColor(Color.rgb(0x7A, 0x12, 0x0D))
            backgroundTintList = ColorStateList.valueOf(Color.WHITE); setOnClickListener { tap() }
        }.also { col.addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }) }
        fun log(t: EventType) = Store.add(GuardEvent(t, System.currentTimeMillis(), pkg))
        fun open(i: Intent) { runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; hide() }
        fun dial(n: String) = open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", n, null)))

        fun stopPage() {
            col.removeAllViews()
            text(c.getString(R.string.g_stop), 34f)
            text(c.getString(R.string.g_fact), 22f)
            text(a.signals.joinToString("\n") { "•  ${c.explain(it)}" }, 17f)
            if (Store.codeWord.isNotEmpty()) text(c.getString(R.string.g_code), 17f)
            Store.contacts.forEach { t -> button(c.getString(R.string.g_call, t.name)) { dial(t.phone) } }
            button(c.getString(R.string.call_1930)) { dial("1930") }
            button(c.getString(R.string.g_leave)) { log(EventType.GUARD_LEFT); open(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)) }
            val go = button("") { log(EventType.GUARD_CONTINUED); GuardState.pass(pkg); hide() }
            left = if (Store.fastTest) 5 else 60
            val tick = object : Runnable {
                override fun run() {
                    go.isEnabled = left <= 0
                    go.alpha = if (left <= 0) 1f else 0.7f
                    go.text = if (left > 0) c.getString(R.string.g_wait, left) else c.getString(R.string.g_continue)
                    if (left-- > 0) main.postDelayed(this, 1000)
                }
            }
            tick.run()
            Voice.warn(ctx, R.string.voice_stop)
        }
        if (GuardState.live.value.unsure) {
            text(c.getString(R.string.q_title), 34f); text(c.getString(R.string.q_text), 18f)
            button(c.getString(R.string.q_no)) { GuardState.watcher?.answered(false); stopPage() }
            button(c.getString(R.string.q_yes)) { GuardState.watcher?.answered(true); GuardState.pass(pkg); hide() }
        } else stopPage()

        val root = ScrollView(c).apply { setBackgroundColor(Color.rgb(0x9C, 0x1C, 0x16)); isFillViewport = true; addView(col) }
        // SECURE: a scammer who watches the shared screen does not see this warning.
        val lp = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.OPAQUE)
        runCatching { ctx.getSystemService(WindowManager::class.java).addView(root, lp) }
            .onSuccess { view = root; log(EventType.GUARD_SHOWN) }
            .onFailure { main.removeCallbacksAndMessages(null) }
    }

    fun hide() {
        val v = view ?: return
        view = null
        main.removeCallbacksAndMessages(null)
        Voice.stop()
        runCatching { v.context.applicationContext.getSystemService(WindowManager::class.java).removeViewImmediate(v) }
    }
}
