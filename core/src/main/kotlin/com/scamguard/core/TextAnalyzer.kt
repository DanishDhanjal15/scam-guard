package com.scamguard.core

import java.text.Normalizer

enum class TextFlag {
    FAKE_AUTHORITY, ARREST_THREAT, SECRECY, MONEY_DEMAND, OTP_REQUEST, ACCOUNT_BLOCK,
    REMOTE_ACCESS, APK_FILE, SUSPICIOUS_LINK, EASY_MONEY, REFUND_BAIT, URGENCY,
}

enum class Verdict { NO_SIGNS, CAUTION, SCAM_SIGNS }

data class TextResult(val verdict: Verdict, val score: Int, val flags: Set<TextFlag>, val links: List<LinkResult>)

/** Rule-based check for English, Hindi (Devanagari) and Hinglish. Runs fully on the phone. */
object TextAnalyzer {
    private class Rule(val flag: TextFlag, val points: Int, latin: String, vararg val hindi: String) {
        val regex = Regex("(?<![a-z0-9])(?:$latin)(?![a-z0-9])")
        val hindiNorm = hindi.map(::normalize)
        fun hits(s: String) = regex.containsMatchIn(s) || hindiNorm.any { it in s }
    }

    private val rules = listOf(
        Rule(TextFlag.FAKE_AUTHORITY, 15,
            "cbi|c\\.b\\.i\\.?|narcotics|ncb|enforcement directorate|ed officer|customs(?: department| officer)?|cyber ?(?:crime|cell|police)|" +
                "police(?: station| officer)?|trai|supreme court|income tax (?:department|officer)|rbi",
            "सीबीआई", "पुलिस", "कस्टम", "नारकोटिक्स", "प्रवर्तन निदेशालय", "साइबर क्राइम", "साइबर सेल", "सुप्रीम कोर्ट", "ट्राई", "आरबीआई"),
        Rule(TextFlag.ARREST_THREAT, 35,
            "digital(?:ly)? arrest(?:ed)?|arrest warrant|warrant (?:has been |is )?issued|(?:you|aap|aapko|will be|be) (?:\\w+ ){0,3}arrest(?:ed)?|" +
                "giraf?f?tar(?:i)?|money laundering|non.?bailable|legal action (?:will|against)|(?:fir|case) (?:has been |is )?(?:filed|registered|darj)|" +
                "(?:parcel|courier|package) (?:\\w+ ){0,5}(?:drugs|illegal|seized)|jail (?:ho|bhej|jana)\\w*",
            "डिजिटल अरेस्ट", "गिरफ्तार", "वारंट", "मनी लॉन्ड्रिंग", "जेल भेज", "एफआईआर दर्ज", "केस दर्ज", "कानूनी कार्रवाई"),
        Rule(TextFlag.SECRECY, 30,
            "(?:do not|don'?t|dont|never) (?:tell|inform|talk to|contact) (?:any ?(?:one|body)|your family|family)|keep (?:this|it) (?:confidential|secret)|" +
                "kisi ?(?:ko|se) (?:bhi )?(?:mat|na|nahi|nahin) (?:bata|bol|keh)\\w*|(?:call|phone|video) (?:mat|na) (?:kat|kaat)\\w*|" +
                "(?:do not|don'?t|dont) (?:disconnect|cut|end) (?:the |this )?(?:call|video)|stay on (?:the )?(?:call|camera|video)",
            "किसी को मत बता", "किसी को भी मत बता", "किसी को न बता", "किसी को ना बता", "कॉल मत काट", "फोन मत काट", "कैमरा बंद मत"),
        Rule(TextFlag.MONEY_DEMAND, 20,
            "(?:transfer|send|deposit|pay|bhej|jama) (?:\\w+ ){0,5}(?:rs\\.?|rupees|inr|amount|money|funds|fine|penalty|paise|paisa)|" +
                "(?:paise|paisa|rupaye|amount) (?:\\w+ ){0,3}(?:transfer|bhej|jama)\\w*|(?:safe|secret|rbi|verification) account|security deposit|refundable",
            "पैसे भेज", "पैसे ट्रांसफर", "पैसा ट्रांसफर", "रुपये भेज", "रुपये जमा", "पैसे जमा", "जुर्माना भर"),
        Rule(TextFlag.OTP_REQUEST, 40,
            "(?:share|send|tell|give|forward|provide) (?:me |us |the |your |that )*(?:otp|pin|cvv|password|code)|" +
                "(?:otp|pin|cvv|code) (?:\\w+ ){0,3}(?:batao|bataiye|bata do|bhejo|bhej do|dijiye|do na)",
            "ओटीपी बता", "ओटीपी भेज", "ओटीपी दीजिए", "पिन बता"),
        Rule(TextFlag.ACCOUNT_BLOCK, 25,
            "(?:account|kyc|sim|card|number|electricity|power|bijli|connection) (?:\\w+ ){0,5}(?:block(?:ed)?|suspend(?:ed)?|expire[ds]?|disconnected|deactivated|band|cut|kat)|" +
                "update (?:your )?kyc|kyc (?:\\w+ ){0,2}(?:update|pending|verification)",
            "केवाईसी", "खाता बंद", "सिम बंद", "बिजली काट", "बिजली कट", "खाता ब्लॉक"),
        Rule(TextFlag.REMOTE_ACCESS, 40,
            "any ?desk|team ?viewer|rust ?desk|quick ?support|(?:share|start) (?:your )?screen|screen shar(?:e|ing)",
            "स्क्रीन शेयर", "एनीडेस्क"),
        Rule(TextFlag.APK_FILE, 40, "[\\w .-]*\\.apk|(?:download|install) (?:\\w+ ){0,3}apk", "एपीके"),
        Rule(TextFlag.EASY_MONEY, 30,
            "(?:won|winner|jeeta|jeet) (?:\\w+ ){0,6}(?:lottery|prize|lakh|crore|kbc)|lottery|work from home (?:\\w+ ){0,8}(?:daily|per day|earn)|" +
                "earn (?:\\w+ ){0,4}(?:daily|per day)|guaranteed (?:return|profit)s?|double (?:your )?money|paisa double",
            "लॉटरी", "इनाम जीत", "घर बैठे कमा", "पैसा डबल"),
        Rule(TextFlag.REFUND_BAIT, 35,
            "recover (?:your )?(?:lost |stolen )?(?:money|funds|amount)|(?:lost|stolen) (?:money|funds|amount) (?:\\w+ ){0,4}(?:back|recover\\w*)|" +
                "(?:paise|paisa) (?:wapas|vapas) (?:dila|kara|karwa)\\w*",
            "पैसे वापस दिला", "पैसा वापस दिला", "पैसे वापस करवा"),
        Rule(TextFlag.URGENCY, 10,
            "immediately|urgent(?:ly)?|within \\d+ (?:hours?|minutes?)|last warning|final notice|turant|abhi ke abhi|jaldi",
            "तुरंत", "अभी के अभी", "आखिरी चेतावनी", "फौरन"),
    )

