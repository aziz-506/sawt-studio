package dev.sawtstudio.flow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayConfigTest {

    @Test
    fun defaultAppearanceMatchesContractA() {
        val d = OverlayAppearance.Default
        assertEquals(55, d.blurPercent)
        assertEquals(58, d.opacityPercent)
        assertEquals(72, d.refractionPercent)
        assertEquals(42, d.bubbleSizeDp)
        assertFalse(d.autoShrinkEnabled)
        assertEquals(ShrinkMode.MINI_ICON, d.autoShrinkMode)
        assertFalse(d.shrinkInSearchFields)
        assertEquals(86, d.idleDimPercent)
        assertEquals(GlassStyle.AUTO, d.glassStyle)
        assertEquals(15, d.snoozeMinutes)
        assertTrue(d.showOnlyOnInput)
    }

    @Test
    fun sanitizedClampsAllContinuousPercentages() {
        val under = OverlayAppearance(
            blurPercent = -50,
            opacityPercent = 0,
            refractionPercent = -10,
            idleDimPercent = 5
        ).sanitized()
        assertEquals(0, under.blurPercent)
        assertEquals(15, under.opacityPercent)
        assertEquals(0, under.refractionPercent)
        assertEquals(30, under.idleDimPercent)

        val over = OverlayAppearance(
            blurPercent = 180,
            opacityPercent = 100,
            refractionPercent = 250,
            idleDimPercent = 140
        ).sanitized()
        assertEquals(100, over.blurPercent)
        assertEquals(95, over.opacityPercent)
        assertEquals(100, over.refractionPercent)
        assertEquals(100, over.idleDimPercent)
    }

    @Test
    fun bubbleSizeSnapsToAllowedStops() {
        assertEquals(36, OverlayAppearance.snapBubbleSizeDp(0))
        assertEquals(36, OverlayAppearance.snapBubbleSizeDp(36))
        assertEquals(36, OverlayAppearance.snapBubbleSizeDp(39)) // exact tie -> lower stop
        assertEquals(42, OverlayAppearance.snapBubbleSizeDp(40))
        assertEquals(42, OverlayAppearance.snapBubbleSizeDp(42))
        assertEquals(48, OverlayAppearance.snapBubbleSizeDp(46))
        assertEquals(48, OverlayAppearance.snapBubbleSizeDp(48))
        assertEquals(54, OverlayAppearance.snapBubbleSizeDp(52))
        assertEquals(54, OverlayAppearance.snapBubbleSizeDp(54))
        assertEquals(54, OverlayAppearance.snapBubbleSizeDp(100))
    }

    @Test
    fun snoozeMinutesSnapsToAllowedStops() {
        assertEquals(10, OverlayAppearance.snapSnoozeMinutes(-5))
        assertEquals(10, OverlayAppearance.snapSnoozeMinutes(10))
        assertEquals(15, OverlayAppearance.snapSnoozeMinutes(13))
        assertEquals(15, OverlayAppearance.snapSnoozeMinutes(15))
        assertEquals(30, OverlayAppearance.snapSnoozeMinutes(24))
        assertEquals(30, OverlayAppearance.snapSnoozeMinutes(30))
        assertEquals(60, OverlayAppearance.snapSnoozeMinutes(50))
        assertEquals(60, OverlayAppearance.snapSnoozeMinutes(60))
        assertEquals(60, OverlayAppearance.snapSnoozeMinutes(180))
    }

    @Test
    fun blurPercentMapsLinearlyTo0Through64Px() {
        assertEquals(0, OverlayAppearance(blurPercent = -10).blurRadiusPx())
        assertEquals(0, OverlayAppearance(blurPercent = 0).blurRadiusPx())
        assertEquals(32, OverlayAppearance(blurPercent = 50).blurRadiusPx())
        assertEquals(35, OverlayAppearance(blurPercent = 55).blurRadiusPx())
        assertEquals(64, OverlayAppearance(blurPercent = 100).blurRadiusPx())
        assertEquals(64, OverlayAppearance(blurPercent = 200).blurRadiusPx())
    }

    @Test
    fun opacityAlphaBoostsWhenCrossWindowBlurDisabled() {
        val def = OverlayAppearance(opacityPercent = 62)
        assertEquals(0.62f, def.opacityAlpha(crossWindowBlurEnabled = true), 0.0001f)
        assertEquals(0.86f, def.opacityAlpha(crossWindowBlurEnabled = false), 0.0001f)

        val high = OverlayAppearance(opacityPercent = 90)
        assertEquals(0.90f, high.opacityAlpha(crossWindowBlurEnabled = true), 0.0001f)
        assertEquals(0.95f, high.opacityAlpha(crossWindowBlurEnabled = false), 0.0001f)
    }

    @Test
    fun drawVermilionMascotBgOnlyTrueForVermilionTint() {
        assertFalse(OverlayAppearance(glassStyle = GlassStyle.AUTO).drawVermilionMascotBg())
        assertFalse(OverlayAppearance(glassStyle = GlassStyle.CLEAR_LIGHT).drawVermilionMascotBg())
        assertFalse(OverlayAppearance(glassStyle = GlassStyle.OBSIDIAN_DARK).drawVermilionMascotBg())
        assertTrue(OverlayAppearance(glassStyle = GlassStyle.VERMILION_TINT).drawVermilionMascotBg())
    }

    @Test
    fun bubbleCornerRadiusIs31PercentSquircle() {
        assertEquals(13.02f, OverlayAppearance(bubbleSizeDp = 42).bubbleCornerRadiusDp(), 0.01f)
        assertEquals(11.16f, OverlayAppearance(bubbleSizeDp = 36).bubbleCornerRadiusDp(), 0.01f)
        assertEquals(14.88f, OverlayAppearance(bubbleSizeDp = 48).bubbleCornerRadiusDp(), 0.01f)
    }

    @Test
    fun freeEdgePositionClampsBoundsAndNan() {
        assertEquals(0.56f, FreeEdgePosition.Default.yFraction, 0.0001f)
        assertTrue(FreeEdgePosition.Default.isRightEdge)

        assertEquals(0.08f, FreeEdgePosition(yFraction = 0.0f).sanitized().yFraction, 0.0001f)
        assertEquals(0.88f, FreeEdgePosition(yFraction = 1.0f).sanitized().yFraction, 0.0001f)
        assertEquals(0.56f, FreeEdgePosition(yFraction = Float.NaN).sanitized().yFraction, 0.0001f)
        assertEquals(0.08f, FreeEdgePosition(yFraction = Float.NEGATIVE_INFINITY).sanitized().yFraction, 0.0001f)
        assertEquals(0.88f, FreeEdgePosition(yFraction = Float.POSITIVE_INFINITY).sanitized().yFraction, 0.0001f)
    }

    @Test
    fun legacyDockSlotMigrationMapsAllSixSlotsAndFreshDefault() {
        assertEquals(FreeEdgePosition(true, 0.25f), FreeEdgePosition.fromLegacyDockSlotKey("right_top"))
        assertEquals(FreeEdgePosition(true, 0.48f), FreeEdgePosition.fromLegacyDockSlotKey("right_mid"))
        assertEquals(FreeEdgePosition(true, 0.72f), FreeEdgePosition.fromLegacyDockSlotKey("right_bottom"))
        assertEquals(FreeEdgePosition(false, 0.25f), FreeEdgePosition.fromLegacyDockSlotKey("left_top"))
        assertEquals(FreeEdgePosition(false, 0.48f), FreeEdgePosition.fromLegacyDockSlotKey("left_mid"))
        assertEquals(FreeEdgePosition(false, 0.72f), FreeEdgePosition.fromLegacyDockSlotKey("left_bottom"))

        // Fresh install / unknown key uses new Contract A default (true, 0.56f)
        assertEquals(FreeEdgePosition(true, 0.56f), FreeEdgePosition.fromLegacyDockSlotKey(null))
        assertEquals(FreeEdgePosition(true, 0.56f), FreeEdgePosition.fromLegacyDockSlotKey(""))
        assertEquals(FreeEdgePosition(true, 0.56f), FreeEdgePosition.fromLegacyDockSlotKey("invalid_slot"))
    }

    @Test
    fun enumFromKeyRoundTripAndFallback() {
        for (m in ShrinkMode.entries) {
            assertEquals(m, ShrinkMode.fromKey(m.key))
        }
        assertEquals(ShrinkMode.MINI_ICON, ShrinkMode.fromKey("unknown"))

        for (s in GlassStyle.entries) {
            assertEquals(s, GlassStyle.fromKey(s.key))
        }
        assertEquals(GlassStyle.AUTO, GlassStyle.fromKey("unknown"))
    }

    @Test
    fun snapToStopHandlesIntMinValueWithoutOverflow() {
        assertEquals(36, OverlayAppearance.snapBubbleSizeDp(Int.MIN_VALUE))
        assertEquals(36, OverlayAppearance.snapBubbleSizeDp(Int.MIN_VALUE + 54))
        assertEquals(54, OverlayAppearance.snapBubbleSizeDp(Int.MAX_VALUE))

        assertEquals(10, OverlayAppearance.snapSnoozeMinutes(Int.MIN_VALUE))
        assertEquals(10, OverlayAppearance.snapSnoozeMinutes(Int.MIN_VALUE + 60))
        assertEquals(60, OverlayAppearance.snapSnoozeMinutes(Int.MAX_VALUE))

        val sanitized = OverlayAppearance(
            bubbleSizeDp = Int.MIN_VALUE,
            snoozeMinutes = Int.MIN_VALUE
        ).sanitized()
        assertEquals(36, sanitized.bubbleSizeDp)
        assertEquals(10, sanitized.snoozeMinutes)
    }
}
