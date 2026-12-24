package dev.sawtstudio.flow

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.isActive
import kotlin.math.cos
import kotlin.math.sin

/**
 * Real Android 13+ GPU AGSL Liquid Glass Engine (inspired by liquidglass.onemorethink.dev & iOS 26).
 *
 * Captures the live animated backdrop (and scrolling cards underneath the floating bottom bar)
 * into Compose GraphicsLayers, then passes them through a custom AGSL RuntimeShader chained with
 * GPU Gaussian blur to produce genuine:
 *  - Rounded-Rect SDF optical lens refraction along curved glass rims
 *  - RGB chromatic dispersion at the glass edge
 *  - Specular dome reflection & 360-degree Fresnel rim glow
 *  - Elastic spring touch deformation & sliding Liquid Glass lens tabs
 *
 * Automatically degrades cleanly on Android 8–12 (API < 33) with zero crash risk.
 */
data class LiquidGlassBackdrops(
    val ambientLayer: GraphicsLayer,
    val contentLayer: GraphicsLayer
)

val LocalLiquidGlassBackdrops = staticCompositionLocalOf<LiquidGlassBackdrops?> { null }

private const val LIQUID_GLASS_AGSL = """
uniform shader content;
uniform float2 resolution;
uniform float cornerRadius;
uniform float refractStrength;
uniform float dispersion;
uniform float4 tintColor;
uniform float pressBoost;

float sdRoundRect(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + float2(r);
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

half4 main(float2 fragCoord) {
    float2 safeRes = max(resolution, float2(2.0));
    float2 halfSize = safeRes * 0.5;
    float2 p = fragCoord - halfSize;
    float r = clamp(cornerRadius, 2.0, min(halfSize.x, halfSize.y) - 0.5);

    float d = sdRoundRect(p, halfSize, r);
    if (d > 0.5) {
        return half4(0.0);
    }

    // Smooth analytic gradient of rounded-rect SDF for true optical edge normal
    float2 eps = float2(1.0, 0.0);
    float gx = sdRoundRect(p + eps.xy, halfSize, r) - sdRoundRect(p - eps.xy, halfSize, r);
    float gy = sdRoundRect(p + eps.yx, halfSize, r) - sdRoundRect(p - eps.yx, halfSize, r);
    float2 grad = float2(gx, gy);
    float gLen = length(grad);
    float2 normal = gLen > 0.0001 ? (grad / gLen) : float2(0.0, -1.0);

    // Distance inward from outer boundary (0 at rim, grows inward)
    float edgeDist = max(-d, 0.0);
    float rimWidth = clamp(min(safeRes.x, safeRes.y) * 0.34, 14.0, 42.0);
    float rimFactor = pow(clamp(1.0 - edgeDist / rimWidth, 0.0, 1.0), 2.15);

    // Snell-like convex lens refraction offset + chromatic RGB wavelength dispersion
    float2 baseOffset = -normal * (refractStrength * rimFactor * (1.0 + pressBoost * 0.35));
    float2 dispVec = -normal * (dispersion * rimFactor);

    float2 uvR = clamp(fragCoord + baseOffset + dispVec, float2(0.5), safeRes - float2(0.5));
    float2 uvG = clamp(fragCoord + baseOffset, float2(0.5), safeRes - float2(0.5));
    float2 uvB = clamp(fragCoord + baseOffset - dispVec, float2(0.5), safeRes - float2(0.5));

    half4 sR = content.eval(uvR);
    half4 sG = content.eval(uvG);
    half4 sB = content.eval(uvB);
    half3 refracted = half3(sR.r, sG.g, sB.b);

    // Subtle glass saturation boost so refracted vermilion/light glows like real optical glass
    half lum = dot(refracted, half3(0.299, 0.587, 0.114));
    refracted = mix(half3(lum), refracted, 1.18);

    // Blend with clear or vermilion tint
    half3 glassRgb = mix(refracted, half3(tintColor.rgb), half(tintColor.a));

    // Top-left studio dome reflection + 360-degree Fresnel specular highlight
    float2 lightDir = normalize(float2(-0.55, -0.84));
    float specAlign = max(dot(normal, lightDir), 0.0);
    float rimStroke = smoothstep(3.2, 0.0, edgeDist);
    float innerSheen = smoothstep(rimWidth * 0.65, 0.0, edgeDist) * (0.14 + 0.28 * specAlign);

    // Soft glossy crescent near top of glass pill
    float topGlow = smoothstep(0.45, -0.85, p.y / max(halfSize.y, 1.0)) * 0.11;

    // Chromatic rim sparkle (warm vermilion bottom-right, crisp white-ice top-left)
    half3 rimColor = mix(half3(1.0, 0.42, 0.28), half3(1.0, 1.0, 1.0), half(clamp(specAlign * 1.15, 0.0, 1.0)));
    glassRgb += rimColor * half(rimStroke * (0.48 + pressBoost * 0.24));
    glassRgb += half3(1.0, 0.98, 0.96) * half(innerSheen + topGlow + pressBoost * 0.07);

    // Smooth anti-aliased edge alpha
    float aa = clamp(0.5 - d, 0.0, 1.0);
    return half4(clamp(glassRgb, 0.0, 1.0), half(aa));
}
"""

