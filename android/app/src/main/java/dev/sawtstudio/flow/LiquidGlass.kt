package dev.sawtstudio.flow

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.roundToInt

/**
 * Genuine Android 13+ GPU Liquid Glass Engine for Sawt Flow.
 *
 * Uses proven Apache-2.0 spherical lens refraction (`circleMap(x) = 1 - sqrt(1 - x^2)`),
 * analytic rounded-rect SDF edge normals, 7-band physical chromatic dispersion, vibrance boost,
 * and directional Fresnel bevel specular highlights (inspired by Kyant0/AndroidLiquidGlass,
 * liquidglass.onemorethink.dev, and Apple iOS 26 Liquid Glass HIG).
 *
 * Strict AGSL invariants:
 * - Zero inverted `smoothstep(a, b, x)` calls (always a < b).
 * - Clamped `sqrt` inputs (`>= 0.0`) so GPUs never emit NaN pixels.
 * - Strictly premultiplied `half4` output from all shaders.
 * - Clean graceful degradation on Android 8–12 (API < 33).
 */
class LiquidGlassBackdrops(
    val contentLayer: GraphicsLayer
) {
    @Volatile
    var isRecording: Boolean = false
}

val LocalLiquidGlassBackdrops = staticCompositionLocalOf<LiquidGlassBackdrops?> { null }

private const val ROUNDED_RECT_SDF_AGSL = """
float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}

float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        float2 m = max(cornerCoord, 0.0);
        float len = length(m);
        float2 dir = len > 1e-5 ? (m / len) : float2(0.0, 1.0);
        return sign(coord) * dir;
    } else {
        float gradX = step(cornerCoord.y, cornerCoord.x);
        return sign(coord) * float2(gradX, 1.0 - gradX);
    }
}

float circleMap(float x) {
    float cx = clamp(x, 0.0, 0.9999);
    return 1.0 - sqrt(max(1.0 - cx * cx, 0.0));
}
"""

// 7-spectrum physical optical lens refraction + chromatic dispersion (Apache-2.0 Kyant0 math)
private const val LIQUID_GLASS_LENS_AGSL = """
uniform shader content;
uniform float2 size;
uniform float cornerRadius;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float depthEffect;
uniform float chromaticAberration;

$ROUNDED_RECT_SDF_AGSL

half4 main(float2 coord) {
    float2 safeSize = max(size, float2(2.0));
    float2 halfSize = safeSize * 0.5;
    float2 centeredCoord = coord - halfSize;
    float r = clamp(cornerRadius, 1.0, min(halfSize.x, halfSize.y) - 0.5);

    float sd = sdRoundedRect(centeredCoord, halfSize, r);
    float safeHeight = max(refractionHeight, 1.0);
    if (-sd >= safeHeight) {
        return content.eval(coord);
    }
    sd = min(sd, 0.0);

    float rimT = clamp(1.0 - (-sd) / safeHeight, 0.0, 1.0);
    float d = circleMap(rimT) * refractionAmount;
    float gradRadius = min(r * 1.5, min(halfSize.x, halfSize.y));
    float2 baseGrad = gradSdRoundedRect(centeredCoord, halfSize, gradRadius);
    float centerLen = length(centeredCoord);
    float2 radialDir = centerLen > 1e-4 ? (centeredCoord / centerLen) : float2(0.0, 0.0);
    float2 rawGrad = baseGrad + depthEffect * radialDir;
    float rawLen = length(rawGrad);
    float2 grad = rawLen > 1e-5 ? (rawGrad / rawLen) : float2(0.0, -1.0);

    float2 refractedCoord = clamp(coord + d * grad, float2(0.5), safeSize - float2(0.5));
    if (chromaticAberration <= 0.001) {
        return content.eval(refractedCoord);
    }

    float dispScale = chromaticAberration * clamp((centeredCoord.x * centeredCoord.y) / max(halfSize.x * halfSize.y, 1.0), -1.0, 1.0);
    float2 dispVec = d * grad * dispScale;

    half4 color = half4(0.0);
    half4 cRed    = content.eval(clamp(refractedCoord + dispVec, float2(0.5), safeSize - float2(0.5)));
    half4 cOrange = content.eval(clamp(refractedCoord + dispVec * (2.0 / 3.0), float2(0.5), safeSize - float2(0.5)));
    half4 cYellow = content.eval(clamp(refractedCoord + dispVec * (1.0 / 3.0), float2(0.5), safeSize - float2(0.5)));
    half4 cGreen  = content.eval(refractedCoord);
    half4 cCyan   = content.eval(clamp(refractedCoord - dispVec * (1.0 / 3.0), float2(0.5), safeSize - float2(0.5)));
    half4 cBlue   = content.eval(clamp(refractedCoord - dispVec * (2.0 / 3.0), float2(0.5), safeSize - float2(0.5)));
    half4 cPurple = content.eval(clamp(refractedCoord - dispVec, float2(0.5), safeSize - float2(0.5)));

    color.r = (cRed.r + cOrange.r + cYellow.r) / 3.5 + cPurple.r / 7.0;
    color.g = cOrange.g / 7.0 + (cYellow.g + cGreen.g + cCyan.g) / 3.5;
    color.b = (cCyan.b + cBlue.b + cPurple.b) / 3.0;
    color.a = (cRed.a + cOrange.a + cYellow.a + cGreen.a + cCyan.a + cBlue.a + cPurple.a) / 7.0;
    return color;
}
"""

