package dev.sawtstudio.flow

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.Path as ComposePath
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class MascotMood { IDLE, LISTENING, THINKING, HAPPY }

object SawtBrand {
    const val VERMILION_INT = 0xFFFF421C.toInt()
    const val VERMILION_DARK_INT = 0xFFD93210.toInt()
    const val BG_DARK_INT = 0xFF0E0B0A.toInt()
    const val SURFACE_DARK_INT = 0xFF191413.toInt()
    const val BORDER_DARK_INT = 0xFF2D2422.toInt()
    const val WHITE_INT = 0xFFFFFFFF.toInt()
    const val MUTED_INT = 0xFFA69B97.toInt()

    val Vermilion = ComposeColor(0xFFFF421C)
    val VermilionSoft = ComposeColor(0x28FF421C)
    val Obsidian = ComposeColor(0xFF0E0B0A)
    val Surface = ComposeColor(0xFF181312)
    val SurfaceElevated = ComposeColor(0xFF221B19)
    val Border = ComposeColor(0xFF2E2523)
    val White = ComposeColor(0xFFFFFFFF)
    val Muted = ComposeColor(0xFFA89D99)
}

/**
 * Shared procedural geometry matching the user's Gemini Sawt Mascot video:
 * - Organic 3-peak white soundwave blob grounded flat along the bottom edge.
 * - Independent Left / Center / Right peak dynamics (center peak leaps tall when speaking!).
 * - Two expressive vertical vermilion oval eyes that blink into crisp horizontal lines,
 *   glance left-right while thinking, widen while listening, and squint happily when done.
 */
data class MascotPose(
    val leftPeakY: Float,    // normalized 0..1 from top (smaller = taller!)
    val centerPeakY: Float,
    val rightPeakY: Float,
    val leftValleyY: Float,
    val rightValleyY: Float,
    val eyeScaleY: Float,    // 1.0 = normal oval, 0.08 = crisp flat blink line
    val eyeScaleX: Float,    // 1.0 = normal, 0.72 = narrow curious eyes, 1.15 = round excited
    val eyeOffsetX: Float,   // -0.05..+0.05 gaze shift
    val eyeOffsetY: Float,   // -0.04..+0.04 vertical bob
    val happySquint: Boolean
)

