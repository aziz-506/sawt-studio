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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI

/**
 * Genuine Android 13+ GPU Liquid Glass Engine for Sawt Flow.
 *
 * Production Engineering Invariants:
 * 1. ZERO 60fps shader recompilation: every `RuntimeShader` is compiled ONCE per composable
 *    via `remember { ... }`, and animations ONLY mutate float uniforms.
 * 2. ZERO nested `GraphicsLayer.record` calls: Layer 1 records `contentLayer` ONLY once per frame
 *    with non-zero bounds and sets `hasRecorded = true` after completion; live preview stages
 *    apply GPU `RenderEffect` directly on a clipped duplicate backdrop without ever nesting `.record`.
 * 3. Strict AGSL safety: zero inverted `smoothstep(a, b, x)` (`a < b`), clamped `sqrt >= 0.0`,
 *    clamped `pow` base `>= 0.0001` (Adreno / Exynos / Mali safe), and strictly premultiplied `half4`.
 * 4. Graceful translucent optical glass degradation on Android 8-12 (API < 33).
 */
class LiquidGlassBackdrops(
    val contentLayer: GraphicsLayer
) {
    @Volatile
    var isRecording: Boolean = false

    @Volatile
    var hasRecorded: Boolean = false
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

// 7-spectrum physical optical lens refraction + chromatic dispersion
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

// Directional bevel specular highlight shader (premultiplied half4; pow base clamped >= 0.0001)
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

/**
 * Builds a composed Android 13+ GPU `RenderEffect` (Blur -> Vibrance -> 7-Band Spherical Refraction)
 * reusing a precompiled [cachedLensShader] so zero SkSL compilation ever runs on animation frames.
 */
fun buildCachedLiquidGlassRenderEffect(
    cachedLensShader: RuntimeShader?,
    widthPx: Float,
    heightPx: Float,
    cornerRadiusPx: Float,
    blurRadiusPx: Float,
    refractionHeightPx: Float,
    refractionAmountPx: Float,
    dispersionFactor: Float,
    saturationBoost: Float = 1.20f
): androidx.compose.ui.graphics.RenderEffect? {
    if (Build.VERSION.SDK_INT < 33 || widthPx < 4f || heightPx < 4f) return null
    return try {
        var chain: RenderEffect? = null

        val safeBlur = blurRadiusPx.coerceIn(0f, 36f)
        if (safeBlur >= 0.5f) {
            chain = RenderEffect.createBlurEffect(
                safeBlur,
                safeBlur,
                Shader.TileMode.CLAMP
            )
        }

        if (saturationBoost > 1.01f) {
            val cm = ColorMatrix().apply { setSaturation(saturationBoost) }
            val vib = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(cm))
            chain = if (chain != null) RenderEffect.createChainEffect(vib, chain) else vib
        }

        if (cachedLensShader != null && refractionAmountPx >= 0.5f && refractionHeightPx >= 1f) {
            cachedLensShader.setFloatUniform("size", widthPx, heightPx)
            cachedLensShader.setFloatUniform("cornerRadius", cornerRadiusPx.coerceIn(1f, minOf(widthPx, heightPx) * 0.5f))
            cachedLensShader.setFloatUniform("refractionHeight", refractionHeightPx.coerceAtLeast(1f))
            // Negative refractionAmount pulls edge rays inward (true convex glass magnification)
            cachedLensShader.setFloatUniform("refractionAmount", -refractionAmountPx)
            cachedLensShader.setFloatUniform("depthEffect", 0.34f)
            cachedLensShader.setFloatUniform("chromaticAberration", dispersionFactor.coerceIn(0f, 1.35f))
            val lens = RenderEffect.createRuntimeShaderEffect(cachedLensShader, "content")
            chain = if (chain != null) RenderEffect.createChainEffect(lens, chain) else lens
        }

        chain?.asComposeRenderEffect()
    } catch (_: Throwable) {
        null
    }
}

@Composable
fun rememberLiquidGlassLensShader(): RuntimeShader? = remember {
    if (Build.VERSION.SDK_INT >= 33) {
        runCatching { RuntimeShader(LIQUID_GLASS_LENS_AGSL) }.getOrNull()
    } else {
        null
    }
}

@Composable
private fun rememberLiquidGlassHighlightShader(): RuntimeShader? = remember {
    if (Build.VERSION.SDK_INT >= 33) {
        runCatching { RuntimeShader(LIQUID_GLASS_HIGHLIGHT_AGSL) }.getOrNull()
    } else {
        null
    }
}

/**
 * Calm, editorial Obsidian studio canvas (Anti-AI-Slop: zero garish neon blobs, zero laser lines).
 * Subtle whisper of studio warmth at the very top so matte cards below and refractive glass chrome
 * above maintain effortless contrast and legibility.
 */
