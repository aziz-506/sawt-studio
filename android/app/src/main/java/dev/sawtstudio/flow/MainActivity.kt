package dev.sawtstudio.flow

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch
import java.io.File

private val ObsidianBg = Color(0xFF06080E)
private val GlassInk = Color(0xFFF4F6FA)
private val GlassMuted = Color(0xFF9BA4B5)
private val AccentBlue = Color(0xFF7FA6FF)
private val AccentEmerald = Color(0xFF34D399)
private val AccentEmber = Color(0xFFE86F45)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        DictationVault.init(this)
        setContent {
            SawtFlowLiquidGlassApp()
        }
    }
}

@Composable
fun SawtFlowLiquidGlassApp() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var uiLang by remember { mutableStateOf(DictationVault.getUiLang(context)) }
    val isAr = uiLang == "ar"
    var selectedTab by remember { mutableIntStateOf(0) }

    val pillRunning by FloatingPillService.running.collectAsState()
    val dlState by ModelManager.downloadState.collectAsState()
    val entries by DictationVault.entries.collectAsState()
    val dockSlot by DictationVault.dockSlot.collectAsState()
    val accessibilityConnected by SawtAccessibilityService.serviceConnected.collectAsState()

    var activeModel by remember { mutableStateOf(DictationVault.getActiveModel(context)) }
    var language by remember { mutableStateOf(DictationVault.getLanguage(context)) }
    var cleanStyle by remember { mutableStateOf(DictationVault.isCleanStyle(context)) }
    var soundCues by remember { mutableStateOf(DictationVault.isSoundCuesEnabled(context)) }
    var haptics by remember { mutableStateOf(DictationVault.isHapticsEnabled(context)) }
    var modelRefreshTick by remember { mutableIntStateOf(0) }

    var hasMic by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var hasAccessibility by remember { mutableStateOf(SawtAccessibilityService.isEnabled(context)) }

    // Live refresh permissions immediately whenever user returns from Android Settings!
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                hasOverlay = Settings.canDrawOverlays(context)
                hasAccessibility = SawtAccessibilityService.isEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(accessibilityConnected) {
        hasAccessibility = SawtAccessibilityService.isEnabled(context)
    }

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasMic = granted }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val activeDownloaded = remember(activeModel, dlState, modelRefreshTick) {
        ModelManager.isDownloaded(context, activeModel)
    }

    val darkScheme = darkColorScheme(
        primary = AccentBlue,
        secondary = AccentEmerald,
        background = ObsidianBg,
        surface = Color(0xFF10141F),
        onBackground = GlassInk,
        onSurface = GlassInk
    )

    CompositionLocalProvider(
        LocalLayoutDirection provides if (isAr) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        MaterialTheme(colorScheme = darkScheme) {
            Box(modifier = Modifier.fillMaxSize().background(ObsidianBg)) {
                // 1. Live animated ambient light canvas behind all Liquid Glass cards
                LiquidMeshBackdrop(pillRunning = pillRunning)

                // 2. Main scrollable workspace
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                ) {
                    // Sleek top header bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(
                                        Brush.linearGradient(
                                            listOf(Color(0x38FFFFFF), Color(0x14FFFFFF))
                                        )
                                    )
                                    .border(
                                        1.dp,
                                        Brush.linearGradient(
                                            listOf(Color(0x66FFFFFF), Color(0x14FFFFFF))
                                        ),
                                        RoundedCornerShape(13.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Rounded.GraphicEq,
                                    contentDescription = null,
                                    tint = GlassInk,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = if (isAr) "صَوت فلو" else "Sawt Flow",
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = GlassInk
                                )
                                Text(
                                    text = if (isAr) "إملاء فوري أوفلاين · 14 لغة" else "Offline Voice Flow · 14 Languages",
                                    fontSize = 11.5.sp,
                                    color = GlassMuted
                                )
                            }
                        }

                        // Compact glass language toggle pill
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color(0x1FFFFFFF))
                                .border(1.dp, Color(0x33FFFFFF), CircleShape)
                                .clickable {
                                    val next = if (isAr) "en" else "ar"
                                    uiLang = next
                                    DictationVault.setUiLang(context, next)
                                }
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = if (isAr) "EN" else "عربي",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = GlassInk
                            )
                        }
                    }

                    // Screen body
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                    ) {
                        when (selectedTab) {
                            0 -> FlowHomeScreen(
                                isAr = isAr,
                                pillRunning = pillRunning,
                                hasMic = hasMic,
                                hasOverlay = hasOverlay,
                                hasAccessibility = hasAccessibility,
                                modelReady = activeDownloaded,
                                dlState = dlState,
                                selectedDock = dockSlot,
                                onSelectDock = { slot ->
                                    SoundCuePlayer.playSnapTick(context)
                                    DictationVault.setDockSlot(context, slot)
                                },
                                onRequestMic = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                onRequestOverlay = {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                    )
                                },
                                onOpenAppInfo = {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                    )
                                },
                                onRequestAccessibility = {
                                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                },
                                onDownloadNano = {
                                    scope.launch {
                                        ModelManager.downloadAndLoad(context, "nano-q4")
                                        activeModel = "nano-q4"
                                        modelRefreshTick++
                                    }
                                },
                                onTogglePill = {
                                    hasOverlay = Settings.canDrawOverlays(context)
                                    hasAccessibility = SawtAccessibilityService.isEnabled(context)
                                    if (!hasMic) {
                                        micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        return@FlowHomeScreen
                                    }
                                    if (!hasOverlay) {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:${context.packageName}")
                                            )
                                        )
                                        return@FlowHomeScreen
                                    }
                                    if (pillRunning) {
                                        SoundCuePlayer.playCancel(context)
                                        FloatingPillService.stop(context)
                                    } else {
                                        SoundCuePlayer.playStart(context)
                                        FloatingPillService.start(context)
                                    }
                                }
                            )

                            1 -> VaultScreen(
                                isAr = isAr,
                                entries = entries,
                                onCopy = { txt ->
                                    SawtAccessibilityService.copyToClipboard(context, txt)
                                    SoundCuePlayer.playInserted(context)
                                    Toast.makeText(
                                        context,
                                        if (isAr) "تم نسخ النص ✓" else "Copied ✓",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                },
                                onShare = { txt ->
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, txt)
                                    }
                                    context.startActivity(Intent.createChooser(sendIntent, null))
                                },
                                onRetranscribe = { item ->
                                    scope.launch {
                                        val wav = item.audioPath?.let { File(it) }
                                        if (wav == null || !wav.isFile) return@launch
                                        val mFile = ModelManager.modelFile(context, activeModel) ?: return@launch
                                        if (SawtNativeEngine.loadedModelId != activeModel) {
                                            SawtNativeEngine.loadModel(activeModel, mFile.absolutePath)
                                        }
                                        val pcm = AudioRecorder16k.readWav16kAsFloat(wav)
                                        val t0 = System.currentTimeMillis()
                                        val res = SawtNativeEngine.transcribe(pcm, language, cleanStyle)
                                        res.getOrNull()?.takeIf { it.isNotBlank() }?.let { fresh ->
                                            DictationVault.updateText(
                                                context,
                                                item.id,
                                                fresh,
                                                (System.currentTimeMillis() - t0) / 1000.0
                                            )
                                            SoundCuePlayer.playInserted(context)
                                            Toast.makeText(
                                                context,
                                                if (isAr) "تمت إعادة التفريغ ✓" else "Re-transcribed ✓",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                },
                                onDelete = { id -> DictationVault.deleteEntry(context, id) }
                            )

                            2 -> ModelsAndSettingsScreen(
                                isAr = isAr,
                                activeModel = activeModel,
                                language = language,
                                cleanStyle = cleanStyle,
                                soundCues = soundCues,
                                haptics = haptics,
                                dlState = dlState,
                                refreshTick = modelRefreshTick,
                                onDownload = { id ->
                                    scope.launch {
                                        ModelManager.downloadAndLoad(context, id)
                                        activeModel = id
                                        modelRefreshTick++
                                    }
                                },
                                onActivate = { id ->
                                    scope.launch {
                                        val f = ModelManager.modelFile(context, id) ?: return@launch
                                        SawtNativeEngine.loadModel(id, f.absolutePath)
                                        DictationVault.setActiveModel(context, id)
                                        activeModel = id
                                        modelRefreshTick++
                                    }
                                },
                                onDeleteModel = { id ->
                                    ModelManager.deleteModel(context, id)
                                    modelRefreshTick++
                                },
                                onLanguageChange = { lang ->
                                    language = lang
                                    DictationVault.setLanguage(context, lang)
                                },
                                onCleanStyleChange = { clean ->
                                    cleanStyle = clean
                                    DictationVault.setCleanStyle(context, clean)
                                },
                                onSoundCuesChange = { enabled ->
                                    soundCues = enabled
                                    DictationVault.setSoundCuesEnabled(context, enabled)
                                    if (enabled) SoundCuePlayer.playStart(context)
                                },
                                onHapticsChange = { enabled ->
                                    haptics = enabled
                                    DictationVault.setHapticsEnabled(context, enabled)
                                }
                            )
                        }
                    }
                }

                // 3. Floating Liquid Glass Bottom Pill Navigation Dock
                FloatingGlassBottomDock(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 24.dp, vertical = 14.dp),
                    isAr = isAr,
                    selectedTab = selectedTab,
                    onSelect = { idx ->
                        if (idx == 0) {
                            hasOverlay = Settings.canDrawOverlays(context)
                            hasAccessibility = SawtAccessibilityService.isEnabled(context)
                        }
                        selectedTab = idx
                    }
                )
            }
        }
    }
}

