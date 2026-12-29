package com.scamguard.core

import com.scamguard.core.EventType.*
import kotlin.test.*

class RiskEngineTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val day = 24 * hour
    private val now = 100 * day + 12 * hour
    private val e = RiskEngine()
    private fun live(mins: Long, video: Boolean = true, key: String = "9876543210", unknown: Boolean = true) =
        ActiveCall(key, unknown, video, now - mins * min)
    private fun call(endAgo: Long, mins: Long, key: String = "9876543210", video: Boolean = true, unknown: Boolean = true) =
        GuardEvent(CALL_ENDED, now - endAgo, key, start = now - endAgo - mins * min, unknownCaller = unknown, video = video)
    private fun ev(t: EventType, ago: Long = 0) = GuardEvent(t, now - ago)

    @Test fun quietPhoneIsSafe() = assertEquals(Level.SAFE, e.assess(emptyList(), null, now).level)

    @Test fun longCallFromSavedContactIsSafe() =
        assertEquals(Level.SAFE, e.assess(listOf(ev(MONEY_APP_OPENED)), live(180, unknown = false), now).level)

    @Test fun deliveryCallThenPaymentIsNotGuarded() {
        val two = e.assess(listOf(ev(MONEY_APP_OPENED)), live(2, video = false), now)
        assertEquals(Level.SAFE, two.level)
        val five = e.assess(listOf(ev(MONEY_APP_OPENED)), live(5, video = false), now)
        assertEquals(Level.WATCH, five.level); assertFalse(e.shouldGuard(five))
    }

    @Test fun oneSignalNeverPassesWatch() {
        assertEquals(Level.WATCH, e.assess(emptyList(), live(25), now).level)
        assertEquals(Level.WATCH, e.assess(emptyList(), live(600), now).level)
        assertEquals(Level.WATCH, e.assess(listOf(ev(REMOTE_APP_ACTIVE)), null, now).level)
    }

    @Test fun threatPlusLongCallIsDanger() =
        assertEquals(Level.DANGER, e.assess(listOf(ev(SCAM_MESSAGE, hour)), live(25), now).level)

    @Test fun missedFamilyCallsPlusLongCallIsDanger() {
        val a = e.assess(listOf(ev(MISSED_KNOWN_CALL, 5 * min), ev(MISSED_KNOWN_CALL, 2 * min)), live(25), now)
        assertEquals(Level.DANGER, a.level)
        assertEquals(2, a.signals.first { it.reason == Reason.MISSED_FAMILY }.value)
    }

    @Test fun missedCallsBeforeTheUnknownCallDoNotCount() {
        val a = e.assess(listOf(ev(MISSED_KNOWN_CALL, 2 * hour)), live(25), now)
        assertTrue(a.signals.none { it.reason == Reason.MISSED_FAMILY })
    }

    @Test fun bankAppDuringLongUnknownCallIsEmergencyAndGuarded() {
        val a = e.assess(listOf(ev(MONEY_APP_OPENED)), live(25), now)
        assertEquals(Level.EMERGENCY, a.level); assertTrue(e.shouldGuard(a))
    }

    @Test fun voiceCallIsGuardedToo() =
        assertTrue(e.shouldGuard(e.assess(listOf(ev(MONEY_APP_OPENED)), live(35, video = false), now)))

    @Test fun bankAppSoonAfterCallStillCounts() {
        val a = e.assess(listOf(call(10 * min, 90), ev(MONEY_APP_OPENED)), null, now)
        assertEquals(Level.EMERGENCY, a.level)
        val later = e.assess(listOf(call(5 * hour, 90), ev(MONEY_APP_OPENED)), null, now)
        assertEquals(Level.SAFE, later.level)
    }

    @Test fun sameStrangerOverSeveralDaysRaisesRisk() {
        val h = listOf(call(day, 50), call(2 * day, 40))
        val a = e.assess(h, live(5), now)
        assertEquals(3, a.signals.first { it.reason == Reason.REPEAT_CALLER }.value)
        assertTrue(e.assess(listOf(call(day, 50, key = "other")), live(5), now).signals.isEmpty())
        assertTrue(e.assess(listOf(call(9 * day, 50)), live(5), now).signals.isEmpty())
        assertTrue(e.assess(listOf(call(day, 2)), live(5), now).signals.isEmpty())
    }

    @Test fun callerMarkedAsKnownIsIgnored() {
        val a = e.assess(listOf(call(day, 50), ev(MONEY_APP_OPENED)), live(60), now, trusted = setOf("9876543210"))
        assertEquals(Level.SAFE, a.level)
    }

    @Test fun oldSignalsExpire() =
        assertEquals(Level.SAFE, e.assess(listOf(ev(SCAM_MESSAGE, 2 * day), ev(REMOTE_APP_ACTIVE, 2 * day)), null, now).level)
}