fun computeMascotPose(timeSec: Float, mood: MascotMood, voiceAmp: Float): MascotPose {
    // Periodic natural blink every ~3.4s (lasts 0.16s)
    val blinkCycle = timeSec % 3.45f
    val blinkClose = when {
        blinkCycle in 3.18f..3.25f -> (blinkCycle - 3.18f) / 0.07f
        blinkCycle in 3.25f..3.33f -> 1f - (blinkCycle - 3.25f) / 0.08f
        else -> 0f
    }.coerceIn(0f, 1f)

    return when (mood) {
        MascotMood.IDLE -> {
            val w1 = sin(timeSec * 2.1f) * 0.032f
            val w2 = sin(timeSec * 1.7f + 1.1f) * 0.042f
            val w3 = sin(timeSec * 2.3f + 2.2f) * 0.032f
            val gaze = sin(timeSec * 0.85f) * 0.022f
            MascotPose(
                leftPeakY = 0.32f + w1,
                centerPeakY = 0.16f + w2,
                rightPeakY = 0.31f + w3,
                leftValleyY = 0.55f + (w1 + w2) * 0.4f,
                rightValleyY = 0.54f + (w2 + w3) * 0.4f,
                eyeScaleY = 1f - blinkClose * 0.92f,
                eyeScaleX = 1f + blinkClose * 0.12f,
                eyeOffsetX = gaze,
                eyeOffsetY = w2 * 0.35f,
                happySquint = false
            )
        }

        MascotMood.LISTENING -> {
            val a = voiceAmp.coerceIn(0.12f, 1f)
            // Dramatic expressive peaks straight from the Gemini mascot video!
            val pL = 0.40f - a * 0.22f * (0.65f + 0.35f * sin(timeSec * 9.5f))
            val pC = 0.28f - a * 0.23f * (0.72f + 0.28f * sin(timeSec * 11.2f + 0.9f))
            val pR = 0.39f - a * 0.21f * (0.65f + 0.35f * sin(timeSec * 8.8f + 2.1f))
            MascotPose(
                leftPeakY = pL.coerceIn(0.14f, 0.48f),
                centerPeakY = pC.coerceIn(0.05f, 0.36f),
                rightPeakY = pR.coerceIn(0.14f, 0.48f),
                leftValleyY = (0.56f - a * 0.07f).coerceIn(0.45f, 0.60f),
                rightValleyY = (0.55f - a * 0.07f).coerceIn(0.45f, 0.60f),
                eyeScaleY = (0.95f + a * 0.18f) * (1f - blinkClose * 0.88f),
                eyeScaleX = 0.96f + a * 0.18f,
                eyeOffsetX = sin(timeSec * 3.8f) * 0.014f,
                eyeOffsetY = -a * 0.032f,
                happySquint = false
            )
        }

        MascotMood.THINKING -> {
            // Travelling left -> center -> right wave + narrow scanning eyes (Row 2 Col 2 of Gemini video)
            val waveL = sin(timeSec * 5.2f)
            val waveC = sin(timeSec * 5.2f - 1.15f)
            val waveR = sin(timeSec * 5.2f - 2.3f)
            MascotPose(
                leftPeakY = 0.34f - waveL * 0.11f,
                centerPeakY = 0.26f - waveC * 0.13f,
                rightPeakY = 0.33f - waveR * 0.11f,
                leftValleyY = 0.54f - (waveL + waveC) * 0.04f,
                rightValleyY = 0.53f - (waveC + waveR) * 0.04f,
                eyeScaleY = 0.92f * (1f - blinkClose * 0.9f),
                eyeScaleX = 0.72f,
                eyeOffsetX = sin(timeSec * 3.4f) * 0.045f,
                eyeOffsetY = cos(timeSec * 5.2f) * 0.015f,
                happySquint = false
            )
        }

        MascotMood.HAPPY -> {
            val bounce = absFloat(sin(timeSec * 6.5f)) * 0.05f
            MascotPose(
                leftPeakY = 0.30f - bounce,
                centerPeakY = 0.14f - bounce * 1.2f,
                rightPeakY = 0.29f - bounce,
                leftValleyY = 0.52f - bounce * 0.4f,
                rightValleyY = 0.51f - bounce * 0.4f,
                eyeScaleY = 0.65f,
                eyeScaleX = 1.18f,
                eyeOffsetX = 0f,
                eyeOffsetY = -bounce * 0.5f,
                happySquint = true
            )
        }
    }
}

private fun absFloat(v: Float): Float = if (v < 0f) -v else v

/**
 * Native Android View (60fps) for FloatingPillService — renders the live animated Sawt Mascot
 * over solid Vermilion (#FF421C) or transparent backdrop.
 */