@Composable
private fun LiquidMeshBackdrop(pillRunning: Boolean) {
    val infinite = rememberInfiniteTransition(label = "liquid_mesh")
    val drift by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12_000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "drift"
    )
    val primaryGlow by animateColorAsState(
        targetValue = if (pillRunning) Color(0x3834D399) else Color(0x366D8EFF),
        animationSpec = tween(700),
        label = "glow"
    )

    Canvas(modifier = Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(primaryGlow, Color.Transparent),
                center = Offset(w * (0.22f + drift * 0.14f), h * (0.14f + drift * 0.05f)),
                radius = w * 0.85f
            ),
            radius = w * 0.85f,
            center = Offset(w * (0.22f + drift * 0.14f), h * (0.14f + drift * 0.05f))
        )

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x2AE86F45), Color.Transparent),
                center = Offset(w * (0.85f - drift * 0.12f), h * (0.42f + drift * 0.06f)),
                radius = w * 0.72f
            ),
            radius = w * 0.72f,
            center = Offset(w * (0.85f - drift * 0.12f), h * (0.42f + drift * 0.06f))
        )

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x2238BDF8), Color.Transparent),
                center = Offset(w * 0.48f, h * (0.88f - drift * 0.08f)),
                radius = w * 0.78f
            ),
            radius = w * 0.78f,
            center = Offset(w * 0.48f, h * (0.88f - drift * 0.08f))
        )
    }
}