// Directional bevel specular highlight shader (strictly premultiplied half4; pow base clamped >= 0.0001 for Adreno)
private const val LIQUID_GLASS_HIGHLIGHT_AGSL = """
uniform float2 size;
uniform float cornerRadius;
uniform float4 highlightColor;
uniform float angle;
uniform float falloff;

$ROUNDED_RECT_SDF_AGSL

half4 main(float2 coord) {
    float2 safeSize = max(size, float2(2.0));
    float2 halfSize = safeSize * 0.5;
    float2 centeredCoord = coord - halfSize;
    float r = clamp(cornerRadius, 1.0, min(halfSize.x, halfSize.y) - 0.5);
    float gradRadius = min(r * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = gradSdRoundedRect(centeredCoord, halfSize, gradRadius);
    float2 lightNormal = float2(cos(angle), sin(angle));
    float d = dot(grad, lightNormal);
    float intensity = pow(clamp(abs(d), 0.0001, 1.0), max(falloff, 0.5));
    float a = clamp(highlightColor.a * intensity, 0.0, 1.0);
    return half4(half3(highlightColor.rgb * a), half(a));
}
"""

private fun buildLiquidGlassRenderEffect(
    widthPx: Float,
    heightPx: Float,
    cornerRadiusPx: Float,
    blurRadiusPx: Float,
    refractionHeightPx: Float,
    refractionAmountPx: Float,
    dispersionFactor: Float,
    saturationBoost: Float
): androidx.compose.ui.graphics.RenderEffect? {
    if (Build.VERSION.SDK_INT < 33 || widthPx < 4f || heightPx < 4f) return null
    return try {
        var chain: RenderEffect? = null

        if (blurRadiusPx >= 0.5f) {
            chain = RenderEffect.createBlurEffect(
                blurRadiusPx,
                blurRadiusPx,
                Shader.TileMode.CLAMP
            )
        }

        // Gentle glass vibrance boost so refracted highlights glow cleanly like Apple Liquid Glass
        if (saturationBoost > 1.01f) {
            val cm = ColorMatrix().apply { setSaturation(saturationBoost) }
            val vib = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(cm))
            chain = if (chain != null) RenderEffect.createChainEffect(vib, chain) else vib
        }

        if (refractionAmountPx >= 0.5f && refractionHeightPx >= 1f) {
            val shader = RuntimeShader(LIQUID_GLASS_LENS_AGSL).apply {
                setFloatUniform("size", widthPx, heightPx)
                setFloatUniform("cornerRadius", cornerRadiusPx.coerceAtMost(minOf(widthPx, heightPx) * 0.5f))
                setFloatUniform("refractionHeight", refractionHeightPx)
                // Negative refractionAmount pulls edge rays inward (true convex glass magnification!)
                setFloatUniform("refractionAmount", -refractionAmountPx)
                setFloatUniform("depthEffect", 0.35f)
                setFloatUniform("chromaticAberration", dispersionFactor.coerceIn(0f, 1.4f))
            }
            val lens = RenderEffect.createRuntimeShaderEffect(shader, "content")
            chain = if (chain != null) RenderEffect.createChainEffect(lens, chain) else lens
        }

        chain?.asComposeRenderEffect()
    } catch (_: Throwable) {
        null
    }
}

