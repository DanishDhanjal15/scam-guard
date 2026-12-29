package com.scamguard.core

import kotlin.test.*

class CheckersTest {
    private fun v(s: String) = TextAnalyzer.analyze(s)

    @Test fun scamMessages() {
        listOf(
            "This is CBI officer. You are under digital arrest. Do not tell anyone and stay on call.",
            "Aap digital arrest mein hain. Kisi ko mat batana. RBI verification account mein paise transfer karo",
            "मैं सीबीआई से बोल रहा हूँ। आपके नाम पर वारंट है। किसी को मत बताना, फ़ोन मत काटना",
            "Your parcel contains illegal drugs. Mumbai Police FIR registered. Pay fine Rs 50000 immediately",
            "Dear customer your SBI KYC expired, account will be blocked today. Update http://sbi-kyc-update.xyz",
            "Your vehicle challan pending. Download RTO_Challan.apk immediately",
            "Hello sir please install AnyDesk and share your OTP",
            "Aapka khoya hua paisa wapas dila denge, 5000 security deposit bhejo",
        ).forEach { assertEquals(Verdict.SCAM_SIGNS, v(it).verdict, "$it -> ${v(it)}") }
    }

    @Test fun ordinaryMessages() {
        listOf(
            "482910 is your OTP for login. Do not share OTP with anyone. -HDFC Bank",
            "आपका ओटीपी 482910 है। ओटीपी किसी के साथ साझा न करें।",
            "OTP kisi ko na bataye. SBI kabhi OTP nahi maangta",
            "Beta ghar kab aaoge? Khana ready hai",
            "Rs 500 debited from a/c XX1234 on 12-Dec. Not you? Call 18001234",
            "Your Amazon order has been shipped. Track at https://www.amazon.in/orders",
            "Police station ke paas wali dukaan pe milte hain",
            "Kal movie chalein? Tickets book kar leta hoon",
        ).forEach { assertEquals(Verdict.NO_SIGNS, v(it).verdict, "$it -> ${v(it)}") }
    }

    @Test fun secrecyIsFlagged() {
        assertTrue(TextFlag.SECRECY in v("kisi ko mat batana").flags)
        assertTrue(TextFlag.SECRECY in v("किसी को मत बताना").flags)
    }

    @Test fun links() {
        assertTrue(LinkFlag.LOOKALIKE in LinkChecker.check("https://sbi-rewards.com/x").flags)
        assertTrue(LinkFlag.HIDDEN_TARGET in LinkChecker.check("https://sbi.co.in@evil.com/").flags)
        assertTrue(LinkFlag.APK_DOWNLOAD in LinkChecker.check("https://a.com/x/RTO.apk?x=1").flags)
        assertTrue(LinkFlag.RAW_IP in LinkChecker.check("http://103.4.5.6/pay").flags)
        for (ok in listOf("https://retail.onlinesbi.sbi/login", "https://www.hdfcbank.com", "https://echallan.parivahan.gov.in/index",
            "https://crosbie.com", "https://cybercrime.gov.in", "https://sbi.bank.in"))
            assertFalse(LinkChecker.check(ok).risky, "$ok ${LinkChecker.check(ok)}")
    }

    @Test fun upi() {
        assertNull(UpiParser.parse("https://example.com"))
        val shop = UpiParser.parse("upi://pay?pa=ramstore@okaxis&pn=Ram%20Store")!!
        assertEquals("Ram Store", shop.name); assertTrue(shop.flags.isEmpty())
        val bad = UpiParser.parse("UPI://pay?pa=cbi.verify@ybl&pn=CBI+Officer&am=50000&tn=RBI%20verification")!!
        assertEquals("50000", bad.amount)
        assertTrue(bad.flags.containsAll(listOf(UpiFlag.AMOUNT_ALREADY_SET, UpiFlag.NAME_IS_AUTHORITY, UpiFlag.NOTE_SUSPICIOUS)))
        assertTrue(UpiFlag.BAD_ADDRESS in UpiParser.parse("upi://pay?pa=")!!.flags)
    }

    private fun app(label: String = "Notes", installer: String? = "com.android.vending", granted: Set<String> = emptySet(),
                    acc: Boolean = false, system: Boolean = false, pkg: String = "a.b") =
        AppRisk.check(AppFacts(pkg, label, installer, system, granted, emptySet(), acc, false, false, true))

    @Test fun apps() {
        assertEquals(Level.SAFE, app().level)
        assertEquals(Level.SAFE, app(label = "SBI YONO").level)
        assertEquals(Level.DANGER, app(label = "SBI Rewards", installer = null).level)
        assertEquals(Level.DANGER, app(label = "RTO Challan", installer = "com.whatsapp").level)
        assertEquals(Level.WATCH, app(installer = "com.android.chrome").level)
        assertEquals(Level.DANGER, app(installer = null, acc = true).level)
        assertEquals(Level.SAFE, app(acc = true).level)
        assertEquals(Level.WATCH, app(pkg = "com.anydesk.anydeskandroid").level)
        assertEquals(0, app(label = "Police", installer = null, system = true, acc = true).score)
    }

    @Test fun callers() {
        assertTrue(CallerId.isUnknown("+91 98765 43210", null))
        assertTrue(CallerId.isUnknown("~CBI Officer", null))
        assertFalse(CallerId.isUnknown("Mummy", null))
        assertTrue(CallerId.isUnknown("CBI Officer", false))
        assertFalse(CallerId.isUnknown("+91 98765 43210", true))
        assertEquals(CallerId.key("+91 98765 43210"), CallerId.key("098765-43210"))
    }
}