/** Authentic layered Liquid Glass container with specular highlight rim. */
@Composable
private fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 26.dp,
    tint: Color = Color(0x17FFFFFF),
    borderAccent: Color = Color(0x42FFFFFF),
    contentPadding: PaddingValues = PaddingValues(18.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        tint,
                        Color(0x0BFFFFFF),
                        Color(0x100E131E)
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        borderAccent,
                        Color(0x14FFFFFF),
                        Color(0x24FFFFFF)
                    )
                ),
                shape = shape
            )
            .padding(contentPadding),
        content = content
    )
}

@Composable
private fun FloatingGlassBottomDock(
    modifier: Modifier = Modifier,
    isAr: Boolean,
    selectedTab: Int,
    onSelect: (Int) -> Unit
) {
    val items = listOf(
        Triple(0, Icons.Rounded.Mic, if (isAr) "الرئيسية" else "Flow"),
        Triple(1, Icons.Rounded.History, if (isAr) "السجل" else "Vault"),
        Triple(2, Icons.Rounded.Tune, if (isAr) "الإعدادات" else "Models")
    )
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xDD171B26), Color(0xEB0E111A))
                )
            )
            .border(
                1.dp,
                Brush.verticalGradient(listOf(Color(0x4AFFFFFF), Color(0x16FFFFFF))),
                CircleShape
            )
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEach { (idx, icon, label) ->
            val selected = selectedTab == idx
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (selected) Color(0x28FFFFFF) else Color.Transparent)
                    .border(
                        width = if (selected) 1.dp else 0.dp,
                        color = if (selected) Color(0x44FFFFFF) else Color.Transparent,
                        shape = CircleShape
                    )
                    .clickable { onSelect(idx) }
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (selected) GlassInk else GlassMuted,
                    modifier = Modifier.size(19.dp)
                )
                Text(
                    text = label,
                    fontSize = 12.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) GlassInk else GlassMuted
                )
            }
        }
    }
}

