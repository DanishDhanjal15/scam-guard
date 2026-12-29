package com.scamguard.core

import java.util.concurrent.TimeUnit

/** Things the phone can observe. None of these contain call audio or full chats. */
enum class EventType {
    CALL_ENDED, MISSED_KNOWN_CALL, SCAM_MESSAGE, SECRECY_MESSAGE,
    REMOTE_APP_ACTIVE, RISKY_APP_INSTALLED, ACCESSIBILITY_GRANTED, MONEY_APP_OPENED,
    GUARD_SHOWN, GUARD_LEFT, GUARD_CONTINUED, GUARD_SAID_SECRET,
    ALERT_SENT, ALERT_FAILED, SOS_PRESSED, MONITORING_STOPPED, MONITORING_STARTED,
}

/**
 * @param subject who/what the event is about: a caller key or a package name.
 * @param start for calls, when the call began; otherwise equal to [time].
 */
data class GuardEvent(
    val type: EventType,
    val time: Long,
    val subject: String = "",
    val detail: String = "",
    val start: Long = time,
    val unknownCaller: Boolean = false,
    val video: Boolean = false,
    val id: Long = 0,
)

data class ActiveCall(val key: String, val unknown: Boolean, val video: Boolean, val start: Long)

enum class Stage { THREAT, ISOLATION, CONTROL, MONEY }

enum class Reason(val stage: Stage) {
    SCAM_MESSAGE(Stage.THREAT),
    SECRECY_MESSAGE(Stage.ISOLATION),
    LONG_UNKNOWN_CALL(Stage.ISOLATION),
    VERY_LONG_UNKNOWN_CALL(Stage.ISOLATION),
    MISSED_FAMILY(Stage.ISOLATION),
    REPEAT_CALLER(Stage.ISOLATION),
    REMOTE_APP(Stage.CONTROL),
    RISKY_APP(Stage.CONTROL),
    ACCESSIBILITY(Stage.CONTROL),
    MONEY_APP_DURING_CALL(Stage.MONEY),
    MONEY_APP_AFTER_CALL(Stage.MONEY),
}

enum class Level { SAFE, WATCH, DANGER, EMERGENCY }

data class Signal(val reason: Reason, val points: Int, val value: Int = 0)

data class Assessment(val level: Level, val score: Int, val signals: List<Signal>) {
    val stages: Set<Stage> get() = signals.map { it.reason.stage }.toSet()
}

/** Hand-chosen starting values. They are not learned from real victims; tune with field data. */
data class Thresholds(
    val longVideoCall: Long = TimeUnit.MINUTES.toMillis(20),
    val longVoiceCall: Long = TimeUnit.MINUTES.toMillis(30),
    val veryLongCall: Long = TimeUnit.MINUTES.toMillis(60),
    val repeatCallMin: Long = TimeUnit.MINUTES.toMillis(10),
    /** Shorter unknown calls (delivery, cab) followed by a payment app are ordinary life. */
    val moneyCallMin: Long = TimeUnit.MINUTES.toMillis(3),
    val afterCallWindow: Long = TimeUnit.MINUTES.toMillis(30),
    val recent: Long = TimeUnit.HOURS.toMillis(24),
    val repeatWindow: Long = TimeUnit.DAYS.toMillis(7),
    val dayLength: Long = TimeUnit.DAYS.toMillis(1),
)

/**
 * Joins weak signals into one explainable assessment.
 * A single signal can never go beyond WATCH, however strong it is.
 */
class RiskEngine(private val t: Thresholds = Thresholds()) {