private fun buildLiquidGlassRenderEffect(
    widthPx: Float,
    heightPx: Float,
    cornerRadiusPx: Float,
    blurRadiusPx: Float,
    refractStrengthPx: Float,
    dispersionPx: Float,
    tintColor: Color,
    pressBoost: Float
): androidx.compose.ui.graphics.RenderEffect? {
    if (Build.VERSION.SDK_INT < 33 || widthPx < 4f || heightPx < 4f) return null
    return try {
        val shader = RuntimeShader(LIQUID_GLASS_AGSL).apply {
            setFloatUniform("resolution", widthPx, heightPx)
            setFloatUniform("cornerRadius", cornerRadiusPx)
            setFloatUniform("refractStrength", refractStrengthPx)
            setFloatUniform("dispersion", dispersionPx)
            setFloatUniform("tintColor", tintColor.red, tintColor.green, tintColor.blue, tintColor.alpha)
            setFloatUniform("pressBoost", pressBoost)
        }
        val lensEffect = RenderEffect.createRuntimeShaderEffect(shader, "content")
        val blur = RenderEffect.createBlurEffect(
            blurRadiusPx.coerceAtLeast(1f),
            blurRadiusPx.coerceAtLeast(1f),
            Shader.TileMode.CLAMP
        )
        RenderEffect.createChainEffect(lensEffect, blur).asComposeRenderEffect()
    } catch (_: Throwable) {
        null
    }
}

/**
 * Rich, living #FF421C Vermilion + Warm Obsidian acoustic backdrop so clear Liquid Glass
 * controls ALWAYS have luminous color, motion, and geometry behind them to bend and refract!
 */
@Composable
fun SawtVermilionGlassBackdrop(modifier: Modifier = Modifier) {
    var time by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = System.nanoTime()
        while (isActive) {
            withFrameNanos { now ->
                time = (now - start) / 1_000_000_000f
            }
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // Deep obsidian warm gradient base
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color(0xFF1A0906),
                    Color(0xFF0E0908),
                    Color(0xFF140A08)
                )
            )
        )

        // Orb 1: Vivid #FF421C Vermilion hero aurora drifting behind top cards
        val o1x = w * (0.24f + 0.14f * sin(time * 0.42f))
        val o1y = h * (0.16f + 0.05f * cos(time * 0.35f))
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xD8FF421C), Color(0x55FF5A2E), Color.Transparent),
                center = Offset(o1x, o1y),
                radius = w * 0.72f
            ),
            radius = w * 0.72f,
            center = Offset(o1x, o1y)
        )

        // Orb 2: Warm coral-amber refraction pool mid-right
        val o2x = w * (0.86f + 0.09f * cos(time * 0.38f + 1.2f))
        val o2y = h * (0.48f + 0.07f * sin(time * 0.31f))
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x99FF6A3D), Color(0x38FF421C), Color.Transparent),
                center = Offset(o2x, o2y),
                radius = w * 0.62f
            ),
            radius = w * 0.62f,
            center = Offset(o2x, o2y)
        )

        // Orb 3: Crisp luminous vermilion glow under bottom Liquid Glass dock so bottom lens shines!
        val o3x = w * (0.50f + 0.18f * sin(time * 0.50f + 2.4f))
        val o3y = h * 0.90f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xCCFF421C), Color(0x44FF7A54), Color.Transparent),
                center = Offset(o3x, o3y),
                radius = w * 0.68f
            ),
            radius = w * 0.68f,
            center = Offset(o3x, o3y)
        )

        // Crisp glowing diagonal light ribbons (gives Liquid Glass edges dramatic refracted streaks!)
        for (i in 0..2) {
            val yBase = h * (0.28f + i * 0.27f) + sin(time * 0.6f + i * 1.4f) * 28f
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color(0x30FF7D5C),
                        Color(0x45FFFFFF),
                        Color(0x38FF421C),
                        Color.Transparent
                    )
                ),
                topLeft = Offset(-w * 0.05f, yBase),
                size = androidx.compose.ui.geometry.Size(w * 1.1f, 3.dp.toPx()),
                cornerRadius = CornerRadius(4f, 4f)
            )
        }
    }
}

