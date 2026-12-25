package dev.sawtstudio.flow

import kotlin.math.hypot
import kotlin.math.roundToInt

data class PointPx(val x: Int, val y: Int)

data class SizePx(val width: Int, val height: Int)

data class ScreenBoundsPx(
    val screenWidthPx: Int,
    val screenHeightPx: Int,
    val statusBarPx: Int = 0,
    val navBarPx: Int = 0,
    val imeTopPx: Int = 0, // 0 when keyboard is hidden
    val density: Float = 1f
) {
    private val safeDensity: Float = if (density.isFinite()) density.coerceIn(0.5f, 8f) else 1f
    fun dpToPx(dp: Float): Int = (dp * safeDensity).roundToInt()
    fun dpToPxF(dp: Float): Float = dp * safeDensity
}

data class EdgeSnapResult(
    val xPx: Int,
    val yPx: Int,
    val position: FreeEdgePosition
)

data class RecordingClusterLayout(
    val windowOrigin: PointPx,
    val totalWidthPx: Int,
    val totalHeightPx: Int,
    val confirmSizePx: Int,
    val wavePillWidthPx: Int,
    val wavePillHeightPx: Int,
    val cancelSizePx: Int,
    val gapPx: Int
)

data class SnoozeZoneEvaluation(
    val shouldRevealTarget: Boolean,
    val isCaptured: Boolean,
    val targetCenter: PointPx,
    val distancePx: Float,
    val proximityFraction: Float // 0f outside reveal radius -> 1f at exact center
)

/**
 * Pure-Kotlin Samsung/Android IME visibility classifier so keyboard detection is 100% unit-tested.
 *
 * Root-cause fix: Samsung One UI leaves a ~48dp (~144–168px) TYPE_INPUT_METHOD strip alive when
 * the keyboard is dismissed while a blinking cursor stays on a search bar! Requiring a real
 * keyboard height (>= max(180dp, 20% of screenHeight)) and excluding fullscreen empty wrappers
 * guarantees the floating bubble vanishes immediately when the keyboard lowers.
 */
object ImeWindowClassifier {
    const val MIN_IME_HEIGHT_DP = 180f
    const val MIN_IME_HEIGHT_FRACTION = 0.20f
    const val MAX_SINGLE_IME_FRACTION = 0.78f

    data class ImeWindowRect(
        val top: Int,
        val bottom: Int,
        val height: Int
    )

    data class ImeEvalResult(
        val visible: Boolean,
        val imeTopPx: Int
    )

    fun evaluate(
        imeRects: List<ImeWindowRect>,
        screenHeightPx: Int,
        density: Float
    ): ImeEvalResult {
        if (screenHeightPx <= 0 || imeRects.isEmpty()) return ImeEvalResult(false, 0)
        val safeDensity = if (density.isFinite()) density.coerceIn(0.5f, 8f) else 1f
        val minHeightPx = maxOf(
            (MIN_IME_HEIGHT_DP * safeDensity).roundToInt(),
            (screenHeightPx * MIN_IME_HEIGHT_FRACTION).roundToInt()
        )
        val maxReasonableHeightPx = (screenHeightPx * MAX_SINGLE_IME_FRACTION).roundToInt()
        val minTopPx = (screenHeightPx * 0.16f).roundToInt()
        val minBottomPx = (screenHeightPx * 0.65f).roundToInt()

        var bestTop = Int.MAX_VALUE
        var found = false
        for (r in imeRects) {
            if (r.height >= minHeightPx &&
                r.height <= maxReasonableHeightPx &&
                r.top >= minTopPx &&
                r.bottom >= minBottomPx
            ) {
                found = true
                if (r.top < bestTop) bestTop = r.top
            }
        }
        return if (found) ImeEvalResult(true, bestTop) else ImeEvalResult(false, 0)
    }
}

/**
 * Pure-Kotlin coordinate, sizing, edge-snap, recording-cluster, toast, and bottom-center snooze
 * geometry calculator driving FloatingPillService with zero android.* dependencies.
 */