/**
 * Calm, editorial Obsidian studio canvas (Anti-AI-Slop: zero garish neon blobs, zero laser lines).
 * Subtle whisper of top studio warmth so content remains crisp, legible, and calm like Wispr Flow.
 */
@Composable
fun SawtStudioCanvas(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFF150E0C),
                        0.26f to Color(0xFF0D0B0A),
                        1.0f to Color(0xFF090808)
                    )
                )
            )
    )
}

/**
 * Genuine GPU-Refracted Liquid Glass Surface:
 * - For floating chrome (LiquidGlassTabBar & live Bubble Preview) that sits strictly OUTSIDE
 *   the backdrop's `record { ... }` pass: performs live 7-band GPU AGSL backdrop refraction!
 * - For in-content controls inside Layer 1 (where `sourceLayer == null` so RenderNode recursion
 *   is structurally impossible): renders crisp translucent optical glass with dome sheen + AGSL bevel!
 */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    tintColor: Color = Color(0x28FFFFFF),
    blurRadius: Dp = 6.dp,
    refractionHeight: Dp = 14.dp,
    refractionAmount: Dp = 20.dp,
    dispersion: Float = 0.85f,
    highlightAlpha: Float = 0.52f,
    customBackdropLayer: GraphicsLayer? = null,
    isCustomBackdropRecording: () -> Boolean = { false },
    pressBoost: Float = 0f,
    content: @Composable BoxScope.() -> Unit
) {
    val backdrops = LocalLiquidGlassBackdrops.current
    val sourceLayer = customBackdropLayer ?: backdrops?.contentLayer
    val density = LocalDensity.current
    val shape: Shape = RoundedCornerShape(cornerRadius)

    var rootPos by remember { mutableStateOf(Offset.Zero) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }

    val cornerPx = with(density) { cornerRadius.toPx() }
    val blurPx = with(density) { blurRadius.toPx() }
    val refractHPx = with(density) { refractionHeight.toPx() }
    val refractAmtPx = with(density) { refractionAmount.toPx() } * (1f + pressBoost * 0.25f)

    val renderFx = remember(sourceLayer, boxSize, cornerPx, blurPx, refractHPx, refractAmtPx, dispersion) {
        if (sourceLayer == null) null else buildLiquidGlassRenderEffect(
            widthPx = boxSize.width.toFloat(),
            heightPx = boxSize.height.toFloat(),
            cornerRadiusPx = cornerPx,
            blurRadiusPx = blurPx,
            refractionHeightPx = refractHPx,
            refractionAmountPx = refractAmtPx,
            dispersionFactor = dispersion,
            saturationBoost = 1.24f
        )
    }

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                rootPos = coords.positionInRoot()
                boxSize = coords.size
            }
            .clip(shape)
    ) {
        // 1. Live refracted backdrop layer (strictly guarded against RenderNode self-recursion!)
        if (sourceLayer != null && renderFx != null && boxSize.width > 0 && boxSize.height > 0) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        clip = true
                        this.shape = shape
                        renderEffect = renderFx
                    }
                    .drawBehind {
                        val busy = if (customBackdropLayer != null) {
                            isCustomBackdropRecording()
                        } else {
                            backdrops?.isRecording == true
                        }
                        if (!busy && sourceLayer.size.width > 0 && sourceLayer.size.height > 0) {
                            runCatching {
                                if (customBackdropLayer != null) {
                                    // Center-align sibling preview backdrop directly behind the floating bubble
                                    val dx = -((sourceLayer.size.width - size.width) * 0.5f)
                                    val dy = -((sourceLayer.size.height - size.height) * 0.5f)
                                    translate(left = dx, top = dy) {
                                        drawLayer(sourceLayer)
                                    }
                                } else {
                                    translate(left = -rootPos.x, top = -rootPos.y) {
                                        drawLayer(sourceLayer)
                                    }
                                }
                            }
                        }
                    }
            )
            // Subtle optical tint & top crescent sheen
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                tintColor.copy(alpha = (tintColor.alpha + 0.08f + pressBoost * 0.08f).coerceAtMost(0.92f)),
                                tintColor
                            )
                        )
                    )
            )
        } else {
            // Crisp translucent optical glass dome sheen for in-content controls & API 26-32 devices
            val topAlpha = (tintColor.alpha + 0.10f + pressBoost * 0.12f).coerceIn(0.14f, 0.96f)
            val botAlpha = (tintColor.alpha * 0.84f).coerceIn(0.08f, 0.90f)
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                tintColor.copy(alpha = topAlpha),
                                tintColor.copy(alpha = botAlpha)
                            )
                        )
                    )
            )
            // Delicate top-dome Apple glass light reflection
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.White.copy(alpha = 0.16f + pressBoost * 0.10f),
                                0.45f to Color.White.copy(alpha = 0.03f),
                                1.0f to Color.Transparent
                            )
                        )
                    )
            )
        }

        // 2. Directional AGSL Specular Bevel Rim Highlight (API 33+) or Gradient Rim Fallback
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawWithCache {
                    val strokePx = 1.15.dp.toPx()
                    val r = cornerPx.coerceAtMost(minOf(size.width, size.height) * 0.5f)
                    val shaderBrush = if (Build.VERSION.SDK_INT >= 33 && size.width > 4f && size.height > 4f) {
                        try {
                            val hs = RuntimeShader(LIQUID_GLASS_HIGHLIGHT_AGSL).apply {
                                setFloatUniform("size", size.width, size.height)
                                setFloatUniform("cornerRadius", r)
                                setFloatUniform("highlightColor", 1f, 0.99f, 0.98f, (highlightAlpha + pressBoost * 0.22f).coerceIn(0f, 1f))
                                setFloatUniform("angle", (PI * 0.25).toFloat())
                                setFloatUniform("falloff", 1.35f)
                            }
                            ShaderBrush(hs)
                        } catch (_: Throwable) {
                            null
                        }
                    } else null

                    onDrawBehind {
                        if (shaderBrush != null) {
                            drawRoundRect(
                                brush = shaderBrush,
                                cornerRadius = CornerRadius(r, r),
                                style = Stroke(width = strokePx)
                            )
                        } else {
                            drawRoundRect(
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = highlightAlpha),
                                        Color.White.copy(alpha = 0.14f),
                                        Color.White.copy(alpha = highlightAlpha * 0.45f)
                                    )
                                ),
                                cornerRadius = CornerRadius(r, r),
                                style = Stroke(width = strokePx)
                            )
                        }
                    }
                }
        )

        content()
    }
}