class SawtMascotNativeView(
    context: Context,
    private val drawVermilionBg: Boolean = true,
    private val cornerRadiusPx: Float = 0f
) : View(context) {

    @Volatile var mood: MascotMood = MascotMood.IDLE
    @Volatile private var targetAmp: Float = 0.18f
    private var smoothAmp: Float = 0.18f
    private var startNs: Long = System.nanoTime()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = SawtBrand.VERMILION_INT
        style = Paint.Style.FILL
    }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = SawtBrand.VERMILION_INT
        style = Paint.Style.FILL
    }
    private val happyEyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = SawtBrand.VERMILION_INT
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val bodyPath = Path()
    private val clipPath = Path()
    private val rect = RectF()
    private val eyeRect = RectF()

    private val animTick = object : Runnable {
        override fun run() {
            smoothAmp += (targetAmp - smoothAmp) * 0.34f
            targetAmp = (targetAmp * 0.90f).coerceAtLeast(0.14f)
            invalidate()
            postOnAnimation(this)
        }
    }

    fun pushVoiceAmplitude(amp: Float) {
        targetAmp = amp.coerceIn(0.14f, 1.0f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startNs = System.nanoTime()
        postOnAnimation(animTick)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(animTick)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val t = (System.nanoTime() - startNs) / 1_000_000_000f
        val pose = computeMascotPose(t, mood, smoothAmp)

        canvas.save()
        if (cornerRadiusPx > 0f) {
            rect.set(0f, 0f, w, h)
            clipPath.reset()
            clipPath.addRoundRect(rect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)
            canvas.clipPath(clipPath)
        }

        if (drawVermilionBg) {
            canvas.drawRect(0f, 0f, w, h, bgPaint)
        }

        // Exact smooth 3-peak soundwave mascot silhouette matching sawt_mascot_logo.jpg
        bodyPath.reset()
        bodyPath.moveTo(0f, h)
        bodyPath.lineTo(0f, h * 0.78f)
        // Left shoulder -> Left peak (0.185, leftPeakY)
        bodyPath.cubicTo(
            w * 0.03f, h * (pose.leftPeakY + 0.12f),
            w * 0.11f, h * pose.leftPeakY,
            w * 0.185f, h * pose.leftPeakY
        )
        // Left peak -> Left valley (0.305, leftValleyY)
        bodyPath.cubicTo(
            w * 0.245f, h * pose.leftPeakY,
            w * 0.255f, h * pose.leftValleyY,
            w * 0.305f, h * pose.leftValleyY
        )
        // Left valley -> Center peak (0.50, centerPeakY)
        bodyPath.cubicTo(
            w * 0.365f, h * pose.leftValleyY,
            w * 0.405f, h * pose.centerPeakY,
            w * 0.50f, h * pose.centerPeakY
        )
        // Center peak -> Right valley (0.695, rightValleyY)
        bodyPath.cubicTo(
            w * 0.595f, h * pose.centerPeakY,
            w * 0.635f, h * pose.rightValleyY,
            w * 0.695f, h * pose.rightValleyY
        )
        // Right valley -> Right peak (0.815, rightPeakY)
        bodyPath.cubicTo(
            w * 0.745f, h * pose.rightValleyY,
            w * 0.755f, h * pose.rightPeakY,
            w * 0.815f, h * pose.rightPeakY
        )
        // Right peak -> Right shoulder -> Bottom edge
        bodyPath.cubicTo(
            w * 0.89f, h * pose.rightPeakY,
            w * 0.97f, h * (pose.rightPeakY + 0.12f),
            w, h * 0.78f
        )
        bodyPath.lineTo(w, h)
        bodyPath.close()
        canvas.drawPath(bodyPath, bodyPaint)

        // Two iconic vermilion oval eyes
        val eyeCy = h * (0.775f + pose.eyeOffsetY)
        val eyeRx = w * 0.062f * pose.eyeScaleX
        val eyeRy = (h * 0.122f * pose.eyeScaleY).coerceAtLeast(h * 0.013f)
        val leftCx = w * (0.405f + pose.eyeOffsetX)
        val rightCx = w * (0.595f + pose.eyeOffsetX)

        if (pose.happySquint) {
            happyEyePaint.strokeWidth = (w * 0.055f).coerceAtLeast(4f)
            val arcW = w * 0.12f
            val arcH = h * 0.10f
            eyeRect.set(leftCx - arcW / 2f, eyeCy - arcH / 2f, leftCx + arcW / 2f, eyeCy + arcH / 2f)
            canvas.drawArc(eyeRect, 195f, 150f, false, happyEyePaint)
            eyeRect.set(rightCx - arcW / 2f, eyeCy - arcH / 2f, rightCx + arcW / 2f, eyeCy + arcH / 2f)
            canvas.drawArc(eyeRect, 195f, 150f, false, happyEyePaint)
        } else {
            eyeRect.set(leftCx - eyeRx, eyeCy - eyeRy, leftCx + eyeRx, eyeCy + eyeRy)
            canvas.drawOval(eyeRect, eyePaint)
            eyeRect.set(rightCx - eyeRx, eyeCy - eyeRy, rightCx + eyeRx, eyeCy + eyeRy)
            canvas.drawOval(eyeRect, eyePaint)
        }

        canvas.restore()
    }
}