object OverlayGeometry {
    const val EDGE_MARGIN_DP = 8f
    const val EDGE_DOT_MARGIN_DP = 2f
    const val VERTICAL_SAFE_MARGIN_DP = 14f
    const val IME_CLEARANCE_DP = 18f
    const val HORIZONTAL_SAFE_MARGIN_DP = 12f

    const val MINI_ICON_SIZE_DP = 28f
    const val EDGE_DOT_WIDTH_DP = 14f
    const val EDGE_DOT_HEIGHT_DP = 28f

    const val FLING_VELOCITY_THRESHOLD_DP_PER_SEC = 420f

    // Exact Wispr Flow Android recording cluster proportions: 40 + 6 + 82 + 6 + 40 = 174dp × 40dp
    const val CLUSTER_BUTTON_DP = 40f
    const val CLUSTER_WAVE_WIDTH_DP = 82f
    const val CLUSTER_HEIGHT_DP = 40f
    const val CLUSTER_GAP_DP = 6f
    const val THINKING_PILL_WIDTH_DP = 82f

    const val SNOOZE_REVEAL_Y_FRACTION = 0.72f
    const val SNOOZE_REVEAL_RADIUS_DP = 140f
    const val SNOOZE_CAPTURE_RADIUS_DP = 64f
    const val SNOOZE_TARGET_BOTTOM_OFFSET_DP = 84f

    fun idleBubbleSizePx(
        appearance: OverlayAppearance,
        shrunken: Boolean,
        density: Float
    ): SizePx {
        val safeDensity = if (density.isFinite()) density.coerceIn(0.5f, 8f) else 1f
        val clean = appearance.sanitized()
        if (!shrunken) {
            val side = (clean.bubbleSizeDp * safeDensity).roundToInt().coerceAtLeast(1)
            return SizePx(side, side)
        }
        return when (clean.autoShrinkMode) {
            ShrinkMode.MINI_ICON -> {
                val side = (MINI_ICON_SIZE_DP * safeDensity).roundToInt().coerceAtLeast(1)
                SizePx(side, side)
            }
            ShrinkMode.EDGE_DOT -> {
                val w = (EDGE_DOT_WIDTH_DP * safeDensity).roundToInt().coerceAtLeast(1)
                val h = (EDGE_DOT_HEIGHT_DP * safeDensity).roundToInt().coerceAtLeast(1)
                SizePx(w, h)
            }
        }
    }

    fun safeYRangePx(bounds: ScreenBoundsPx, viewHeightPx: Int): IntRange {
        val marginV = bounds.dpToPx(VERTICAL_SAFE_MARGIN_DP)
        val imeClearance = bounds.dpToPx(IME_CLEARANCE_DP)
        val minY = (bounds.statusBarPx + marginV).coerceAtLeast(0)
        val bottomLimit = if (bounds.imeTopPx > 0) {
            bounds.imeTopPx - imeClearance
        } else {
            bounds.screenHeightPx - bounds.navBarPx - marginV
        }
        val maxY = (bottomLimit - viewHeightPx).coerceAtLeast(minY)
        return minY..maxY
    }

    fun edgeCoordinatesForPosition(
        position: FreeEdgePosition,
        bounds: ScreenBoundsPx,
        viewSize: SizePx,
        isEdgeDot: Boolean = false
    ): PointPx {
        val pos = position.sanitized()
        val marginX = bounds.dpToPx(if (isEdgeDot) EDGE_DOT_MARGIN_DP else EDGE_MARGIN_DP)
        val maxX = (bounds.screenWidthPx - viewSize.width - marginX).coerceAtLeast(0)
        val x = if (pos.isRightEdge) maxX else marginX.coerceAtMost(maxX)

        val yRange = safeYRangePx(bounds, viewSize.height)
        val rawY = (bounds.screenHeightPx * pos.yFraction).roundToInt() - viewSize.height / 2
        val y = rawY.coerceIn(yRange.first, yRange.last)
        return PointPx(x, y)
    }