/**
 * Core Real AGSL Liquid Glass Surface Composable.
 * Samples either `ambientLayer` (for cards inside scroll views) or `contentLayer`
 * (for floating chrome like the bottom dock that bends the actual scrolled cards behind it!).
 */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    tintColor: Color = Color(0x22FFFFFF),
    borderTint: Color = Color(0x62FFFFFF),
    blurRadius: Dp = 14.dp,
    refractStrength: Dp = 16.dp,
    dispersion: Dp = 2.4.dp,
    useContentBackdrop: Boolean = false,
    pressBoost: Float = 0f,
    content: @Composable BoxScope.() -> Unit
) {
    val backdrops = LocalLiquidGlassBackdrops.current
    val sourceLayer = if (useContentBackdrop) backdrops?.contentLayer else backdrops?.ambientLayer
    val density = LocalDensity.current
    val shape: Shape = RoundedCornerShape(cornerRadius)

    var rootPos by remember { mutableStateOf(Offset.Zero) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }

    val cornerPx = with(density) { cornerRadius.toPx() }
    val blurPx = with(density) { blurRadius.toPx() }
    val refractPx = with(density) { refractStrength.toPx() }
    val dispPx = with(density) { dispersion.toPx() }

    val agslEffect = remember(boxSize, cornerPx, blurPx, refractPx, dispPx, tintColor, pressBoost) {
        buildLiquidGlassRenderEffect(
            widthPx = boxSize.width.toFloat(),
            heightPx = boxSize.height.toFloat(),
            cornerRadiusPx = cornerPx,
            blurRadiusPx = blurPx,
            refractStrengthPx = refractPx,
            dispersionPx = dispPx,
            tintColor = tintColor,
            pressBoost = pressBoost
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
        if (sourceLayer != null && agslEffect != null && boxSize.width > 0 && boxSize.height > 0) {
            // REAL GPU-REFRACTED LIQUID GLASS LAYER!
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        clip = true
                        this.shape = shape
                        renderEffect = agslEffect
                    }
                    .drawBehind {
                        if (sourceLayer.size.width > 0 && sourceLayer.size.height > 0) {
                            translate(left = -rootPos.x, top = -rootPos.y) {
                                drawLayer(sourceLayer)
                            }
                        }
                    }
            )
        } else {
            // High-craft multi-layer specular fallback (Android 8–12)
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                tintColor.copy(alpha = (tintColor.alpha + 0.16f).coerceAtMost(0.92f)),
                                Color(0x9916100F)
                            )
                        )
                    )
            )
        }

        // Crisp top-edge glass reflection sheen & subtle Fresnel hairline border
        Box(
            modifier = Modifier
                .matchParentSize()
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.56f),
                            borderTint.copy(alpha = 0.22f),
                            Color(0x55FF421C)
                        )
                    ),
                    shape = shape
                )
        )

        content()
    }
}

