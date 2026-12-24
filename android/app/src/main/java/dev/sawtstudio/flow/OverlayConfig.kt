package dev.sawtstudio.flow

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Shrunken resting state style when the overlay auto-shrinks after idle or inside search fields.
 */
enum class ShrinkMode(val key: String) {
    MINI_ICON("mini_icon"),   // 28dp × 28dp mini squircle
    EDGE_DOT("edge_dot");     // 14dp × 28dp edge-hugging frosted tab

    companion object {
        fun fromKey(key: String?): ShrinkMode =
            entries.firstOrNull { it.key == key } ?: MINI_ICON
    }
}

/**
 * Optical Liquid Glass tint style for the Android floating overlay and live preview.
 */
enum class GlassStyle(val key: String) {
    AUTO("auto"),
    CLEAR_LIGHT("clear_light"),
    OBSIDIAN_DARK("obsidian_dark"),
    VERMILION_TINT("vermilion_tint");

    companion object {
        fun fromKey(key: String?): GlassStyle =
            entries.firstOrNull { it.key == key } ?: AUTO
    }
}

/**
 * Contract A — Live customizable optical & ergonomic configuration for the Android floating overlay.
 * Pure Kotlin (zero android.* imports) for deterministic JVM unit testing.
 */
data class OverlayAppearance(
    val blurPercent: Int = DEFAULT_BLUR_PERCENT,
    val opacityPercent: Int = DEFAULT_OPACITY_PERCENT,
    val refractionPercent: Int = DEFAULT_REFRACTION_PERCENT,
    val bubbleSizeDp: Int = DEFAULT_BUBBLE_SIZE_DP,
    val autoShrinkEnabled: Boolean = true,
    val autoShrinkMode: ShrinkMode = ShrinkMode.MINI_ICON,
    val shrinkInSearchFields: Boolean = true,
    val idleDimPercent: Int = DEFAULT_IDLE_DIM_PERCENT,
    val glassStyle: GlassStyle = GlassStyle.AUTO,
    val snoozeMinutes: Int = DEFAULT_SNOOZE_MINUTES,
    val showOnlyOnInput: Boolean = true
) {
    fun sanitized(): OverlayAppearance = copy(
        blurPercent = blurPercent.coerceIn(MIN_BLUR_PERCENT, MAX_BLUR_PERCENT),
        opacityPercent = opacityPercent.coerceIn(MIN_OPACITY_PERCENT, MAX_OPACITY_PERCENT),
        refractionPercent = refractionPercent.coerceIn(MIN_REFRACTION_PERCENT, MAX_REFRACTION_PERCENT),
        bubbleSizeDp = snapBubbleSizeDp(bubbleSizeDp),
        idleDimPercent = idleDimPercent.coerceIn(MIN_IDLE_DIM_PERCENT, MAX_IDLE_DIM_PERCENT),
        snoozeMinutes = snapSnoozeMinutes(snoozeMinutes)
    )

    /** Maps blurPercent (0..100) linearly to SurfaceFlinger setBackgroundBlurRadius (0..64px). */
    fun blurRadiusPx(): Int {
        val clamped = blurPercent.coerceIn(MIN_BLUR_PERCENT, MAX_BLUR_PERCENT)
        return ((clamped / 100f) * MAX_BLUR_RADIUS_PX).roundToInt().coerceIn(0, MAX_BLUR_RADIUS_PX)
    }

    /**
     * Translucent surface tint alpha (0.15..0.95).
     * When hardware cross-window blur is unavailable/disabled, boosts alpha by +0.24 (capped at 0.95)
     * so controls stay crisply readable over both pure white and pure black apps.
     */
    fun opacityAlpha(crossWindowBlurEnabled: Boolean = true): Float {
        val base = opacityPercent.coerceIn(MIN_OPACITY_PERCENT, MAX_OPACITY_PERCENT) / 100f
        return if (crossWindowBlurEnabled) {
            base
        } else {
            (base + BLUR_FALLBACK_ALPHA_BOOST).coerceAtMost(MAX_OPACITY_PERCENT / 100f)
        }
    }

    /** Idle dim alpha multiplier (0.30..1.00). */
    fun idleDimAlpha(): Float =
        idleDimPercent.coerceIn(MIN_IDLE_DIM_PERCENT, MAX_IDLE_DIM_PERCENT) / 100f

    /** AGSL lens refraction strength in dp (0..26dp). */
    fun refractionStrengthDp(): Float =
        (refractionPercent.coerceIn(MIN_REFRACTION_PERCENT, MAX_REFRACTION_PERCENT) / 100f) * MAX_REFRACTION_DP

    /** AGSL subtle RGB chromatic dispersion in dp (0..3.2dp). */
    fun dispersionDp(): Float =
        (refractionPercent.coerceIn(MIN_REFRACTION_PERCENT, MAX_REFRACTION_PERCENT) / 100f) * MAX_DISPERSION_DP

    /** Normalized refraction factor (0..1) for AGSL shader uniforms. */
    fun refractionNormalized(): Float =
        refractionPercent.coerceIn(MIN_REFRACTION_PERCENT, MAX_REFRACTION_PERCENT) / 100f

    /** G2-squircle corner radius (~31% of bubble size -> 13.02dp at default 42dp). */
    fun bubbleCornerRadiusDp(): Float = snapBubbleSizeDp(bubbleSizeDp) * SQUIRCLE_RADIUS_RATIO

    /**
     * Only VERMILION_TINT fills a vermilion backdrop behind the mascot;
     * AUTO, CLEAR_LIGHT, and OBSIDIAN_DARK render a translucent Liquid Glass silhouette.
     */
    fun drawVermilionMascotBg(): Boolean = glassStyle == GlassStyle.VERMILION_TINT

    companion object {
        const val DEFAULT_BLUR_PERCENT = 55
        const val MIN_BLUR_PERCENT = 0
        const val MAX_BLUR_PERCENT = 100
        const val MAX_BLUR_RADIUS_PX = 64

        const val DEFAULT_OPACITY_PERCENT = 62
        const val MIN_OPACITY_PERCENT = 15
        const val MAX_OPACITY_PERCENT = 95
        const val BLUR_FALLBACK_ALPHA_BOOST = 0.24f

        const val DEFAULT_REFRACTION_PERCENT = 65
        const val MIN_REFRACTION_PERCENT = 0
        const val MAX_REFRACTION_PERCENT = 100
        const val MAX_REFRACTION_DP = 26f
        const val MAX_DISPERSION_DP = 3.2f

        const val DEFAULT_BUBBLE_SIZE_DP = 42
        val ALLOWED_BUBBLE_SIZES_DP: List<Int> = listOf(36, 42, 48, 54)
        const val SQUIRCLE_RADIUS_RATIO = 0.31f

        const val DEFAULT_IDLE_DIM_PERCENT = 78
        const val MIN_IDLE_DIM_PERCENT = 30
        const val MAX_IDLE_DIM_PERCENT = 100

        const val DEFAULT_SNOOZE_MINUTES = 15
        val ALLOWED_SNOOZE_MINUTES: List<Int> = listOf(10, 15, 30, 60)

        val Default = OverlayAppearance()

        /** Snaps any Int to nearest allowed stop; exact ties deterministically pick the lower stop. */
        fun snapToStop(value: Int, allowedStops: List<Int>): Int =
            allowedStops.minBy { abs(it.toLong() - value.toLong()) }

        fun snapBubbleSizeDp(sizeDp: Int): Int = snapToStop(sizeDp, ALLOWED_BUBBLE_SIZES_DP)
        fun snapSnoozeMinutes(minutes: Int): Int = snapToStop(minutes, ALLOWED_SNOOZE_MINUTES)
    }
}