    fun computeEdgeSnap(
        currentX: Int,
        currentY: Int,
        velocityXPxPerSec: Float,
        bounds: ScreenBoundsPx,
        viewSize: SizePx,
        isEdgeDot: Boolean = false
    ): EdgeSnapResult {
        val flingThreshold = bounds.dpToPxF(FLING_VELOCITY_THRESHOLD_DP_PER_SEC)
        val centerX = currentX + viewSize.width / 2f
        val isRightEdge = when {
            velocityXPxPerSec >= flingThreshold -> true
            velocityXPxPerSec <= -flingThreshold -> false
            else -> centerX >= bounds.screenWidthPx / 2f
        }

        val yRange = safeYRangePx(bounds, viewSize.height)
        val clampedY = currentY.coerceIn(yRange.first, yRange.last)
        val rawFraction = if (bounds.screenHeightPx > 0) {
            (clampedY + viewSize.height / 2f) / bounds.screenHeightPx.toFloat()
        } else {
            FreeEdgePosition.DEFAULT_Y_FRACTION
        }
        val savedPosition = FreeEdgePosition(isRightEdge = isRightEdge, yFraction = rawFraction).sanitized()

        val marginX = bounds.dpToPx(if (isEdgeDot) EDGE_DOT_MARGIN_DP else EDGE_MARGIN_DP)
        val maxX = (bounds.screenWidthPx - viewSize.width - marginX).coerceAtLeast(0)
        val targetX = if (isRightEdge) maxX else marginX.coerceAtMost(maxX)

        return EdgeSnapResult(xPx = targetX, yPx = clampedY, position = savedPosition)
    }

    fun computeRecordingClusterLayout(
        anchorBubbleOrigin: PointPx,
        anchorBubbleSize: SizePx,
        appearance: OverlayAppearance,
        bounds: ScreenBoundsPx,
        isPushToTalk: Boolean = false
    ): RecordingClusterLayout {
        val clean = appearance.sanitized()
        val scale = (clean.bubbleSizeDp / OverlayAppearance.DEFAULT_BUBBLE_SIZE_DP.toFloat())
            .coerceIn(0.92f, 1.12f)

        var btnPx = bounds.dpToPx(CLUSTER_BUTTON_DP * scale).coerceAtLeast(1)
        var waveH = bounds.dpToPx(CLUSTER_HEIGHT_DP * scale).coerceAtLeast(btnPx)
        var waveW = bounds.dpToPx(CLUSTER_WAVE_WIDTH_DP * scale).coerceAtLeast(1)
        var gapPx = bounds.dpToPx(CLUSTER_GAP_DP).coerceAtLeast(1)

        val safePadX = bounds.dpToPx(HORIZONTAL_SAFE_MARGIN_DP)
        val availableWidth = (bounds.screenWidthPx - 2 * safePadX)
            .coerceAtLeast(bounds.screenWidthPx.coerceAtLeast(1))
            .coerceAtMost(bounds.screenWidthPx.coerceAtLeast(1))
        val targetMaxW = (bounds.screenWidthPx - 2 * safePadX)
            .coerceAtLeast(bounds.dpToPx(116f))
            .coerceAtMost(availableWidth)

        var totalW = btnPx * 2 + gapPx * 2 + waveW
        if (totalW > targetMaxW) {
            val minWaveW = bounds.dpToPx(44f)
            val reducedWave = (targetMaxW - btnPx * 2 - gapPx * 2).coerceAtLeast(minWaveW)
            waveW = reducedWave
            totalW = btnPx * 2 + gapPx * 2 + waveW
        }
        if (totalW > bounds.screenWidthPx && totalW > 0) {
            val factor = bounds.screenWidthPx.toFloat() / totalW.toFloat()
            btnPx = (btnPx * factor).toInt().coerceAtLeast(1)
            waveW = (waveW * factor).toInt().coerceAtLeast(1)
            waveH = (waveH * factor).toInt().coerceAtLeast(btnPx)
            gapPx = (gapPx * factor).toInt().coerceAtLeast(0)
            totalW = btnPx * 2 + gapPx * 2 + waveW
        }

        val yRange = safeYRangePx(bounds, waveH)
        val minX = safePadX.coerceAtMost((bounds.screenWidthPx - totalW).coerceAtLeast(0))
        val maxX = (bounds.screenWidthPx - totalW - safePadX).coerceAtLeast(minX)
        val bubbleCenterX = anchorBubbleOrigin.x + anchorBubbleSize.width / 2f
        val bubbleCenterY = anchorBubbleOrigin.y + anchorBubbleSize.height / 2

        val originX: Int
        val originY: Int

        if (isPushToTalk) {
            originY = if (bounds.imeTopPx > 0) {
                (bounds.imeTopPx - waveH - bounds.dpToPx(IME_CLEARANCE_DP))
                    .coerceIn(yRange.first, yRange.last)
            } else {
                (bubbleCenterY - waveH / 2).coerceIn(yRange.first, yRange.last)
            }
            originX = if (bubbleCenterX >= bounds.screenWidthPx / 2f) {
                val pttRightClearance = bounds.dpToPx(76f)
                (bounds.screenWidthPx - pttRightClearance - totalW).coerceIn(minX, maxX)
            } else {
                minX
            }
        } else if (bounds.imeTopPx > 0) {
            originX = (if (bubbleCenterX >= bounds.screenWidthPx / 2f) maxX else minX).coerceIn(minX, maxX)
            originY = (bounds.imeTopPx - waveH - bounds.dpToPx(IME_CLEARANCE_DP))
                .coerceIn(yRange.first, yRange.last)
        } else {
            originY = (bubbleCenterY - waveH / 2).coerceIn(yRange.first, yRange.last)
            val desiredX = if (bubbleCenterX >= bounds.screenWidthPx / 2f) {
                anchorBubbleOrigin.x + anchorBubbleSize.width - totalW
            } else {
                anchorBubbleOrigin.x
            }
            originX = desiredX.coerceIn(minX, maxX)
        }

        return RecordingClusterLayout(
            windowOrigin = PointPx(originX, originY),
            totalWidthPx = totalW,
            totalHeightPx = waveH,
            confirmSizePx = btnPx,
            wavePillWidthPx = waveW,
            wavePillHeightPx = waveH,
            cancelSizePx = btnPx,
            gapPx = gapPx
        )
    }

