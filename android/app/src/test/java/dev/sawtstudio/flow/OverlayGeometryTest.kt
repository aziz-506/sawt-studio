package dev.sawtstudio.flow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayGeometryTest {

    // Typical Samsung Galaxy S24/S25 FHD+ portrait screen (1080×2400 @ 3x density)
    private val phoneBounds = ScreenBoundsPx(
        screenWidthPx = 1080,
        screenHeightPx = 2400,
        statusBarPx = 96,
        navBarPx = 126,
        imeTopPx = 0,
        density = 3f
    )

    @Test
    fun idleBubbleSizePxHandlesFullMiniIconAndEdgeDot() {
        val full = OverlayGeometry.idleBubbleSizePx(OverlayAppearance.Default, shrunken = false, density = 3f)
        assertEquals(SizePx(126, 126), full)

        val mini = OverlayGeometry.idleBubbleSizePx(
            OverlayAppearance(autoShrinkMode = ShrinkMode.MINI_ICON),
            shrunken = true,
            density = 3f
        )
        assertEquals(SizePx(84, 84), mini)

        val dot = OverlayGeometry.idleBubbleSizePx(
            OverlayAppearance(autoShrinkMode = ShrinkMode.EDGE_DOT),
            shrunken = true,
            density = 3f
        )
        assertEquals(SizePx(42, 84), dot)
    }

    @Test
    fun safeYRangeClampsBetweenStatusBarAndImeOrNavBar() {
        val noIme = OverlayGeometry.safeYRangePx(phoneBounds, viewHeightPx = 126)
        assertEquals(96 + 42, noIme.first) // statusBar + 14dp
        assertEquals(2400 - 126 - 42 - 126, noIme.last)

        val withIme = OverlayGeometry.safeYRangePx(phoneBounds.copy(imeTopPx = 1520), viewHeightPx = 126)
        assertEquals(96 + 42, withIme.first)
        assertEquals(1520 - 54 - 126, withIme.last) // 18dp IME clearance = 54px
    }

    @Test
    fun safeYRangeNeverInvertsOnTinySplitScreen() {
        val tiny = phoneBounds.copy(screenHeightPx = 300, statusBarPx = 100, imeTopPx = 120)
        val range = OverlayGeometry.safeYRangePx(tiny, viewHeightPx = 126)
        assertTrue(range.first <= range.last)
    }

    @Test
    fun edgeCoordinatesPreserveLeftRightAndAvoidKeyboard() {
        val size = SizePx(126, 126)
        val right = OverlayGeometry.edgeCoordinatesForPosition(FreeEdgePosition(true, 0.50f), phoneBounds, size)
        assertEquals(1080 - 126 - 24, right.x) // 8dp edge margin = 24px

        val left = OverlayGeometry.edgeCoordinatesForPosition(FreeEdgePosition(false, 0.50f), phoneBounds, size)
        assertEquals(24, left.x)

        val edgeDotRight = OverlayGeometry.edgeCoordinatesForPosition(
            FreeEdgePosition(true, 0.50f),
            phoneBounds,
            SizePx(42, 84),
            isEdgeDot = true
        )
        assertEquals(1080 - 42 - 6, edgeDotRight.x) // 2dp edge dot margin = 6px

        // Low bubble lifts cleanly above open keyboard
        val lifted = OverlayGeometry.edgeCoordinatesForPosition(
            FreeEdgePosition(true, 0.85f),
            phoneBounds.copy(imeTopPx = 1500),
            size
        )
        assertTrue(lifted.y + size.height <= 1500 - 54)
    }

    @Test
    fun computeEdgeSnapUsesMidpointAtZeroVelocityAndPreservesContinuousY() {
        val size = SizePx(126, 126)
        val snapLeft = OverlayGeometry.computeEdgeSnap(
            currentX = 320,
            currentY = 915,
            velocityXPxPerSec = 0f,
            bounds = phoneBounds,
            viewSize = size
        )
        assertFalse(snapLeft.position.isRightEdge)
        assertEquals(24, snapLeft.xPx)
        assertEquals(915, snapLeft.yPx)
        // Continuous yFraction preserved (not snapped to 0.25/0.48/0.72!)
        assertEquals((915 + 63f) / 2400f, snapLeft.position.yFraction, 0.002f)

        val snapRight = OverlayGeometry.computeEdgeSnap(
            currentX = 620,
            currentY = 1380,
            velocityXPxPerSec = 0f,
            bounds = phoneBounds,
            viewSize = size
        )
        assertTrue(snapRight.position.isRightEdge)
        assertEquals(1080 - 126 - 24, snapRight.xPx)
        assertEquals(1380, snapRight.yPx)
    }

    @Test
    fun computeEdgeSnapRespectsHorizontalFlingVelocity() {
        val size = SizePx(126, 126)
        // Left side of screen but flung strongly rightward (> 420dp/s = 1260px/s)
        val flingRight = OverlayGeometry.computeEdgeSnap(
            currentX = 200,
            currentY = 1000,
            velocityXPxPerSec = 1800f,
            bounds = phoneBounds,
            viewSize = size
        )
        assertTrue(flingRight.position.isRightEdge)

        // Right side of screen but flung strongly leftward (< -1260px/s)
        val flingLeft = OverlayGeometry.computeEdgeSnap(
            currentX = 820,
            currentY = 1000,
            velocityXPxPerSec = -1800f,
            bounds = phoneBounds,
            viewSize = size
        )
        assertFalse(flingLeft.position.isRightEdge)
    }

    @Test
    fun recordingClusterLayoutIsCompactAndClampedInBounds() {
        val bubbleOrigin = PointPx(930, 1200)
        val bubbleSize = SizePx(126, 126)

        // With keyboard open: Wispr-exact 174dp × 40dp (40dp buttons, 6dp gaps, 82dp wave) strictly above IME
        val imeBounds = phoneBounds.copy(imeTopPx = 1560)
        val layout = OverlayGeometry.computeRecordingClusterLayout(
            anchorBubbleOrigin = bubbleOrigin,
            anchorBubbleSize = bubbleSize,
            appearance = OverlayAppearance.Default,
            bounds = imeBounds
        )
        val widthDp = layout.totalWidthPx / 3f
        val heightDp = layout.totalHeightPx / 3f
        assertTrue("Expected Wispr-exact width 170..178dp, was $widthDp", widthDp in 170f..178f)
        assertEquals(40f, heightDp, 1f)
        assertEquals(40 * 3, layout.confirmSizePx)
        assertEquals(40 * 3, layout.cancelSizePx)
        assertEquals(6 * 3, layout.gapPx)
        assertTrue(layout.windowOrigin.y + layout.totalHeightPx <= 1560 - 54)
        assertTrue(layout.windowOrigin.x >= 0)
        assertTrue(layout.windowOrigin.x + layout.totalWidthPx <= imeBounds.screenWidthPx)

        // Narrow split-screen (180dp wide): never overflows screen width!
        val narrow = phoneBounds.copy(screenWidthPx = 180 * 3)
        val narrowLayout = OverlayGeometry.computeRecordingClusterLayout(
            anchorBubbleOrigin = PointPx(400, 900),
            anchorBubbleSize = bubbleSize,
            appearance = OverlayAppearance(bubbleSizeDp = 54),
            bounds = narrow
        )
        assertTrue(narrowLayout.totalWidthPx <= narrow.screenWidthPx)
        assertTrue(narrowLayout.windowOrigin.x >= 0)
        assertTrue(narrowLayout.windowOrigin.x + narrowLayout.totalWidthPx <= narrow.screenWidthPx)
    }

    @Test
    fun samsungClosedImeStripIsIgnoredWhileRealKeyboardDetected() {
        // Closed Samsung One UI IME navigation strip: 48dp = 144px at 3x density (must return visible=false!)
        val closedStrip = ImeWindowClassifier.evaluate(
            imeRects = listOf(ImeWindowClassifier.ImeWindowRect(top = 2256, bottom = 2400, height = 144)),
            screenHeightPx = 2400,
            density = 3f
        )
        assertFalse(closedStrip.visible)
        assertEquals(0, closedStrip.imeTopPx)

        // Fullscreen empty transparent wrapper (must return visible=false!)
        val fullscreenWrapper = ImeWindowClassifier.evaluate(
            imeRects = listOf(ImeWindowClassifier.ImeWindowRect(top = 0, bottom = 2400, height = 2400)),
            screenHeightPx = 2400,
            density = 3f
        )
        assertFalse(fullscreenWrapper.visible)

        // Real open Samsung Keyboard (~920px tall, top=1480) -> visible=true, imeTopPx=1480!
        val realKeyboard = ImeWindowClassifier.evaluate(
            imeRects = listOf(ImeWindowClassifier.ImeWindowRect(top = 1480, bottom = 2400, height = 920)),
            screenHeightPx = 2400,
            density = 3f
        )
        assertTrue(realKeyboard.visible)
        assertEquals(1480, realKeyboard.imeTopPx)
    }

    @Test
    fun undoToastAlwaysClearsSamsungKeyboardAndNeverSinksTo78Percent() {
        val toastW = 204 * 3
        val toastH = 38 * 3

        // When keyboard is open at 1480px, Undo toast sits strictly above keyboard + 18dp clearance AND <= 56% height
        val imeBounds = phoneBounds.copy(imeTopPx = 1480)
        val posWithIme = OverlayGeometry.computeToastOrigin(toastW, toastH, imeBounds, preferredAnchorY = 1320)
        assertTrue(posWithIme.y + toastH <= 1480 - 54)
        assertTrue(posWithIme.y + toastH <= (2400 * 0.56f).toInt() + 2)

        // Even when imeTopPx is 0 (unreported), Undo toast stays in safe upper half (<= 50%), NEVER 78% behind keyboard!
        val posNoIme = OverlayGeometry.computeToastOrigin(toastW, toastH, phoneBounds, preferredAnchorY = null)
        assertTrue(posNoIme.y + toastH <= (2400 * 0.51f).toInt())
    }

    @Test
    fun edgeUndoOriginStaysOnSameBubbleEdgeAboveKeyboard() {
        val pillW = 104 * 3
        val pillH = 38 * 3
        val imeBounds = phoneBounds.copy(imeTopPx = 1480)

        // Right-edge bubble -> Undo pill stays anchored on RIGHT edge, strictly above keyboard
        val rightUndo = OverlayGeometry.computeEdgeUndoOrigin(
            position = FreeEdgePosition(isRightEdge = true, yFraction = 0.55f),
            viewWidthPx = pillW,
            viewHeightPx = pillH,
            bounds = imeBounds,
            preferredAnchorY = 1320
        )
        assertEquals(1080 - pillW - 12 * 3, rightUndo.x)
        assertTrue(rightUndo.y + pillH <= 1480 - 54)

        // Left-edge bubble -> Undo pill stays anchored on LEFT edge, strictly above keyboard
        val leftUndo = OverlayGeometry.computeEdgeUndoOrigin(
            position = FreeEdgePosition(isRightEdge = false, yFraction = 0.55f),
            viewWidthPx = pillW,
            viewHeightPx = pillH,
            bounds = imeBounds,
            preferredAnchorY = 1320
        )
        assertEquals(12 * 3, leftUndo.x)
        assertTrue(leftUndo.y + pillH <= 1480 - 54)
    }

    @Test
    fun snoozeZoneRevealAndMagneticCaptureBoundaries() {
        val target = OverlayGeometry.snoozeTargetCenter(phoneBounds)
        assertEquals(540, target.x)

        // Mid-screen: not revealed, not captured
        val mid = OverlayGeometry.evaluateSnoozeZone(540f, 1200f, phoneBounds)
        assertFalse(mid.shouldRevealTarget)
        assertFalse(mid.isCaptured)

        // Lower screen far edge (y = 75%): revealed, not captured
        val lowerEdge = OverlayGeometry.evaluateSnoozeZone(60f, 1800f, phoneBounds)
        assertTrue(lowerEdge.shouldRevealTarget)
        assertFalse(lowerEdge.isCaptured)

        // Inside 64dp (192px) capture radius: revealed & captured
        val insideCapture = OverlayGeometry.evaluateSnoozeZone(target.x + 120f, target.y - 80f, phoneBounds)
        assertTrue(insideCapture.shouldRevealTarget)
        assertTrue(insideCapture.isCaptured)
        assertTrue(insideCapture.proximityFraction > 0.5f)

        // Dragged back outside 64dp (72dp = 216px away): still revealed, NOT captured
        val outsideCapture = OverlayGeometry.evaluateSnoozeZone(target.x + 216f, target.y.toFloat(), phoneBounds)
        assertTrue(outsideCapture.shouldRevealTarget)
        assertFalse(outsideCapture.isCaptured)
    }

    @Test
    fun nonFiniteDensityNeverCrashesOrProducesExtremeSizes() {
        for (badDensity in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            val bubble = OverlayGeometry.idleBubbleSizePx(OverlayAppearance.Default, shrunken = false, density = badDensity)
            assertEquals(SizePx(42, 42), bubble)

            val badBounds = phoneBounds.copy(density = badDensity)
            assertEquals(12, badBounds.dpToPx(12f))
            assertEquals(12f, badBounds.dpToPxF(12f), 0.001f)

            val coords = OverlayGeometry.edgeCoordinatesForPosition(FreeEdgePosition.Default, badBounds, bubble)
            assertTrue(coords.x in 0..badBounds.screenWidthPx)
            assertTrue(coords.y in 0..badBounds.screenHeightPx)
        }
    }

    @Test
    fun shortLandscapeCapsSnoozeRevealRadiusToPreventMidScreenReveal() {
        val landscape = ScreenBoundsPx(
            screenWidthPx = 2400,
            screenHeightPx = 1080,
            statusBarPx = 72,
            navBarPx = 0,
            imeTopPx = 0,
            density = 3f
        )
        val target = OverlayGeometry.snoozeTargetCenter(landscape)
        // Mid-screen drag at y = 450px (41.7% height) should NOT prematurely reveal snooze target
        val midLandscape = OverlayGeometry.evaluateSnoozeZone(target.x.toFloat(), 450f, landscape)
        assertFalse(midLandscape.shouldRevealTarget)
        assertFalse(midLandscape.isCaptured)

        // Lower drag near target reveals and inside 64dp captures
        val nearTarget = OverlayGeometry.evaluateSnoozeZone(target.x.toFloat(), target.y - 240f, landscape)
        assertTrue(nearTarget.shouldRevealTarget)
        assertFalse(nearTarget.isCaptured)

        val insideTarget = OverlayGeometry.evaluateSnoozeZone(target.x.toFloat(), target.y - 100f, landscape)
        assertTrue(insideTarget.shouldRevealTarget)
        assertTrue(insideTarget.isCaptured)
    }
}
