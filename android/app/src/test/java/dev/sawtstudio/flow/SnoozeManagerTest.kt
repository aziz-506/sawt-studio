package dev.sawtstudio.flow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class SnoozeManagerTest {

    @Test
    fun snoozeLifecycleStartCountdownAndExactExpiry() {
        val state = SnoozeState()
        val t0 = 1_700_000_000_000L

        assertFalse(state.isSnoozed(t0))
        assertEquals(0L, state.remainingSeconds(t0))
        assertEquals("00:00", state.formatCountdown(t0))

        val until = state.startSnooze(durationMinutes = 15, nowMs = t0)
        assertEquals(t0 + 900_000L, until)
        assertTrue(state.isSnoozed(t0))
        assertEquals(900L, state.remainingSeconds(t0))
        assertEquals(15, state.remainingMinutesCeil(t0))
        assertEquals("15:00", state.formatCountdown(t0))

        // Halfway + fractional second (ceiling seconds)
        val halfway = t0 + 450_200L
        assertTrue(state.isSnoozed(halfway))
        assertEquals(450L, state.remainingSeconds(halfway))
        assertEquals(8, state.remainingMinutesCeil(halfway))

        // 1ms before expiry -> still snoozed, 1s and 1m ceil left (never prints "0 د")
        val justBefore = until - 1L
        assertTrue(state.isSnoozed(justBefore))
        assertEquals(1L, state.remainingSeconds(justBefore))
        assertEquals(1, state.remainingMinutesCeil(justBefore))
        assertEquals("00:01", state.formatCountdown(justBefore))

        // Exact expiry -> awake!
        assertFalse(state.isSnoozed(until))
        assertEquals(0L, state.remainingSeconds(until))
        assertEquals(0, state.remainingMinutesCeil(until))
        assertEquals("00:00", state.formatCountdown(until))

        // Past expiry
        assertFalse(state.isSnoozed(until + 60_000L))
    }

    @Test
    fun endSnoozeAndZeroDurationImmediatelyWake() {
        val state = SnoozeState()
        val t0 = 1_000_000L
        state.startSnooze(15, t0)
        assertTrue(state.isSnoozed(t0))

        state.endSnooze()
        assertFalse(state.isSnoozed(t0))
        assertEquals(0L, state.snoozeUntilEpochMs.value)

        assertEquals(0L, state.startSnooze(0, t0))
        assertFalse(state.isSnoozed(t0))
        assertEquals(0L, state.startSnooze(-10, t0))
        assertFalse(state.isSnoozed(t0))
    }

    @Test
    fun hydrateClearsExpiredAndRestoresActiveSnooze() {
        val state = SnoozeState()
        val now = 2_000_000L

        state.hydrate(persistedUntilEpochMs = now - 5_000L, nowMs = now)
        assertFalse(state.isSnoozed(now))
        assertEquals(0L, state.snoozeUntilEpochMs.value)

        state.hydrate(persistedUntilEpochMs = now + 300_000L, nowMs = now)
        assertTrue(state.isSnoozed(now))
        assertEquals(300L, state.remainingSeconds(now))
    }

    @Test
    fun canAutoStartOverlayBlockedWhileSnoozed() {
        val state = SnoozeState()
        val t0 = 5_000_000L
        assertTrue(state.canAutoStartOverlay(t0))

        val until = state.startSnooze(15, t0)
        assertFalse(state.canAutoStartOverlay(t0 + 10_000L))
        assertTrue(state.canAutoStartOverlay(until))

        state.startSnooze(15, until)
        state.endSnooze()
        assertTrue(state.canAutoStartOverlay(until + 1_000L))
    }

    @Test
    fun doubleShakeIgnoresRestAndSingleShake() {
        val detector = DoubleShakeDetector()
        // Resting gravity ~1.0g
        assertFalse(detector.onAcceleration(0f, 0f, 9.81f, timestampMs = 1000L))
        // Single firm shake (~2.8g)
        assertFalse(detector.onAcceleration(27.5f, 0f, 0f, timestampMs = 1200L))
        // Back to rest
        assertFalse(detector.onAcceleration(0f, 0f, 9.81f, timestampMs = 1500L))
    }

    @Test
    fun doubleShakeRejectsSingleJoltReboundAndContinuousVibration() {
        val detector = DoubleShakeDetector()
        // Consecutive high-G samples every 60ms (no deceleration valley, < 220ms spacing)
        assertFalse(detector.onAcceleration(28f, 0f, 0f, timestampMs = 1000L))
        assertFalse(detector.onAcceleration(27f, 0f, 0f, timestampMs = 1060L))
        assertFalse(detector.onAcceleration(26f, 0f, 0f, timestampMs = 1120L))
        assertFalse(detector.onAcceleration(25f, 0f, 0f, timestampMs = 1180L))
        assertFalse(detector.onAcceleration(25f, 0f, 0f, timestampMs = 1240L))
    }

    @Test
    fun doubleShakeTriggersOnTwoFirmShakesWithin1200ms() {
        val detector = DoubleShakeDetector()
        // Shake 1
        assertFalse(detector.onAcceleration(26.5f, 0f, 0f, timestampMs = 1000L))
        // Clean valley (1.0g)
        assertFalse(detector.onAcceleration(0f, 0f, 9.81f, timestampMs = 1160L))
        // Shake 2 at +480ms -> triggers!
        assertTrue(detector.onAcceleration(-26.5f, 0f, 0f, timestampMs = 1480L))

        // Sparse 2-sample trigger after reset
        detector.reset()
        assertFalse(detector.onAcceleration(27f, 0f, 0f, timestampMs = 5000L))
        assertTrue(detector.onAcceleration(27f, 0f, 0f, timestampMs = 5500L))
    }

    @Test
    fun doubleShakeExpiresAfter1200msWindow() {
        val detector = DoubleShakeDetector()
        assertFalse(detector.onAcceleration(27f, 0f, 0f, timestampMs = 1000L))
        assertFalse(detector.onAcceleration(0f, 0f, 9.81f, timestampMs = 1200L))
        // 1350ms later (> 1200ms window): does NOT trigger, re-anchors as shake #1
        assertFalse(detector.onAcceleration(27f, 0f, 0f, timestampMs = 2350L))
        assertFalse(detector.onAcceleration(0f, 0f, 9.81f, timestampMs = 2500L))
        // 450ms after re-anchored shake -> triggers!
        assertTrue(detector.onAcceleration(27f, 0f, 0f, timestampMs = 2800L))
    }

    @Test
    fun doubleShakeEnforcesPostTriggerCooldown() {
        val detector = DoubleShakeDetector()
        assertFalse(detector.onAcceleration(27f, 0f, 0f, timestampMs = 1000L))
        assertFalse(detector.onAcceleration(0f, 0f, 9.81f, timestampMs = 1150L))
        assertTrue(detector.onAcceleration(27f, 0f, 0f, timestampMs = 1450L))

        // Within 1500ms cooldown -> ignored
        assertFalse(detector.onAcceleration(27f, 0f, 0f, timestampMs = 1800L))
        assertFalse(detector.onAcceleration(0f, 0f, 9.81f, timestampMs = 1950L))
        assertFalse(detector.onAcceleration(27f, 0f, 0f, timestampMs = 2300L))

        // After cooldown (1450 + 1500 = 2950ms) -> works again
        assertFalse(detector.onAcceleration(27f, 0f, 0f, timestampMs = 3100L))
        assertFalse(detector.onAcceleration(0f, 0f, 9.81f, timestampMs = 3250L))
        assertTrue(detector.onAcceleration(27f, 0f, 0f, timestampMs = 3550L))
    }

    @Test
    fun doubleShakeBlockedWhenScreenLockedOrBankingAppAndResetsPartialShake() {
        val detector = DoubleShakeDetector()
        // Shake 1 while screen locked must not pair with shake 2 after unlock
        assertFalse(detector.onAcceleration(28f, 0f, 0f, timestampMs = 1000L, isScreenLocked = true))
        assertFalse(detector.onAcceleration(28f, 0f, 0f, timestampMs = 1400L, isScreenLocked = false))

        // Blocked inside banking app
        detector.reset()
        assertFalse(detector.onAcceleration(28f, 0f, 0f, timestampMs = 2000L, isRestrictedBankingApp = true))
        assertFalse(detector.onAcceleration(0f, 0f, 9.81f, timestampMs = 2150L, isRestrictedBankingApp = true))
        assertFalse(detector.onAcceleration(28f, 0f, 0f, timestampMs = 2450L, isRestrictedBankingApp = true))

        // NaN / Infinity safety
        detector.reset()
        assertFalse(detector.onAcceleration(Float.NaN, 0f, 0f, timestampMs = 3000L))
        assertFalse(detector.onAcceleration(Float.POSITIVE_INFINITY, 0f, 0f, timestampMs = 3500L))
    }

    @Test
    fun snoozeStateGuardsLongOverflowNegativeHydrateAndArabicLocaleDigits() {
        val state = SnoozeState()

        // startSnooze near Long.MAX_VALUE must saturate instead of wrapping negative
        val saturated1 = state.startSnooze(durationMinutes = 15, nowMs = Long.MAX_VALUE)
        assertEquals(Long.MAX_VALUE, saturated1)
        assertTrue(state.isSnoozed(Long.MAX_VALUE - 1L))

        val saturated2 = state.startSnooze(durationMinutes = Int.MAX_VALUE, nowMs = Long.MAX_VALUE)
        assertEquals(Long.MAX_VALUE, saturated2)
        assertTrue(state.isSnoozed(Long.MAX_VALUE - 1L))

        // remainingSeconds & remainingMinutesCeil at diffMs == Long.MAX_VALUE must not overflow
        state.hydrate(persistedUntilEpochMs = Long.MAX_VALUE, nowMs = 0L)
        assertTrue(state.isSnoozed(0L))
        assertEquals(9_223_372_036_854_776L, state.remainingSeconds(0L))
        assertEquals(Int.MAX_VALUE, state.remainingMinutesCeil(0L))
        assertFalse(state.formatCountdown(0L).contains('-'))

        // hydrate must never store negative timestamps
        state.hydrate(persistedUntilEpochMs = -500L, nowMs = -1_000L)
        assertEquals(0L, state.snoozeUntilEpochMs.value)
        assertFalse(state.isSnoozed(-1_000L))

        // formatCountdown must produce ASCII digits even under Arabic locale (ar_SA)
        val prevLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale("ar", "SA"))
            state.startSnooze(durationMinutes = 15, nowMs = 1_000_000L)
            assertEquals("15:00", state.formatCountdown(1_000_000L))
            assertEquals("00:01", state.formatCountdown(1_000_000L + 899_999L))
            assertEquals("00:00", state.formatCountdown(1_000_000L + 900_000L))
        } finally {
            Locale.setDefault(prevLocale)
        }
    }

    @Test
    fun doubleShakeRejectsDipThenContinuous50HzAcAnd2gHover() {
        // DS-02: 3g@1000 -> brief 20ms 1g dip@1020 -> continuous 3g every 20ms
        val d1 = DoubleShakeDetector()
        assertFalse(d1.onAcceleration(29.5f, 0f, 0f, timestampMs = 1000L))
        assertFalse(d1.onAcceleration(0f, 0f, 9.81f, timestampMs = 1020L))
        for (t in 1040L..1400L step 20L) {
            assertFalse("Unexpected trigger during continuous vibration at t=$t", d1.onAcceleration(29.5f, 0f, 0f, timestampMs = t))
        }

        // DS-03: 50Hz AC alternating 3g/1g every 20ms
        val d2 = DoubleShakeDetector()
        var high = true
        for (t in 1000L..2000L step 20L) {
            val fired = if (high) {
                d2.onAcceleration(29.5f, 0f, 0f, timestampMs = t)
            } else {
                d2.onAcceleration(0f, 0f, 9.81f, timestampMs = t)
            }
            assertFalse("Unexpected trigger during 50Hz AC vibration at t=$t", fired)
            high = !high
        }

        // DS-hover-2g-no-valley: hovers at 2.0g (> 1.60g rearm) with no rest valley
        val d3 = DoubleShakeDetector()
        assertFalse(d3.onAcceleration(29.5f, 0f, 0f, timestampMs = 1000L))
        assertFalse(d3.onAcceleration(19.6f, 0f, 0f, timestampMs = 1100L))
        assertFalse(d3.onAcceleration(19.6f, 0f, 0f, timestampMs = 1200L))
        assertFalse(d3.onAcceleration(29.5f, 0f, 0f, timestampMs = 1400L))
    }

    @Test
    fun doubleShakeSupportsZeroNegativeTimestampsOutOfOrderAndClockBackJump() {
        // DS-09: timestampMs == 0L must not be dropped as sentinel
        val dZero = DoubleShakeDetector()
        assertFalse(dZero.onAcceleration(29.5f, 0f, 0f, timestampMs = 0L))
        assertFalse(dZero.onAcceleration(0f, 0f, 9.81f, timestampMs = 150L))
        assertTrue(dZero.onAcceleration(29.5f, 0f, 0f, timestampMs = 400L))

        // DS-10: negative timestamps work identically
        val dNeg = DoubleShakeDetector()
        assertFalse(dNeg.onAcceleration(29.5f, 0f, 0f, timestampMs = -1000L))
        assertFalse(dNeg.onAcceleration(0f, 0f, 9.81f, timestampMs = -850L))
        assertTrue(dNeg.onAcceleration(29.5f, 0f, 0f, timestampMs = -600L))

        // DS-11: out-of-order stale sample must NOT corrupt lastHighGMs
        val dOoo = DoubleShakeDetector()
        assertFalse(dOoo.onAcceleration(29.5f, 0f, 0f, timestampMs = 1000L))
        assertFalse(dOoo.onAcceleration(29.5f, 0f, 0f, timestampMs = 1100L))
        assertFalse(dOoo.onAcceleration(29.5f, 0f, 0f, timestampMs = 1200L))
        assertFalse(dOoo.onAcceleration(29.5f, 0f, 0f, timestampMs = 500L)) // stale out-of-order
        assertFalse(dOoo.onAcceleration(29.5f, 0f, 0f, timestampMs = 1220L))

        // Backwards clock jump recovers cleanly from cooldown instead of getting permanently trapped
        val dBack = DoubleShakeDetector()
        assertFalse(dBack.onAcceleration(29.5f, 0f, 0f, timestampMs = 10_000L))
        assertFalse(dBack.onAcceleration(0f, 0f, 9.81f, timestampMs = 10_150L))
        assertTrue(dBack.onAcceleration(29.5f, 0f, 0f, timestampMs = 10_400L))
        // Jump backwards to t=1000 (9400ms backwards > 1500ms cooldown)
        assertFalse(dBack.onAcceleration(29.5f, 0f, 0f, timestampMs = 1_000L))
        assertFalse(dBack.onAcceleration(0f, 0f, 9.81f, timestampMs = 1_150L))
        assertTrue(dBack.onAcceleration(29.5f, 0f, 0f, timestampMs = 1_400L))
    }
}