    // Real banks and police say "never share your OTP". Remove such advice before matching.
    private val safeAdvice = Regex(
        "(?:do not|don'?t|dont|never|please do not) (?:ever )?(?:share|disclose|give|tell|send|forward) (?:\\w+ ){0,3}(?:otp|pin|cvv|password|code)[^.!\\n]*|" +
            "(?:otp|pin|cvv|password) (?:\\w+ ){0,4}(?:share|sajha) (?:na|mat|nahi) kar\\w*|" +
            "(?:otp|pin|cvv|password) (?:kisi ?ko|kisi ke saath) (?:\\w+ ){0,2}(?:na|mat|nahi) \\w+"
    )
    private val safeAdviceHindi = Regex("(?:ओटीपी|पिन|otp|pin)[^।.\\n]{0,30}(?:साझा|शेयर|बताए|बताएं|बता)[^।.\\n]{0,8}(?:न |ना |नहीं|मत)[^।.\\n]*")
    private val safeAdviceHindiN = Regex(normalize(safeAdviceHindi.pattern))

    fun normalize(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFKD)
            .replace("\u093C", "") // nukta: फ़ोन == फोन
            .replace("[\u200B-\u200F\u2060\uFEFF]".toRegex(), "")
            .replace('\u2019', '\'')
            .lowercase()

    fun analyze(raw: String): TextResult {
        val text = normalize(raw.take(8000)).replace("[ \\t\\r]+".toRegex(), " ")
        val body = text.replace(safeAdvice, " ").replace(safeAdviceHindiN, " ")
        val links = LinkChecker.findLinks(raw.take(8000))
        val flags = linkedSetOf<TextFlag>()
        var score = 0
        // Rules read one line at a time as well as joined, since \n splits phrases in screenshots.
        val joined = body.replace('\n', ' ')
        for (r in rules) if (r.hits(joined)) { flags += r.flag; score += r.points }
        if (links.any { it.risky }) { flags += TextFlag.SUSPICIOUS_LINK; score += 30 }
        // An official name next to a threat, demand or secrecy is the digital-arrest script itself.
        if (TextFlag.FAKE_AUTHORITY in flags &&
            flags.any { it == TextFlag.ARREST_THREAT || it == TextFlag.SECRECY || it == TextFlag.MONEY_DEMAND }
        ) score += 15
        score = score.coerceAtMost(100)
        val verdict = when {
            score >= 50 -> Verdict.SCAM_SIGNS
            score >= 25 -> Verdict.CAUTION
            else -> Verdict.NO_SIGNS
        }
        return TextResult(verdict, score, flags, links)
    }
}