/**
 * Tactile Spring Liquid Glass Button (monochrome clear glass by default; single vermilion tint
 * reserved for the primary CTA per Apple iOS 26 HIG).
 */
@Composable
fun LiquidGlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tintedVermilion: Boolean = false,
    tintedDark: Boolean = false,
    cornerRadius: Dp = 999.dp,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val scaleX by animateFloatAsState(
        targetValue = if (pressed && enabled) 1.03f else 1f,
        animationSpec = spring(dampingRatio = 0.52f, stiffness = 480f),
        label = "glassBtnSX"
    )
    val scaleY by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.95f else 1f,
        animationSpec = spring(dampingRatio = 0.52f, stiffness = 480f),
        label = "glassBtnSY"
    )
    val pressBoost by animateFloatAsState(
        targetValue = if (pressed && enabled) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 500f),
        label = "glassBtnBoost"
    )

    val tint = when {
        !enabled -> Color(0x28262220)
        tintedVermilion -> Color(0xCCFF421C)
        tintedDark -> Color(0x99161312)
        else -> Color(0x22FFFFFF)
    }

    LiquidGlassSurface(
        modifier = modifier
            .graphicsLayer {
                this.scaleX = scaleX
                this.scaleY = scaleY
                alpha = if (enabled) 1f else 0.48f
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick
            ),
        cornerRadius = cornerRadius,
        tintColor = tint,
        blurRadius = 5.dp,
        refractionHeight = 10.dp,
        refractionAmount = 16.dp,
        dispersion = 0.65f,
        highlightAlpha = if (tintedVermilion) 0.65f else 0.44f,
        pressBoost = pressBoost
    ) {
        Row(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            content = content
        )
    }
}

/**
 * Floating iOS 26 / Wispr-Flow Liquid Glass Bottom Tab Bar.
 * Floats cleanly above scrolling content, physically refracting text & cards beneath it!
 */