    fun snoozeTargetCenter(bounds: ScreenBoundsPx): PointPx {
        val x = bounds.screenWidthPx / 2
        val minY = bounds.statusBarPx + bounds.dpToPx(64f)
        val maxY = (bounds.screenHeightPx - bounds.dpToPx(36f)).coerceAtLeast(minY)
        val desiredY = bounds.screenHeightPx - bounds.navBarPx - bounds.dpToPx(SNOOZE_TARGET_BOTTOM_OFFSET_DP)
        return PointPx(x = x, y = desiredY.coerceIn(minY, maxY))
    }

    fun evaluateSnoozeZone(
        bubbleCenterX: Float,
        bubbleCenterY: Float,
        bounds: ScreenBoundsPx
    ): SnoozeZoneEvaluation {
        val target = snoozeTargetCenter(bounds)
        val dist = hypot((bubbleCenterX - target.x).toDouble(), (bubbleCenterY - target.y).toDouble()).toFloat()
        val captureRadiusPx = bounds.dpToPxF(SNOOZE_CAPTURE_RADIUS_DP).coerceAtLeast(1f)
        val rawRevealPx = bounds.dpToPxF(SNOOZE_REVEAL_RADIUS_DP).coerceAtLeast(1f)
        val revealRadiusPx = if (bounds.screenHeightPx > 0) {
            minOf(rawRevealPx, maxOf(captureRadiusPx + 1f, bounds.screenHeightPx * 0.28f))
        } else {
            rawRevealPx
        }
        val shouldReveal = bubbleCenterY > bounds.screenHeightPx * SNOOZE_REVEAL_Y_FRACTION ||
            dist <= revealRadiusPx
        val isCaptured = dist <= captureRadiusPx
        val proximity = (1f - dist / revealRadiusPx).coerceIn(0f, 1f)
        return SnoozeZoneEvaluation(
            shouldRevealTarget = shouldReveal,
            isCaptured = isCaptured,
            targetCenter = target,
            distancePx = dist,
            proximityFraction = proximity
        )
    }