@Composable
fun SawtStudioCanvas(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFF17100D),
                        0.22f to Color(0xFF0E0C0B),
                        0.60f to Color(0xFF0A0908),
                        1.0f to Color(0xFF070606)
                    )
                )
            )
    )
}

/**
 * Genuine GPU-Refracted Liquid Glass Surface:
 * - For floating chrome (e.g. `LiquidGlassTabBar`) outside Layer 1: performs live 7-band GPU AGSL
 *   refraction against `LocalLiquidGlassBackdrops.contentLayer` with cached shaders (zero jank!).
 * - For in-content controls inside Layer 1 (`backdrops == null`): renders authentic Apple iOS 26
 *   translucent optical glass with curved specular dome sheen, subtle inner depth, and a cached
 *   AGSL directional Fresnel rim bevel (zero RenderNode recursion, zero frame-drop compilation!).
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
    pressBoost: Float = 0f,
    content: @Composable BoxScope.() -> Unit
) {
    val backdrops = LocalLiquidGlassBackdrops.current
    val sourceLayer = backdrops?.contentLayer
    val density = LocalDensity.current
    val shape: Shape = RoundedCornerShape(cornerRadius)

    var rootPos by remember { mutableStateOf(Offset.Zero) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }

    // Compile each AGSL shader ONCE per composable instance!
    val lensShader = if (sourceLayer != null) rememberLiquidGlassLensShader() else null
    val highlightShader = rememberLiquidGlassHighlightShader()

    val cornerPx = with(density) { cornerRadius.toPx() }
    val blurPx = with(density) { blurRadius.toPx() }
    val refractHPx = with(density) { refractionHeight.toPx() }
    val refractAmtPx = with(density) { refractionAmount.toPx() } * (1f + pressBoost * 0.18f)

    // Quantize animated pressBoost slightly only when lensShader is active, reusing the compiled shader
    val renderFx = remember(sourceLayer, lensShader, boxSize, cornerPx, blurPx, refractHPx, refractAmtPx, dispersion) {
        if (sourceLayer == null || boxSize.width < 4 || boxSize.height < 4) {
            null
        } else {
            buildCachedLiquidGlassRenderEffect(
                cachedLensShader = lensShader,
                widthPx = boxSize.width.toFloat(),
                heightPx = boxSize.height.toFloat(),
                cornerRadiusPx = cornerPx,
                blurRadiusPx = blurPx,
                refractionHeightPx = refractHPx,
                refractionAmountPx = refractAmtPx,
                dispersionFactor = dispersion,
                saturationBoost = 1.22f
            )
        }
    }

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                rootPos = coords.positionInRoot()
                boxSize = coords.size
            }
            .clip(shape)
    ) {
        // 1. Live refracted backdrop layer (ONLY outside Layer 1, guarded by hasRecorded & !isRecording!)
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
                        if (
                            backdrops.hasRecorded &&
                            !backdrops.isRecording &&
                            sourceLayer.size.width > 0 &&
                            sourceLayer.size.height > 0
                        ) {
                            runCatching {
                                translate(left = -rootPos.x, top = -rootPos.y) {
                                    drawLayer(sourceLayer)
                                }
                            }
                        }
                    }
            )
            // Subtle optical tint & top crescent specular dome
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to tintColor.copy(alpha = (tintColor.alpha + 0.09f + pressBoost * 0.06f).coerceAtMost(0.92f)),
                                0.55f to tintColor,
                                1.0f to tintColor.copy(alpha = (tintColor.alpha * 0.90f).coerceIn(0.05f, 0.92f))
                            )
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.White.copy(alpha = 0.14f + pressBoost * 0.06f),
                                0.42f to Color.White.copy(alpha = 0.02f),
                                1.0f to Color.Transparent
                            )
                        )
                    )
            )
        } else {
            // Crisp translucent optical glass dome for in-content controls & API 26-32 fallback
            val topAlpha = (tintColor.alpha + 0.10f + pressBoost * 0.09f).coerceIn(0.14f, 0.96f)
            val midAlpha = tintColor.alpha.coerceIn(0.08f, 0.92f)
            val botAlpha = (tintColor.alpha * 0.86f).coerceIn(0.06f, 0.90f)
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to tintColor.copy(alpha = topAlpha),
                                0.55f to tintColor.copy(alpha = midAlpha),
                                1.0f to tintColor.copy(alpha = botAlpha)
                            )
                        )
                    )
            )
            // Top-dome optical reflection + subtle bottom caustic bounce
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.White.copy(alpha = 0.17f + pressBoost * 0.08f),
                                0.40f to Color.White.copy(alpha = 0.03f),
                                0.84f to Color.Transparent,
                                1.0f to Color.White.copy(alpha = 0.05f + pressBoost * 0.04f)
                            )
                        )
                    )
            )
        }

        // 2. Cached Directional AGSL Specular Bevel Rim (ZERO shader recompilation on frames!)
        val effectiveHighlight = (highlightAlpha + pressBoost * 0.18f).coerceIn(0.1f, 0.96f)
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawWithCache {
                    val strokePx = 1.1.dp.toPx()
                    val r = cornerPx.coerceIn(1f, minOf(size.width, size.height) * 0.5f)
                    val shaderBrush = if (highlightShader != null && size.width > 4f && size.height > 4f) {
                        runCatching {
                            highlightShader.setFloatUniform("size", size.width, size.height)
                            highlightShader.setFloatUniform("cornerRadius", r)
                            highlightShader.setFloatUniform("highlightColor", 1f, 0.99f, 0.98f, effectiveHighlight)
                            highlightShader.setFloatUniform("angle", (PI * 0.25).toFloat())
                            highlightShader.setFloatUniform("falloff", 1.38f)
                            ShaderBrush(highlightShader)
                        }.getOrNull()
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
                                        Color.White.copy(alpha = effectiveHighlight),
                                        Color.White.copy(alpha = 0.12f),
                                        Color.White.copy(alpha = effectiveHighlight * 0.42f)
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
 * Tactile Spring Liquid Glass Button:
 * Uniform crisp micro-press (0.97f — never stretches or warps text!), monochrome translucent glass
 * by default, with Electric Vermilion reserved for primary CTAs per Apple iOS 26 HIG.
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

    val pressScale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.97f else 1f,
        animationSpec = spring(dampingRatio = 0.74f, stiffness = 560f),
        label = "glassBtnScale"
    )
    val pressBoost by animateFloatAsState(
        targetValue = if (pressed && enabled) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 540f),
        label = "glassBtnBoost"
    )

    val tint = when {
        !enabled -> Color(0x24262220)
        tintedVermilion -> Color(0xDCFF421C)
        tintedDark -> Color(0xB8181413)
        else -> Color(0x1EFFFFFF)
    }

    LiquidGlassSurface(
        modifier = modifier
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                alpha = if (enabled) 1f else 0.46f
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
        refractionAmount = 14.dp,
        dispersion = 0.60f,
        highlightAlpha = if (tintedVermilion) 0.62f else 0.42f,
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
 * Sits in Layer 2 strictly outside `contentLayer.record`, physically refracting scrolling cards
 * underneath with a cached 7-band AGSL shader and smooth spring capsule indicator.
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
        tintColor = Color(0x78151211),
        blurRadius = 11.dp,
        refractionHeight = 15.dp,
        refractionAmount = 24.dp,
        dispersion = 0.92f,
        highlightAlpha = 0.56f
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
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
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
                            colors = listOf(Color(0x36FFFFFF), Color(0x18FFFFFF))
                        )
                    )
                    .border(
                        width = 0.85.dp,
                        brush = Brush.verticalGradient(
                            colors = listOf(Color(0x88FFFFFF), Color(0x1CFFFFFF))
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
                            ) { onSelect(idx) }
                            .padding(horizontal = 6.dp),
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
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * Interactive iOS 26 Liquid Glass Switch with exact geometry (zero thumb clipping!):
 * Track: 52dp × 30dp, inner padding: 2dp (inner track: 48dp × 26dp),
 * Thumb: 28dp × 26dp elongated optical droplet -> exact travel: 0dp..20dp (28 + 20 = 48dp).
 */