@Composable
private fun FlowHomeScreen(
    isAr: Boolean,
    pillRunning: Boolean,
    hasMic: Boolean,
    hasOverlay: Boolean,
    hasAccessibility: Boolean,
    modelReady: Boolean,
    dlState: DownloadUiState,
    selectedDock: DockSlot,
    onSelectDock: (DockSlot) -> Unit,
    onRequestMic: () -> Unit,
    onRequestOverlay: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onDownloadNano: () -> Unit,
    onTogglePill: () -> Unit
) {
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = 112.dp)
    ) {
        // Hero Liquid Glass Control Card
        item {
            LiquidGlassCard(
                tint = if (pillRunning) Color(0x2234D399) else Color(0x1E7FA6FF),
                borderAccent = if (pillRunning) Color(0x6634D399) else Color(0x55FFFFFF)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isAr) "الفقاعة العائمة — Wispr Flow" else "Floating Glass Bubble",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = GlassInk
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (isAr)
                                "مثبّتة على طرف الشاشة بدون إزعاج — اضغط وتكلّم، اضغط ✓ للإدراج الفوري، ولو خارج حقل كتابة تظهر لك بطاقة نسخ مؤقتة."
                            else
                                "Magnetically docked at the screen edge — tap to speak, tap ✓ to insert instantly, or copy from the temporary glass card.",
                            fontSize = 12.5.sp,
                            color = GlassMuted,
                            lineHeight = 19.sp
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = onTogglePill,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (pillRunning) AccentEmerald else GlassInk,
                        contentColor = Color(0xFF0A0D14)
                    ),
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) {
                    Icon(
                        if (pillRunning) Icons.Rounded.StopCircle else Icons.Rounded.Mic,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (pillRunning) {
                            if (isAr) "إيقاف الفقاعة العائمة" else "Stop Floating Bubble"
                        } else {
                            if (isAr) "تشغيل الفقاعة العائمة" else "Start Floating Bubble"
                        },
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.5.sp
                    )
                }
            }
        }

        // Model download banner if not yet downloaded
        if (!modelReady) {
            item {
                LiquidGlassCard(tint = Color(0x1FE86F45), borderAccent = Color(0x55E86F45)) {
                    Text(
                        text = if (isAr) "حمّل النموذج الأوفلاين أولاً (335 MB)" else "Download Offline Model (335 MB)",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = GlassInk
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (isAr)
                            "Cohere Transcribe 2.0 Nano يشتغل 100% على جهازك بدون نت — سعودي + إنجليزي + 14 لغة."
                        else
                            "Cohere Transcribe 2.0 Nano runs 100% offline on-device — Arabic, English & 14 languages.",
                        fontSize = 12.5.sp,
                        color = GlassMuted
                    )
                    Spacer(Modifier.height(12.dp))
                    if (dlState.activeModelId != null) {
                        LinearProgressIndicator(
                            progress = { dlState.percent / 100f },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                            color = AccentEmber,
                            trackColor = Color(0x24FFFFFF)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("${dlState.percent}%", fontSize = 12.sp, color = GlassInk)
                    } else {
                        Button(
                            onClick = onDownloadNano,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AccentEmber,
                                contentColor = Color.White
                            ),
                            shape = CircleShape
                        ) {
                            Icon(Icons.Rounded.Download, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isAr) "تحميل Nano الآن" else "Download Nano", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // Magnetic Edge Dock Position Selector (6 clean slots — just like Wispr!)
        item {
            LiquidGlassCard {
                Text(
                    text = if (isAr) "موقع تثبيت الفقاعة على طرف الشاشة" else "Magnetic Edge Dock Position",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = GlassInk
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (isAr)
                        "اختر المكان المفضل (أو اسحب الفقاعة مباشرة وتنجذب لأقرب طرف بدون ما تبقى بنص الشاشة)."
                    else
                        "Pick your preferred edge slot (or drag the bubble — it snaps cleanly to the nearest edge).",
                    fontSize = 12.sp,
                    color = GlassMuted
                )
                Spacer(Modifier.height(12.dp))
                DockPositionPicker(
                    selected = selectedDock,
                    onSelect = onSelectDock
                )
            }
        }

        // Setup permissions checklist
        item {
            SetupGlassRow(
                icon = Icons.Rounded.Mic,
                title = if (isAr) "1. إذن المايكروفون" else "1. Microphone",
                subtitle = if (isAr) "لتسجيل صوتك ومعالجته محلياً على جهازك" else "On-device speech capture",
                ready = hasMic,
                actionLabel = if (isAr) "سماح" else "Allow",
                onAction = onRequestMic
            )
        }

        item {
            SetupGlassRow(
                icon = Icons.Rounded.Layers,
                title = if (isAr) "2. الظهور فوق التطبيقات" else "2. Display Over Apps",
                subtitle = if (isAr) "لإظهار الفقاعة العائمة فوق واتساب وكل التطبيقات" else "Shows bubble over WhatsApp & all apps",
                ready = hasOverlay,
                actionLabel = if (isAr) "تفعيل" else "Enable",
                onAction = onRequestOverlay
            )
        }

        item {
            LiquidGlassCard(
                tint = if (hasAccessibility) Color(0x1634D399) else Color(0x16FFFFFF),
                borderAccent = if (hasAccessibility) Color(0x5034D399) else Color(0x38FFFFFF),
                contentPadding = PaddingValues(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            Icons.Rounded.AutoFixHigh,
                            contentDescription = null,
                            tint = if (hasAccessibility) AccentEmerald else AccentBlue
                        )
                        Column {
                            Text(
                                text = if (isAr) "3. الكتابة المباشرة والتراجع (Undo)" else "3. Direct Auto-Insert & Undo",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = GlassInk
                            )
                            Text(
                                text = if (isAr)
                                    if (hasAccessibility) "مفعّل — يدرج الكلام تلقائياً داخل أي حقل كتابة ✓"
                                    else "يكتب الكلام تلقائياً في شريط الكتابة (مثل Wispr Flow)"
                                else
                                    if (hasAccessibility) "Active — inserts text directly at cursor ✓"
                                    else "Inserts dictated text directly into text boxes",
                                fontSize = 12.sp,
                                color = GlassMuted
                            )
                        }
                    }
                    if (hasAccessibility) {
                        Icon(Icons.Rounded.CheckCircle, null, tint = AccentEmerald)
                    }
                }

                if (!hasAccessibility) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = if (isAr)
                            "تنبيه أجهزة سامسونج/أندرويد 14+: إذا ظهرت رسالة «تم منع التطبيق من الوصول»، اضغط الخطوة (أ) ثم النقاط الثلاث (⋮) أعلى الشاشة ← «السماح بالإعدادات المقيدة»، ثم اضغط الخطوة (ب)."
                        else
                            "Android 14+/Samsung note: If you see \"Restricted setting\", tap Step A -> 3 dots (⋮) -> \"Allow restricted settings\", then tap Step B.",
                        fontSize = 11.5.sp,
                        color = Color(0xFFD6DEEE),
                        lineHeight = 17.5.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOpenAppInfo,
                            shape = CircleShape,
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x44FFFFFF)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                if (isAr) "أ. معلومات التطبيق" else "A. App Info",
                                fontSize = 12.sp,
                                color = GlassInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = onRequestAccessibility,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AccentBlue,
                                contentColor = Color(0xFF0A0D14)
                            ),
                            shape = CircleShape,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                if (isAr) "ب. تفعيل الوصول" else "B. Accessibility",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DockPositionPicker(
    selected: DockSlot,
    onSelect: (DockSlot) -> Unit
) {
    // Mini phone preview with 6 clickable magnetic edge dock pills (always LTR spatial coordinates!)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(136.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0x3805070C))
                .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(20.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            // Left edge column (3 slots)
            Column(
                modifier = Modifier.align(Alignment.CenterStart).fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                listOf(DockSlot.LEFT_TOP, DockSlot.LEFT_MID, DockSlot.LEFT_BOTTOM).forEach { slot ->
                    DockSlotChip(active = selected == slot) { onSelect(slot) }
                }
            }

            // Center subtle phone indicator
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Rounded.Smartphone, null, tint = Color(0x44FFFFFF), modifier = Modifier.size(28.dp))
                Spacer(Modifier.height(4.dp))
                Text(
                    text = selected.key.replace("_", " · ").uppercase(),
                    fontSize = 10.sp,
                    color = GlassMuted,
                    fontWeight = FontWeight.Medium
                )
            }

            // Right edge column (3 slots)
            Column(
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                listOf(DockSlot.RIGHT_TOP, DockSlot.RIGHT_MID, DockSlot.RIGHT_BOTTOM).forEach { slot ->
                    DockSlotChip(active = selected == slot) { onSelect(slot) }
                }
            }
        }
    }
}