    fun assess(
        events: List<GuardEvent>,
        call: ActiveCall?,
        now: Long,
        trusted: Set<String> = emptySet(),
        zoneOffset: Long = 0,
    ): Assessment {
        val past = events.filter { it.time <= now }
        val recent = past.filter { now - it.time <= t.recent }
        val signals = mutableListOf<Signal>()
        fun add(r: Reason, points: Int, value: Int = 0) { signals += Signal(r, points, value) }

        val live = call?.takeIf { it.unknown && it.key !in trusted }
        val unknownCalls = past.filter {
            it.type == EventType.CALL_ENDED && it.unknownCaller && it.subject !in trusted
        }

        recent.count { it.type == EventType.SCAM_MESSAGE }.let { if (it > 0) add(Reason.SCAM_MESSAGE, 25, it) }
        if (recent.any { it.type == EventType.SECRECY_MESSAGE }) add(Reason.SECRECY_MESSAGE, 20)

        // Longest relevant unknown call: the live one, or one that ended a short while ago.
        val justEnded = unknownCalls.filter { now - it.time <= t.afterCallWindow }.maxByOrNull { it.time - it.start }
        val duration = maxOf(live?.let { now - it.start } ?: 0, justEnded?.let { it.time - it.start } ?: 0)
        val video = live?.video ?: justEnded?.video ?: false
        val isLong = duration >= if (video) t.longVideoCall else t.longVoiceCall
        if (isLong) {
            add(Reason.LONG_UNKNOWN_CALL, if (video) 25 else 20, minutes(duration))
            // Same underlying fact as above, so it adds points but is not a second independent signal.
            if (duration >= t.veryLongCall) add(Reason.VERY_LONG_UNKNOWN_CALL, 15, minutes(duration))
        }

        val callStart = live?.start ?: justEnded?.start
        val callEnd = if (live != null) now else justEnded?.time
        if (callStart != null && callEnd != null) {
            val missed = past.count { it.type == EventType.MISSED_KNOWN_CALL && it.time in callStart..callEnd }
            if (missed > 0) add(Reason.MISSED_FAMILY, if (missed >= 2) 20 else 10, missed)
        }

        // The same stranger, on different days: the pattern of a scam that is run over several days.
        val key = live?.key ?: justEnded?.subject
        if (!key.isNullOrEmpty()) {
            fun day(ms: Long) = Math.floorDiv(ms + zoneOffset, t.dayLength)
            val days = unknownCalls
                .filter { it.subject == key && now - it.time <= t.repeatWindow && it.time - it.start >= t.repeatCallMin }
                .map { day(it.start) }.toMutableSet()
            if (live != null) days += day(now)
            if (days.size >= 2) add(Reason.REPEAT_CALLER, if (days.size >= 3) 30 else 20, days.size)
        }

        if (recent.any { it.type == EventType.REMOTE_APP_ACTIVE }) add(Reason.REMOTE_APP, 25)
        if (recent.any { it.type == EventType.RISKY_APP_INSTALLED }) add(Reason.RISKY_APP, 15)
        if (recent.any { it.type == EventType.ACCESSIBILITY_GRANTED }) add(Reason.ACCESSIBILITY, 20)

        val opened = past.filter { it.type == EventType.MONEY_APP_OPENED }
        if (live != null && now - live.start >= t.moneyCallMin && opened.any { it.time >= live.start }) {
            add(Reason.MONEY_APP_DURING_CALL, 30)
        } else if (live == null && justEnded != null && isLong && opened.any { it.time >= justEnded.start }) {
            add(Reason.MONEY_APP_AFTER_CALL, 20)
        }

        val score = signals.sumOf { it.points }.coerceAtMost(100)
        val independent = signals.count { it.reason != Reason.VERY_LONG_UNKNOWN_CALL }
        val money = signals.any { it.reason.stage == Stage.MONEY }
        val level = when {
            independent >= 2 && money && score >= 55 -> Level.EMERGENCY
            independent >= 2 && score >= 45 -> Level.DANGER
            score >= 15 -> Level.WATCH
            else -> Level.SAFE
        }
        return Assessment(level, score, signals.sortedByDescending { it.points })
    }

    /** Whether to put the pause screen in front of a payment app that was just opened. */
    fun shouldGuard(a: Assessment) = a.stages.contains(Stage.MONEY) && a.level >= Level.DANGER

    private fun minutes(ms: Long) = TimeUnit.MILLISECONDS.toMinutes(ms).toInt()
}