@Composable
fun LiquidGlassSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 540f),
        label = "glassSwitchThumb"
    )

    Box(
        modifier = modifier
            .width(52.dp)
            .height(30.dp)
            .clip(CircleShape)
            .background(
                if (checked) SawtBrand.Vermilion else Color(0x2EFFFFFF)
            )
            .border(
                width = 0.85.dp,
                color = if (checked) Color(0x66FFFFFF) else Color(0x2EFFFFFF),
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
                .width(28.dp)
                .height(26.dp)
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.White, Color(0xFFEFEAE7))
                    )
                )
                .border(0.75.dp, Color(0xD8FFFFFF), CircleShape)
        )
    }
}

/**
 * Custom iOS 26 Liquid Glass Slider with cached specular thumb (zero frame-drop shader recompilation!)
 * and full Arabic RTL / English LTR horizontal drag support.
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
        targetValue = if (dragging) 1.12f else 1f,
        animationSpec = spring(dampingRatio = 0.64f, stiffness = 500f),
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
                .background(Color(0x26FFFFFF))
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
            tintColor = if (dragging) Color(0x46FFFFFF) else Color(0xE6FFFFFF),
            blurRadius = 3.dp,
            refractionHeight = 7.dp,
            refractionAmount = 12.dp,
            dispersion = 0.65f,
            highlightAlpha = 0.85f,
            pressBoost = if (dragging) 1f else 0f
        ) {}
    }
}