@Composable
private fun DockSlotChip(active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .width(42.dp)
            .height(28.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) AccentBlue else Color(0x1CFFFFFF))
            .border(
                width = 1.dp,
                color = if (active) Color.White else Color(0x30FFFFFF),
                shape = RoundedCornerShape(10.dp)
            )
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        if (active) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF0A0D14))
            )
        }
    }
}

@Composable
private fun SetupGlassRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    ready: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    LiquidGlassCard(
        tint = if (ready) Color(0x1534D399) else Color(0x14FFFFFF),
        borderAccent = if (ready) Color(0x4834D399) else Color(0x30FFFFFF),
        contentPadding = PaddingValues(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(icon, null, tint = if (ready) AccentEmerald else GlassMuted)
                Column {
                    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = GlassInk)
                    Text(subtitle, fontSize = 12.sp, color = GlassMuted)
                }
            }
            Spacer(Modifier.width(8.dp))
            if (ready) {
                Icon(Icons.Rounded.CheckCircle, null, tint = AccentEmerald)
            } else {
                Button(
                    onClick = onAction,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0x28FFFFFF),
                        contentColor = GlassInk
                    ),
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(actionLabel, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun VaultScreen(
    isAr: Boolean,
    entries: List<AndroidDictationEntry>,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onRetranscribe: (AndroidDictationEntry) -> Unit,
    onDelete: (String) -> Unit
) {
    if (entries.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().padding(bottom = 80.dp), contentAlignment = Alignment.Center) {
            LiquidGlassCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                Text(
                    text = if (isAr) "سجل الأمان فارغ حالياً" else "Safety Vault is empty",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = GlassInk
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (isAr)
                        "كل جملة تتكلمها بالفقاعة العائمة تُحفظ هنا تلقائياً مع ملف الصوت عشان ما يضيع كلامك أبداً."
                    else
                        "Every dictation and its audio clip are auto-saved here so you never lose a word.",
                    color = GlassMuted,
                    fontSize = 13.sp,
                    lineHeight = 20.sp
                )
            }
        }
        return
    }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 112.dp)
    ) {
        items(entries, key = { it.id }) { item ->
            LiquidGlassCard(contentPadding = PaddingValues(16.dp)) {
                Text(item.text, fontSize = 15.sp, lineHeight = 24.sp, color = GlassInk)
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { onCopy(item.text) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0x28FFFFFF),
                            contentColor = GlassInk
                        ),
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(if (isAr) "نسخ" else "Copy", fontSize = 12.sp)
                    }
                    Button(
                        onClick = { onShare(item.text) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0x18FFFFFF),
                            contentColor = GlassInk
                        ),
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(if (isAr) "مشاركة" else "Share", fontSize = 12.sp)
                    }
                    if (item.audioPath != null) {
                        IconButton(onClick = { onRetranscribe(item) }) {
                            Icon(Icons.Rounded.Refresh, null, tint = AccentEmerald)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { onDelete(item.id) }) {
                        Icon(Icons.Rounded.DeleteOutline, null, tint = GlassMuted)
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelsAndSettingsScreen(
    isAr: Boolean,
    activeModel: String,
    language: String,
    cleanStyle: Boolean,
    soundCues: Boolean,
    haptics: Boolean,
    dlState: DownloadUiState,
    refreshTick: Int,
    onDownload: (String) -> Unit,
    onActivate: (String) -> Unit,
    onDeleteModel: (String) -> Unit,
    onLanguageChange: (String) -> Unit,
    onCleanStyleChange: (Boolean) -> Unit,
    onSoundCuesChange: (Boolean) -> Unit,
    onHapticsChange: (Boolean) -> Unit
) {
    val context = LocalContext.current
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 112.dp)
    ) {
        items(ModelManager.catalog) { spec ->
            val downloaded = remember(spec.id, dlState, refreshTick) {
                ModelManager.isDownloaded(context, spec.id)
            }
            val isActive = downloaded && activeModel == spec.id
            LiquidGlassCard(
                tint = if (isActive) Color(0x1B34D399) else Color(0x14FFFFFF),
                borderAccent = if (isActive) Color(0x5034D399) else Color(0x34FFFFFF)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (isAr) spec.nameAr else spec.nameEn, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, color = GlassInk)
                    Text("${spec.sizeMb} MB", fontSize = 12.sp, color = AccentBlue, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(4.dp))
                Text(if (isAr) spec.descAr else spec.descEn, fontSize = 12.5.sp, color = GlassMuted)
                Spacer(Modifier.height(12.dp))

                if (dlState.activeModelId == spec.id) {
                    LinearProgressIndicator(
                        progress = { dlState.percent / 100f },
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                        color = AccentBlue,
                        trackColor = Color(0x24FFFFFF)
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("${dlState.percent}%", fontSize = 12.sp, color = GlassInk)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isActive) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color(0x2834D399))
                                    .border(1.dp, Color(0x5534D399), CircleShape)
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    if (isAr) "نشط وجاهز ✓" else "Active & Ready ✓",
                                    color = AccentEmerald,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        } else if (downloaded) {
                            Button(
                                onClick = { onActivate(spec.id) },
                                colors = ButtonDefaults.buttonColors(containerColor = GlassInk, contentColor = Color(0xFF0A0D14)),
                                shape = CircleShape
                            ) {
                                Text(if (isAr) "تفعيل" else "Use", fontWeight = FontWeight.Bold)
                            }
                        } else {
                            Button(
                                onClick = { onDownload(spec.id) },
                                enabled = dlState.activeModelId == null,
                                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color(0xFF0A0D14)),
                                shape = CircleShape
                            ) {
                                Text(if (isAr) "تحميل النموذج" else "Download", fontWeight = FontWeight.Bold)
                            }
                        }
                        if (downloaded) {
                            OutlinedButton(
                                onClick = { onDeleteModel(spec.id) },
                                shape = CircleShape,
                                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x38FFFFFF))
                            ) {
                                Text(if (isAr) "حذف" else "Delete", color = GlassMuted)
                            }
                        }
                    }
                }
            }
        }

        // Dictation & Wispr Audio Preferences
        item {
            LiquidGlassCard {
                Text(
                    if (isAr) "تفضيلات الإملاء والصوت" else "Dictation & Audio Feedback",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = GlassInk
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("auto" to (if (isAr) "تلقائي 14 لغة" else "Auto 14"), "ar" to "العربية", "en" to "EN").forEach { (code, lbl) ->
                        val sel = language == code
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (sel) GlassInk else Color(0x1CFFFFFF))
                                .border(1.dp, if (sel) GlassInk else Color(0x30FFFFFF), CircleShape)
                                .clickable { onLanguageChange(code) }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                lbl,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (sel) Color(0xFF0A0D14) else GlassInk
                            )
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                SettingToggleRow(
                    label = if (isAr) "أصوات التفاعل (عند البدء والإنهاء مثل Wispr)" else "Wispr-style interaction chimes",
                    checked = soundCues,
                    onCheckedChange = onSoundCuesChange
                )
                SettingToggleRow(
                    label = if (isAr) "الاهتزاز اللمسي عند السحب والتثبيت" else "Tactile haptics on tap & edge snap",
                    checked = haptics,
                    onCheckedChange = onHapticsChange
                )
                SettingToggleRow(
                    label = if (isAr) "الأسلوب النظيف (إزالة الحشو والتأتأة)" else "Clean dictation (remove fillers)",
                    checked = cleanStyle,
                    onCheckedChange = onCleanStyleChange
                )
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = GlassInk,
            modifier = Modifier.weight(1f).padding(end = 10.dp)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF0A0D14),
                checkedTrackColor = AccentEmerald,
                uncheckedThumbColor = GlassMuted,
                uncheckedTrackColor = Color(0x28FFFFFF)
            )
        )
    }
}
