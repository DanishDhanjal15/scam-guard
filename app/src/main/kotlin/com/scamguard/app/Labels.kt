package com.scamguard.app

import com.scamguard.core.*

fun TextFlag.label() = when (this) {
    TextFlag.FAKE_AUTHORITY -> R.string.t_authority
    TextFlag.ARREST_THREAT -> R.string.t_threat
    TextFlag.SECRECY -> R.string.t_secrecy
    TextFlag.MONEY_DEMAND -> R.string.t_money
    TextFlag.OTP_REQUEST -> R.string.t_otp
    TextFlag.ACCOUNT_BLOCK -> R.string.t_block
    TextFlag.REMOTE_ACCESS -> R.string.t_remote
    TextFlag.APK_FILE -> R.string.t_apk
    TextFlag.SUSPICIOUS_LINK -> R.string.t_link
    TextFlag.EASY_MONEY -> R.string.t_easy
    TextFlag.REFUND_BAIT -> R.string.t_refund
    TextFlag.URGENCY -> R.string.t_urgency
}

fun LinkFlag.label() = when (this) {
    LinkFlag.APK_DOWNLOAD -> R.string.l_apk
    LinkFlag.SHORTENER -> R.string.l_short
    LinkFlag.RAW_IP -> R.string.l_ip
    LinkFlag.LOOKALIKE -> R.string.l_look
    LinkFlag.PUNYCODE -> R.string.l_puny
    LinkFlag.NOT_HTTPS -> R.string.l_http
    LinkFlag.HIDDEN_TARGET -> R.string.l_hidden
    LinkFlag.UNUSUAL_ENDING -> R.string.l_ending
}

fun UpiFlag.label() = when (this) {
    UpiFlag.AMOUNT_ALREADY_SET -> R.string.u_amount
    UpiFlag.NAME_IS_AUTHORITY -> R.string.u_authority
    UpiFlag.NAME_MISSING -> R.string.u_noname
    UpiFlag.BAD_ADDRESS -> R.string.u_bad
    UpiFlag.NOTE_SUSPICIOUS -> R.string.u_note
}

fun AppFlag.label() = when (this) {
    AppFlag.NOT_FROM_STORE -> R.string.a_store
    AppFlag.FAKE_BRAND -> R.string.a_brand
    AppFlag.SCREEN_CONTROL -> R.string.a_screen
    AppFlag.READS_SMS -> R.string.a_sms
    AppFlag.READS_NOTIFICATIONS -> R.string.a_notif
    AppFlag.DRAWS_OVER_APPS -> R.string.a_overlay
    AppFlag.DEVICE_ADMIN -> R.string.a_admin
    AppFlag.INSTALLS_APPS -> R.string.a_install
    AppFlag.REMOTE_CONTROL -> R.string.a_remote
    AppFlag.NO_ICON -> R.string.a_icon
}

fun android.content.Context.describe(e: GuardEvent): String {
    val app by lazy { Apps.label(this, e.subject) }
    val mins = ((e.time - e.start) / 60_000).toInt()
    return when (e.type) {
        EventType.CALL_ENDED -> if (e.detail == Watcher.UNSURE) getString(R.string.e_call_unsure, mins) else getString(if (e.unknownCaller) R.string.e_call_unknown else R.string.e_call_known, e.detail.ifBlank { getString(R.string.e_hidden) }, mins)
        EventType.MISSED_KNOWN_CALL -> getString(R.string.e_missed, e.detail)
        EventType.SCAM_MESSAGE -> getString(R.string.e_scam, e.subject, e.detail.split(',').mapNotNull { f ->
            runCatching { getString(TextFlag.valueOf(f).label()) }.getOrNull() }.joinToString(", "))
        EventType.SECRECY_MESSAGE -> getString(R.string.e_secrecy, e.subject)
        EventType.REMOTE_APP_ACTIVE -> getString(R.string.e_remote, app)
        EventType.RISKY_APP_INSTALLED -> getString(R.string.e_app, e.detail)
        EventType.ACCESSIBILITY_GRANTED -> getString(R.string.e_access, e.detail)
        EventType.MONEY_APP_OPENED -> getString(R.string.e_money, app)
        EventType.GUARD_SHOWN -> getString(R.string.e_guard, app)
        EventType.GUARD_LEFT -> getString(R.string.e_left)
        EventType.GUARD_CONTINUED -> getString(R.string.e_continued, app)
        EventType.GUARD_SAID_SECRET -> getString(R.string.e_said_secret)
        EventType.ALERT_SENT -> getString(R.string.e_sent, e.subject)
        EventType.ALERT_FAILED -> getString(R.string.e_failed)
        EventType.SOS_PRESSED -> getString(R.string.e_sos)
        EventType.MONITORING_STOPPED -> getString(R.string.e_stop)
        EventType.MONITORING_STARTED -> getString(R.string.e_start)
    }
}