/**
 * Jetpack Compose 60fps Animated Sawt Mascot for MainActivity Hero & Brand Marks.
 */
@Composable
fun SawtMascotAnimated(
    modifier: Modifier = Modifier,
    mood: MascotMood = MascotMood.IDLE,
    voiceAmp: Float = 0.25f,
    backgroundColor: ComposeColor = SawtBrand.Vermilion
) {
    var timeSec by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        val start = System.nanoTime()
        while (isActive) {
            withFrameNanos { now ->
                timeSec = (now - start) / 1_000_000_000f
            }
        }
    }

    val pose = computeMascotPose(timeSec, mood, voiceAmp)

    ComposeCanvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@ComposeCanvas

        drawRect(color = backgroundColor)

        val path = ComposePath().apply {
            moveTo(0f, h)
            lineTo(0f, h * 0.78f)
            cubicTo(
                w * 0.03f, h * (pose.leftPeakY + 0.12f),
                w * 0.11f, h * pose.leftPeakY,
                w * 0.185f, h * pose.leftPeakY
            )
            cubicTo(
                w * 0.245f, h * pose.leftPeakY,
                w * 0.255f, h * pose.leftValleyY,
                w * 0.305f, h * pose.leftValleyY
            )
            cubicTo(
                w * 0.365f, h * pose.leftValleyY,
                w * 0.405f, h * pose.centerPeakY,
                w * 0.50f, h * pose.centerPeakY
            )
            cubicTo(
                w * 0.595f, h * pose.centerPeakY,
                w * 0.635f, h * pose.rightValleyY,
                w * 0.695f, h * pose.rightValleyY
            )
            cubicTo(
                w * 0.745f, h * pose.rightValleyY,
                w * 0.755f, h * pose.rightPeakY,
                w * 0.815f, h * pose.rightPeakY
            )
            cubicTo(
                w * 0.89f, h * pose.rightPeakY,
                w * 0.97f, h * (pose.rightPeakY + 0.12f),
                w, h * 0.78f
            )
            lineTo(w, h)
            close()
        }
        drawPath(path = path, color = ComposeColor.White)

        val eyeCy = h * (0.775f + pose.eyeOffsetY)
        val eyeRx = w * 0.062f * pose.eyeScaleX
        val eyeRy = (h * 0.122f * pose.eyeScaleY).coerceAtLeast(h * 0.013f)
        val leftCx = w * (0.405f + pose.eyeOffsetX)
        val rightCx = w * (0.595f + pose.eyeOffsetX)

        if (pose.happySquint) {
            val arcW = w * 0.12f
            val arcH = h * 0.10f
            val sw = (w * 0.055f).coerceAtLeast(4f)
            drawArc(
                color = SawtBrand.Vermilion,
                startAngle = 195f,
                sweepAngle = 150f,
                useCenter = false,
                topLeft = Offset(leftCx - arcW / 2f, eyeCy - arcH / 2f),
                size = Size(arcW, arcH),
                style = Stroke(width = sw, cap = StrokeCap.Round)
            )
            drawArc(
                color = SawtBrand.Vermilion,
                startAngle = 195f,
                sweepAngle = 150f,
                useCenter = false,
                topLeft = Offset(rightCx - arcW / 2f, eyeCy - arcH / 2f),
                size = Size(arcW, arcH),
                style = Stroke(width = sw, cap = StrokeCap.Round)
            )
        } else {
            drawOval(
                color = SawtBrand.Vermilion,
                topLeft = Offset(leftCx - eyeRx, eyeCy - eyeRy),
                size = Size(eyeRx * 2f, eyeRy * 2f)
            )
            drawOval(
                color = SawtBrand.Vermilion,
                topLeft = Offset(rightCx - eyeRx, eyeCy - eyeRy),
                size = Size(eyeRx * 2f, eyeRy * 2f)
            )
        }
    }
}
