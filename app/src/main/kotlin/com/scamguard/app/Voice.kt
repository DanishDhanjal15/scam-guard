package com.scamguard.app

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Speaks with the phone's own speech engine, and only with a voice that is stored on the phone. Main thread only. */
object Voice {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var waiting: (() -> Unit)? = null
    private val said = mutableMapOf<Int, Long>()

    /** A spoken warning, on the alarm channel so that it is heard when the phone is on silent. */
    fun warn(ctx: Context, text: Int) {
        if (!Store.voice) return
        val now = System.currentTimeMillis()
        if (now - (said[text] ?: 0) < 15_000) return // the level and the stop screen often arrive together
        said[text] = now
        speak(ctx, ctx.localized().getString(text), alarm = true)
    }

    /** [done] receives false when this phone has no offline voice for the chosen language. */
    fun speak(ctx: Context, text: String, alarm: Boolean = false, done: (Boolean) -> Unit = {}) {
        val app = ctx.applicationContext
        val job = { done(say(text, alarm)) }
        if (ready) { job(); return }
        waiting = job
        if (tts == null) tts = TextToSpeech(app) { status ->
            ready = status == TextToSpeech.SUCCESS
            val next = waiting; waiting = null
            if (!ready) { tts?.shutdown(); tts = null }
            next?.invoke()
        }
    }

    private fun say(text: String, alarm: Boolean): Boolean {
        val t = tts ?: return false
        val want = Locale.forLanguageTag(if (Store.lang == "hi") "hi-IN" else "en-IN")
        if (t.setLanguage(want) < TextToSpeech.LANG_AVAILABLE) return false
        val offline = runCatching { t.voices }.getOrNull().orEmpty().filter {
            it.locale.language == want.language && !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
        }
        val voice = offline.firstOrNull { it.locale.country == want.country } ?: offline.firstOrNull() ?: return false
        t.voice = voice
        t.setSpeechRate(0.92f)
        t.setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .setUsage(if (alarm) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_MEDIA).build())
        val ok = t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "sg") == TextToSpeech.SUCCESS
        if (!ok) { t.shutdown(); tts = null; ready = false } // the engine was closed: start a new one next time
        return ok
    }

    fun stop() { waiting = null; if (ready) tts?.stop() }
}
