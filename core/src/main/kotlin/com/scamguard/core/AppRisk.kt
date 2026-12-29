package com.scamguard.core

enum class AppFlag {
    NOT_FROM_STORE, FAKE_BRAND, SCREEN_CONTROL, READS_SMS, READS_NOTIFICATIONS, DRAWS_OVER_APPS,
    DEVICE_ADMIN, INSTALLS_APPS, REMOTE_CONTROL, NO_ICON,
}

data class AppFacts(
    val pkg: String,
    val label: String,
    val installer: String?,
    val system: Boolean,
    /** Permissions the app currently holds, not merely asks for. */
    val granted: Set<String>,
    val requested: Set<String>,
    val accessibilityOn: Boolean,
    val notificationAccessOn: Boolean,
    val deviceAdminOn: Boolean,
    val hasLauncherIcon: Boolean,
)

data class AppResult(val facts: AppFacts, val score: Int, val flags: Set<AppFlag>) {
    val level get() = when { score >= 50 -> Level.DANGER; score >= 25 -> Level.WATCH; else -> Level.SAFE }
}

object AppRisk {
    val stores = setOf(
        "com.android.vending", "com.sec.android.app.samsungapps", "com.xiaomi.mipicks", "com.xiaomi.market",
        "com.heytap.market", "com.oppo.market", "com.vivo.appstore", "com.amazon.venezia", "com.huawei.appmarket",
        "org.fdroid.fdroid", "com.oneplus.appstore", "com.nothing.appstore",
    )

    /** Checked against Play Store listings on 2026-12-29. Users can add others in the app. */
    val moneyApps = setOf(
        "com.phonepe.app", "com.google.android.apps.nbu.paisa.user", "net.one97.paytm", "in.org.npci.upiapp",
        "com.sbi.lotusintouch", "com.sbi.upi", "com.hdfcbank.android.now", "com.csam.icici.bank.imobile",
        "com.axis.mobile", "com.msf.kbank.mobile", "com.kotak811mobilebankingapp.instantsavingsupiscanandpayrecharge",
        "com.Version1", "com.canarabank.mobility", "com.infrasoft.uboi", "com.boi.ua.android", "com.fedmobile",
        "com.idfcfirstbank.optimus", "com.iexceed.ib.digitalbankingprod", "com.dreamplug.androidapp", "com.naviapp",
        "com.fampay.in", "money.super.payments", "com.popclub.android",
    )

    val remoteApps = setOf(
        "com.anydesk.anydeskandroid", "com.teamviewer.quicksupport.market", "com.teamviewer.host.market",
        "com.teamviewer.teamviewer.market.mobile", "com.carriez.flutter_hbb", "com.sand.airdroid", "com.sand.airmirror",
        "com.rsupport.mvagent", "com.google.chromeremotedesktop", "com.splashtop.sos", "com.zoho.assist.agent",
        "com.logmein.rescuemobile",
    )

    private val brandWords = Regex(
        "(?i)\\b(sbi|yono|hdfc|icici|axis bank|kotak|pnb|canara|phonepe|paytm|google pay|gpay|bhim|npci|rbi|" +
            "aadhaar|aadhar|uidai|parivahan|rto|e-?challan|traffic challan|digilocker|income tax|pm ?kisan|cyber ?crime|cbi|police)\\b"
    )
    private const val P = "android.permission."

    fun check(a: AppFacts): AppResult {
        val f = linkedSetOf<AppFlag>()
        // Pre-installed apps hold powerful permissions by design; scoring them would only cause noise.
        if (a.system) return AppResult(a, 0, f)
        var s = 0
        val sideloaded = a.installer !in stores
        fun flag(x: AppFlag, trustedPts: Int, sidePts: Int) { f += x; s += if (sideloaded) sidePts else trustedPts }
        if (sideloaded) flag(AppFlag.NOT_FROM_STORE, 0, 25)
        if (sideloaded && brandWords.containsMatchIn(a.label)) flag(AppFlag.FAKE_BRAND, 0, 40)
        if (a.pkg in remoteApps) flag(AppFlag.REMOTE_CONTROL, 30, 40)
        if (a.accessibilityOn) flag(AppFlag.SCREEN_CONTROL, 20, 40)
        if (P + "READ_SMS" in a.granted || P + "RECEIVE_SMS" in a.granted) flag(AppFlag.READS_SMS, 5, 25)
        if (a.notificationAccessOn) flag(AppFlag.READS_NOTIFICATIONS, 5, 20)
        if (a.deviceAdminOn) flag(AppFlag.DEVICE_ADMIN, 10, 25)
        if (P + "SYSTEM_ALERT_WINDOW" in a.granted) flag(AppFlag.DRAWS_OVER_APPS, 3, 10)
        if (P + "REQUEST_INSTALL_PACKAGES" in a.requested) flag(AppFlag.INSTALLS_APPS, 0, 10)
        if (!a.hasLauncherIcon) flag(AppFlag.NO_ICON, 0, 15)
        return AppResult(a, s.coerceAtMost(100), f)
    }
}

/** Decides whether a call notification title is a stranger. */
object CallerId {
    private val numberLike = Regex("""^[~+]?[\d\s()\-.\u00A0\u2011\u202A-\u202E]{6,}$""")

    fun key(title: String): String {
        val t = title.trim()
        return if (numberLike.matches(t)) t.filter(Char::isDigit).takeLast(10) else t.lowercase()
    }

    /** @param inContacts null when the contacts permission was not given. */
    fun isUnknown(title: String, inContacts: Boolean?): Boolean {
        val t = title.trim()
        if (inContacts == true) return false
        // WhatsApp puts "~" before a name the caller chose for themselves.
        return t.isEmpty() || t.startsWith("~") || numberLike.matches(t) || inContacts == false
    }
}