    /**
     * Places the Undo / Thinking / Copy pill strictly ABOVE the keyboard (never buried behind
     * Samsung Keyboard at 78% screen height!). If an optional `preferredY` from the active
     * recording pill is given while IME top isn't reported, anchors cleanly in the upper half.
     */
    fun computeToastOrigin(
        viewWidthPx: Int,
        viewHeightPx: Int,
        bounds: ScreenBoundsPx,
        preferredAnchorY: Int? = null
    ): PointPx {
        val padX = bounds.dpToPx(HORIZONTAL_SAFE_MARGIN_DP)
        val minX = padX.coerceAtMost((bounds.screenWidthPx - viewWidthPx).coerceAtLeast(0))
        val maxX = (bounds.screenWidthPx - viewWidthPx - padX).coerceAtLeast(minX)
        val x = ((bounds.screenWidthPx - viewWidthPx) / 2).coerceIn(minX, maxX)

        val yRange = safeYRangePx(bounds, viewHeightPx)
        val safeUpperMaxY = (bounds.screenHeightPx * 0.50f).roundToInt() - viewHeightPx
        val rawY = when {
            bounds.imeTopPx > 0 -> {
                val aboveIme = bounds.imeTopPx - viewHeightPx - bounds.dpToPx(IME_CLEARANCE_DP)
                minOf(aboveIme, (bounds.screenHeightPx * 0.56f).roundToInt() - viewHeightPx)
            }
            preferredAnchorY != null && preferredAnchorY > 0 -> {
                minOf(preferredAnchorY, safeUpperMaxY)
            }
            else -> safeUpperMaxY
        }
        val y = rawY.coerceIn(yRange.first, yRange.last)
        return PointPx(x, y)
    }

    /**
     * Anchors the minimal Undo pill (`↩ تراجع` / `↩ Undo`) IN-PLACE on the SAME screen edge
     * where the bubble sits (zero jumping across screen!) strictly above the keyboard.
     */
    fun computeEdgeUndoOrigin(
        position: FreeEdgePosition,
        viewWidthPx: Int,
        viewHeightPx: Int,
        bounds: ScreenBoundsPx,
        preferredAnchorY: Int? = null
    ): PointPx {
        val pos = position.sanitized()
        val marginX = bounds.dpToPx(HORIZONTAL_SAFE_MARGIN_DP)
        val minX = marginX.coerceAtMost((bounds.screenWidthPx - viewWidthPx).coerceAtLeast(0))
        val maxX = (bounds.screenWidthPx - viewWidthPx - marginX).coerceAtLeast(minX)
        val x = if (pos.isRightEdge) maxX else minX

        val yRange = safeYRangePx(bounds, viewHeightPx)
        val safeUpperMaxY = (bounds.screenHeightPx * 0.52f).roundToInt() - viewHeightPx
        val rawY = when {
            bounds.imeTopPx > 0 -> {
                val aboveIme = bounds.imeTopPx - viewHeightPx - bounds.dpToPx(IME_CLEARANCE_DP)
                minOf(aboveIme, (bounds.screenHeightPx * 0.56f).roundToInt() - viewHeightPx)
            }
            preferredAnchorY != null && preferredAnchorY > 0 -> minOf(preferredAnchorY, safeUpperMaxY)
            else -> safeUpperMaxY
        }
        return PointPx(x, rawY.coerceIn(yRange.first, yRange.last))
    }

    fun clampWindowOrigin(
        x: Int,
        y: Int,
        viewWidthPx: Int,
        viewHeightPx: Int,
        bounds: ScreenBoundsPx
    ): PointPx {
        val padX = bounds.dpToPx(EDGE_MARGIN_DP)
        val minX = padX.coerceAtMost((bounds.screenWidthPx - viewWidthPx).coerceAtLeast(0))
        val maxX = (bounds.screenWidthPx - viewWidthPx - padX).coerceAtLeast(minX)
        val yRange = safeYRangePx(bounds, viewHeightPx)
        return PointPx(
            x = x.coerceIn(minX, maxX),
            y = y.coerceIn(yRange.first, yRange.last)
        )
    }
}
