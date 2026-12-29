package com.scamguard.core

import java.net.URI
import java.net.URLDecoder

enum class LinkFlag { APK_DOWNLOAD, SHORTENER, RAW_IP, LOOKALIKE, PUNYCODE, NOT_HTTPS, HIDDEN_TARGET, UNUSUAL_ENDING }

data class LinkResult(val url: String, val host: String, val flags: Set<LinkFlag>) {
    val risky get() = flags.any { it != LinkFlag.NOT_HTTPS }
}

/** Looks only at how the link is written. It never opens the link. */
object LinkChecker {
    private val find = Regex("""(?i)\b(?:https?://|www\.)[^\s<>"']+|\b[a-z0-9-]+(?:\.[a-z0-9-]+)*\.(?:com|in|org|net|xyz|top|online|site|info|club|vip|shop|live|icu|cc|app|link|ly|me)(?:/[^\s<>"']*)?""")
    private val shorteners = setOf("bit.ly", "tinyurl.com", "t.ly", "cutt.ly", "is.gd", "rb.gy", "shorturl.at", "goo.gl", "ow.ly", "tiny.cc", "s.id")
    private val oddEndings = setOf("xyz", "top", "icu", "club", "vip", "cc", "buzz", "click", "cfd", "sbs", "rest", "live", "online", "site", "shop")
    // brand word -> domains that may legitimately contain it
    private val brands = mapOf(
        "sbi" to listOf("sbi.co.in", "sbi.bank.in", "onlinesbi.com", "onlinesbi.sbi", "sbicard.com", "sbilife.co.in", "sbimf.com"),
        "hdfc" to listOf("hdfcbank.com", "hdfc.bank.in", "hdfc.com", "hdfclife.com", "hdfcergo.com", "hdfcfund.com"),
        "icici" to listOf("icicibank.com", "icici.bank.in", "icicidirect.com", "icicilombard.com", "iciciprulife.com"),
        "axisbank" to listOf("axisbank.com", "axis.bank.in", "axisbank.co.in"),
        "paytm" to listOf("paytm.com", "paytm.in", "paytmbank.com"),
        "phonepe" to listOf("phonepe.com"),
        "npci" to listOf("npci.org.in"),
        "uidai" to listOf("uidai.gov.in"),
        "aadhaar" to listOf("uidai.gov.in"),
        "parivahan" to listOf("parivahan.gov.in"),
        "echallan" to listOf("parivahan.gov.in"),
        "incometax" to listOf("incometax.gov.in", "incometaxindia.gov.in"),
        "cybercrime" to listOf("cybercrime.gov.in"),
        "indiapost" to listOf("indiapost.gov.in"),
    )

    fun findLinks(text: String) = find.findAll(text).map { check(it.value.trimEnd('.', ',', ')', '!', '?')) }.toList()

    fun check(url: String): LinkResult {
        val full = if (url.contains("://")) url else "http://$url"
        val flags = linkedSetOf<LinkFlag>()
        val authority = full.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        // http://sbi.co.in@evil.com goes to evil.com
        if ('@' in authority) flags += LinkFlag.HIDDEN_TARGET
        val host = authority.substringAfterLast('@').substringBefore(':').lowercase().removePrefix("www.")
        val path = runCatching { URI(full).path }.getOrNull() ?: full.substringAfter(host).substringBefore('?')
        if (path.endsWith(".apk", true)) flags += LinkFlag.APK_DOWNLOAD
        if (host in shorteners) flags += LinkFlag.SHORTENER
        if (host.matches(Regex("""\d{1,3}(\.\d{1,3}){3}"""))) flags += LinkFlag.RAW_IP
        if (host.split('.').any { it.startsWith("xn--") } || host.any { it.code > 127 }) flags += LinkFlag.PUNYCODE
        if (host.substringAfterLast('.') in oddEndings) flags += LinkFlag.UNUSUAL_ENDING
        if (brands.any { (b, ok) -> mentions(host, b) && ok.none { host == it || host.endsWith(".$it") } }) flags += LinkFlag.LOOKALIKE
        if (full.startsWith("http://", true) && url.contains("://")) flags += LinkFlag.NOT_HTTPS
        return LinkResult(url, host, flags)
    }

    // Short names such as "sbi" must be a whole label part, or "crosbie.com" would match.
    private fun mentions(host: String, brand: String): Boolean {
        val parts = host.split('.', '-')
        return if (brand.length <= 4) parts.any { it == brand || it.startsWith(brand) && it.length <= brand.length + 6 }
        else host.replace("-", "").contains(brand)
    }
}

enum class UpiFlag { AMOUNT_ALREADY_SET, NAME_IS_AUTHORITY, NAME_MISSING, BAD_ADDRESS, NOTE_SUSPICIOUS }

data class UpiRequest(val payee: String, val name: String, val amount: String, val note: String, val flags: Set<UpiFlag>)

object UpiParser {
    private val authority = Regex("(?i)\\b(cbi|police|customs?|rbi|reserve bank|court|narcotics|income ?tax|enforcement|government|govt|refund|cyber ?(cell|crime))\\b")

    /** Returns null if the QR text is not a UPI payment request. */
    fun parse(text: String): UpiRequest? {
        val t = text.trim()
        if (!t.startsWith("upi://", true)) return null
        val q = t.substringAfter('?', "").split('&').mapNotNull {
            val k = it.substringBefore('=').lowercase()
            if (k.isEmpty()) null
            else k to runCatching { URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }.getOrDefault("")
        }.toMap()
        val pa = q["pa"].orEmpty(); val pn = q["pn"].orEmpty(); val am = q["am"].orEmpty(); val tn = q["tn"].orEmpty()
        val f = linkedSetOf<UpiFlag>()
        if ((am.toBigDecimalOrNull()?.signum() ?: 0) > 0) f += UpiFlag.AMOUNT_ALREADY_SET
        if (authority.containsMatchIn(pn) || authority.containsMatchIn(pa.replace(Regex("[^A-Za-z]"), " "))) f += UpiFlag.NAME_IS_AUTHORITY
        if (pn.isBlank()) f += UpiFlag.NAME_MISSING
        if (!pa.matches(Regex("[A-Za-z0-9._-]{2,}@[A-Za-z0-9.-]{2,}"))) f += UpiFlag.BAD_ADDRESS
        if (tn.isNotBlank() && (authority.containsMatchIn(tn) || TextAnalyzer.analyze(tn).verdict != Verdict.NO_SIGNS)) f += UpiFlag.NOTE_SUSPICIOUS
        return UpiRequest(pa, pn, am, tn, f)
    }
}
