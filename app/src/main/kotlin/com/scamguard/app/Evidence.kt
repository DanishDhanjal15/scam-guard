package com.scamguard.app

import android.content.Context
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.scamguard.core.EventType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Writes the last 30 days as a PDF to a place the person picks. */
object Evidence {
    fun write(ctx: Context, to: Uri) {
        val c = ctx.localized()
        val fmt = SimpleDateFormat("dd MMM yyyy, HH:mm:ss", Locale.forLanguageTag(Store.lang))
        val now = System.currentTimeMillis()
        val doc = PdfDocument()
        val w = 595; val h = 842; val m = 40
        var number = 0
        var page: PdfDocument.Page? = null
        var y = 0f
        fun next() { page?.let(doc::finishPage); page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, ++number).create()); y = m.toFloat() }
        fun put(text: String, size: Float, bold: Boolean = false, gap: Float = 6f) {
            val p = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = size; typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }
            val l = StaticLayout.Builder.obtain(text, 0, text.length, p, w - 2 * m).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
            if (page == null || y + l.height > h - m) next()
            page!!.canvas.run { save(); translate(m.toFloat(), y); l.draw(this); restore() }
            y += l.height + gap
        }
        try {
            put(c.getString(R.string.pdf_title), 20f, true)
            put(c.getString(R.string.pdf_made, fmt.format(Date(now))), 11f)
            put(c.getString(R.string.pdf_note), 11f, gap = 16f)
            val events = Store.events(now - 30L * 86_400_000).sortedBy { it.start }
                .filter { it.type != EventType.MONITORING_STARTED && !(it.type == EventType.CALL_ENDED && !it.unknownCaller) }
            if (events.isEmpty()) put(c.getString(R.string.tl_empty), 12f)
            events.forEach {
                put(fmt.format(Date(it.start)), 10f, true, 1f)
                put(c.describe(it), 12f, gap = 9f)
            }
            put(c.getString(R.string.pdf_report), 12f, true)
            page?.let(doc::finishPage)
            ctx.contentResolver.openOutputStream(to, "wt")!!.use(doc::writeTo)
        } finally { doc.close() }
    }
}