/**
 * Contract A — Continuous edge-docked position replacing rigid 6-slot DockSlot quantization.
 * Pure Kotlin (zero android.* imports).
 */
data class FreeEdgePosition(
    val isRightEdge: Boolean = true,
    val yFraction: Float = DEFAULT_Y_FRACTION
) {
    fun sanitized(): FreeEdgePosition = copy(
        yFraction = if (yFraction.isNaN()) {
            DEFAULT_Y_FRACTION
        } else {
            yFraction.coerceIn(MIN_Y_FRACTION, MAX_Y_FRACTION)
        }
    )

    companion object {
        const val DEFAULT_Y_FRACTION = 0.62f
        const val MIN_Y_FRACTION = 0.08f
        const val MAX_Y_FRACTION = 0.88f

        val Default = FreeEdgePosition()

        /**
         * One-time backward migration from legacy `dock_slot` SharedPreferences key
         * when `overlay_y_fraction` is absent.
         * Returns Default (isRightEdge=true, yFraction=0.62f) when slotKey is null/blank/unknown.
         */
        fun fromLegacyDockSlotKey(slotKey: String?): FreeEdgePosition = when (slotKey) {
            "right_top" -> FreeEdgePosition(isRightEdge = true, yFraction = 0.25f)
            "right_mid" -> FreeEdgePosition(isRightEdge = true, yFraction = 0.48f)
            "right_bottom" -> FreeEdgePosition(isRightEdge = true, yFraction = 0.72f)
            "left_top" -> FreeEdgePosition(isRightEdge = false, yFraction = 0.25f)
            "left_mid" -> FreeEdgePosition(isRightEdge = false, yFraction = 0.48f)
            "left_bottom" -> FreeEdgePosition(isRightEdge = false, yFraction = 0.72f)
            else -> Default
        }.sanitized()

        @Suppress("DEPRECATION")
        fun fromLegacyDockSlot(slot: DockSlot): FreeEdgePosition =
            FreeEdgePosition(isRightEdge = slot.isRightEdge, yFraction = slot.verticalFraction).sanitized()
    }
}