@Composable
fun LiquidGlassTabBar(
    modifier: Modifier = Modifier,
    tabs: List<Triple<Int, ImageVector, String>>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    LiquidGlassSurface(
        modifier = modifier.height(62.dp),
        cornerRadius = 31.dp,
        tintColor = Color(0x66151211),
        blurRadius = 10.dp,
        refractionHeight = 16.dp,
        refractionAmount = 26.dp,
        dispersion = 1.0f,
        highlightAlpha = 0.58f
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(5.dp)
        ) {
            val count = tabs.size.coerceAtLeast(1)
            val tabWidth = maxWidth / count
            val lensOffset by animateDpAsState(
                targetValue = tabWidth * selectedIndex,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMedium
                ),
                label = "glassLensTravel"
            )

            // Active Luminous Liquid Capsule Indicator
            Box(
                modifier = Modifier
                    .offset(x = lensOffset)
                    .width(tabWidth)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0x36FFFFFF), Color(0x1CFFFFFF))
                        )
                    )
                    .border(
                        width = 0.9.dp,
                        brush = Brush.verticalGradient(
                            colors = listOf(Color(0x88FFFFFF), Color(0x1EFFFFFF))
                        ),
                        shape = CircleShape
                    )
            )

            Row(modifier = Modifier.fillMaxSize()) {
                tabs.forEachIndexed { idx, (_, icon, label) ->
                    val selected = idx == selectedIndex
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSelect(idx) },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = label,
                            tint = if (selected) SawtBrand.Vermilion else Color(0xFFB5ABA7),
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = label,
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) Color.White else Color(0xFFB5ABA7),
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/**
 * Interactive iOS 26 Liquid Glass Switch with elongated optical droplet thumb.
 */
@Composable
fun LiquidGlassSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = spring(dampingRatio = 0.56f, stiffness = 500f),
        label = "glassSwitchThumb"
    )

    Box(
        modifier = modifier
            .width(54.dp)
            .height(30.dp)
            .clip(CircleShape)
            .background(
                if (checked) SawtBrand.Vermilion else Color(0x30FFFFFF)
            )
            .border(
                width = 0.9.dp,
                color = if (checked) Color(0x66FFFFFF) else Color(0x30FFFFFF),
                shape = CircleShape
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onCheckedChange(!checked) }
            .padding(2.dp)
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .width(30.dp)
                .height(26.dp)
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.White, Color(0xFFF0ECEA))
                    )
                )
                .border(0.8.dp, Color(0xCCFFFFFF), CircleShape)
        )
    }
}

/**
 * Custom iOS 26 / liquidglass.onemorethink.dev Liquid Glass Slider!
 * Replaces clunky Material3 stock sliders with a clean capsule track + interactive translucent
 * Liquid Glass lens droplet thumb that physically expands & illuminates while dragging.
 */
@Composable
fun LiquidGlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    var dragging by remember { mutableStateOf(false) }

    val thumbScale by animateFloatAsState(
        targetValue = if (dragging) 1.18f else 1f,
        animationSpec = spring(dampingRatio = 0.52f, stiffness = 460f),
        label = "glassSliderThumbScale"
    )

    fun updateFromPx(xPx: Float) {
        val norm = (xPx / trackWidthPx).coerceIn(0f, 1f)
        val logical = if (isRtl) 1f - norm else norm
        onValueChange(valueRange.start + logical * span)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(valueRange, isRtl) {
                detectTapGestures { offset -> updateFromPx(offset.x) }
            }
            .pointerInput(valueRange, isRtl) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        updateFromPx(offset.x)
                    },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        updateFromPx(change.position.x)
                    }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val thumbW = 30.dp
        val usableW = (maxWidth - thumbW).coerceAtLeast(1.dp)

        // Track background
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(Color(0x28FFFFFF))
        ) {
            // Active fill
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(SawtBrand.Vermilion)
            )
        }

        // Translucent Optical Liquid Glass Droplet Thumb
        LiquidGlassSurface(
            modifier = Modifier
                .offset(x = usableW * fraction)
                .width(thumbW)
                .height(22.dp)
                .graphicsLayer {
                    scaleX = thumbScale
                    scaleY = thumbScale
                },
            cornerRadius = 11.dp,
            tintColor = if (dragging) Color(0x36FFFFFF) else Color(0xDCFFFFFF),
            blurRadius = if (dragging) 2.dp else 4.dp,
            refractionHeight = 7.dp,
            refractionAmount = 14.dp,
            dispersion = if (dragging) 1.15f else 0.55f,
            highlightAlpha = 0.85f,
            pressBoost = if (dragging) 1f else 0f
        ) {}
    }
}