/**
 * Elastic Spring Liquid Glass Button (Clear or Vermilion-tinted).
 * Squishes organically on touch like liquidglass.onemorethink.dev GlassButton!
 */
@Composable
fun LiquidGlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tintedVermilion: Boolean = false,
    tintedDark: Boolean = false,
    useContentBackdrop: Boolean = false,
    cornerRadius: Dp = 999.dp,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
    content: @Composable RowScope.() -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val scaleX by animateFloatAsState(
        targetValue = if (pressed && enabled) 1.035f else 1f,
        animationSpec = spring(dampingRatio = 0.48f, stiffness = 460f),
        label = "glassBtnScaleX"
    )
    val scaleY by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.945f else 1f,
        animationSpec = spring(dampingRatio = 0.48f, stiffness = 460f),
        label = "glassBtnScaleY"
    )
    val pressBoost by animateFloatAsState(
        targetValue = if (pressed && enabled) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 500f),
        label = "glassBtnBoost"
    )

    val tint = when {
        !enabled -> Color(0x28302826)
        tintedVermilion -> Color(0xB8FF421C)
        tintedDark -> Color(0x88140F0E)
        else -> Color(0x28FFFFFF)
    }

    LiquidGlassSurface(
        modifier = modifier
            .graphicsLayer {
                this.scaleX = scaleX
                this.scaleY = scaleY
                alpha = if (enabled) 1f else 0.5f
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick
            ),
        cornerRadius = cornerRadius,
        tintColor = tint,
        borderTint = if (tintedVermilion) Color(0x99FFFFFF) else Color(0x66FFFFFF),
        blurRadius = 12.dp,
        refractStrength = 17.dp,
        dispersion = 2.6.dp,
        useContentBackdrop = useContentBackdrop,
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
 * Floating Liquid Glass Bottom Tab Bar with a Travelling Refractive Glass Lens!
 * Physically bends the scrolling cards behind it as you browse (useContentBackdrop = true).
 */
@Composable
fun LiquidGlassTabBar(
    modifier: Modifier = Modifier,
    tabs: List<Triple<Int, ImageVector, String>>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    LiquidGlassSurface(
        modifier = modifier.height(60.dp),
        cornerRadius = 30.dp,
        tintColor = Color(0x48140E0D),
        borderTint = Color(0x70FFFFFF),
        blurRadius = 18.dp,
        refractStrength = 22.dp,
        dispersion = 3.2.dp,
        useContentBackdrop = true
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
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "glassLensTravel"
            )

            // Travelling Vermilion Liquid Glass Lens Pill
            Box(
                modifier = Modifier
                    .offset(x = lensOffset)
                    .width(tabWidth)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xE8FF5A33),
                                Color(0xD8FF421C)
                            )
                        )
                    )
                    .border(
                        1.dp,
                        Brush.verticalGradient(
                            colors = listOf(Color(0xCCFFFFFF), Color(0x33FFFFFF))
                        ),
                        CircleShape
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
                            tint = if (selected) Color.White else Color(0xFFD6C8C4),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = label,
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) Color.White else Color(0xFFD6C8C4),
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/**
 * Elastic Liquid Glass Switch (mirrors liquidglass.onemorethink.dev Switch).
 */
@Composable
fun LiquidGlassSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 24.dp else 2.dp,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 480f),
        label = "glassSwitchThumb"
    )

    Box(
        modifier = modifier
            .width(54.dp)
            .height(30.dp)
            .clip(CircleShape)
            .background(
                if (checked) {
                    Brush.horizontalGradient(listOf(Color(0xFFFF421C), Color(0xFFFF6842)))
                } else {
                    Brush.horizontalGradient(listOf(Color(0x40FFFFFF), Color(0x28FFFFFF)))
                }
            )
            .border(
                1.dp,
                if (checked) Color(0x88FFFFFF) else Color(0x45FFFFFF),
                CircleShape
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onCheckedChange(!checked) }
            .padding(2.dp)
    ) {
        // Glass droplet thumb
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(26.dp)
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.White, Color(0xFFEBE4E2))
                    )
                )
                .border(1.dp, Color(0xCCFFFFFF), CircleShape)
        )
    }
}
