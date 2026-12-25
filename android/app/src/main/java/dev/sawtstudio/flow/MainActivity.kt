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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        CrashGuard.install(this)
        DictationVault.init(this)
        SoundCuePlayer.preload(this)
        setContent {
            SawtFlowApp()
        }
    }
}

// Calm Content-Layer Surface Tokens (iOS 26 Two-Layer HIG: matte content below, refractive Liquid Glass chrome above)
private val SurfaceCardBg = Color(0xFF161413)
private val SurfaceCardElevated = Color(0xFF1F1B1A)
private val SurfaceHairline = Color(0xFF292422)
private val TextPrimary = Color(0xFFFDFBF9)
private val TextSecondary = Color(0xFFA29995)
private val TextTertiary = Color(0xFF756D69)

@Composable
fun SawtFlowApp() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var uiLang by remember { mutableStateOf(DictationVault.getUiLang(context)) }
    val isAr = uiLang == "ar"
    var selectedTab by remember { mutableIntStateOf(0) }

    val pillRunning by FloatingPillService.running.collectAsState()
    val dlState by ModelManager.downloadState.collectAsState()
    val entries by DictationVault.entries.collectAsState()
    val appearance by DictationVault.appearance.collectAsState()
    val snoozeUntilMs by DictationVault.snoozeUntilMs.collectAsState()
    val accessibilityConnected by SawtAccessibilityService.serviceConnected.collectAsState()

    var activeModel by remember { mutableStateOf(DictationVault.getActiveModel(context)) }
    var language by remember { mutableStateOf(DictationVault.getLanguage(context)) }
    var cleanStyle by remember { mutableStateOf(DictationVault.isCleanStyle(context)) }
    var soundCues by remember { mutableStateOf(DictationVault.isSoundCuesEnabled(context)) }
    var haptics by remember { mutableStateOf(DictationVault.isHapticsEnabled(context)) }
    var userStoppedManually by remember { mutableStateOf(false) }
    var modelRefreshTick by remember { mutableIntStateOf(0) }
    var lastErrorText by remember { mutableStateOf(CrashGuard.readLastError(context)) }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(snoozeUntilMs) {
        while (snoozeUntilMs > System.currentTimeMillis()) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
        nowMs = System.currentTimeMillis()
    }
    val snoozeRemainingSec = if (snoozeUntilMs > nowMs) ((snoozeUntilMs - nowMs - 1L) / 1000L) + 1L else 0L
    val isSnoozed = snoozeRemainingSec > 0L

    // Quick inline voice test state
    val testRecorder = remember { AudioRecorder16k() }
    var testRecording by remember { mutableStateOf(false) }
    var testProcessing by remember { mutableStateOf(false) }
    var testAmp by remember { mutableFloatStateOf(0.2f) }
    var testResult by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose { testRecorder.cancel() }
    }

    var hasMic by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var hasAccessibility by remember { mutableStateOf(SawtAccessibilityService.isEnabled(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                hasOverlay = Settings.canDrawOverlays(context)
                hasAccessibility = SawtAccessibilityService.isEnabled(context)
                lastErrorText = CrashGuard.readLastError(context)
                nowMs = System.currentTimeMillis()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(accessibilityConnected) {
        hasAccessibility = SawtAccessibilityService.isEnabled(context)
    }

    LaunchedEffect(hasMic, hasOverlay, userStoppedManually, isSnoozed) {
        if (hasMic && hasOverlay && !FloatingPillService.running.value && !userStoppedManually && !isSnoozed) {
            runCatching { FloatingPillService.start(context) }
        }
    }

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasMic = granted }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    val activeDownloaded = remember(activeModel, dlState, modelRefreshTick) {
        ModelManager.isDownloaded(context, activeModel)
    }

    val totalWords = remember(entries) {
        entries.sumOf { e ->
            e.text.trim().split(Regex("\\s+")).count { it.isNotBlank() }
        }
    }

    fun toggleBubbleService(enable: Boolean) {
        hasOverlay = Settings.canDrawOverlays(context)
        hasAccessibility = SawtAccessibilityService.isEnabled(context)
        if (enable) {
            if (!hasMic) {
                micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                return
            }
            if (!hasOverlay) {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                )
                return
            }
            userStoppedManually = false
            DictationVault.endSnooze(context)
            SoundCuePlayer.playStart(context)
            runCatching { FloatingPillService.start(context) }
        } else {
            userStoppedManually = true
            SoundCuePlayer.playCancel(context)
            FloatingPillService.stop(context)
        }
    }

    // Live GPU GraphicsLayer capturing scrolling content so Layer 2 floating Liquid Glass chrome refracts it!
    val contentLayer = rememberGraphicsLayer()
    val backdrops = remember(contentLayer) { LiquidGlassBackdrops(contentLayer = contentLayer) }

    val colorScheme = darkColorScheme(
        primary = SawtBrand.Vermilion,
        secondary = SawtBrand.White,
        background = Color(0xFF0B0A09),
        surface = SurfaceCardBg,
        onPrimary = SawtBrand.White,
        onBackground = TextPrimary,
        onSurface = TextPrimary
    )

    CompositionLocalProvider(
        LocalLayoutDirection provides if (isAr) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        MaterialTheme(colorScheme = colorScheme) {
            Box(modifier = Modifier.fillMaxSize()) {
                // LAYER 1: Content Layer recorded into contentLayer.
                // LocalLiquidGlassBackdrops MUST be null here so no child can recursively draw contentLayer into itself!
                CompositionLocalProvider(LocalLiquidGlassBackdrops provides null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawWithContent {
                                backdrops.isRecording = true
                                try {
                                    contentLayer.record {
                                        this@drawWithContent.drawContent()
                                    }
                                } finally {
                                    backdrops.isRecording = false
                                }
                                drawLayer(contentLayer)
                            }
                    ) {
                    SawtStudioCanvas()

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                    ) {
                        // Wispr-Flow Inspired Minimal Header: Brand + Single Master Toggle + Lang
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(11.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(12.dp))
                                ) {
                                    SawtMascotAnimated(
                                        modifier = Modifier.fillMaxSize(),
                                        mood = when {
                                            testRecording -> MascotMood.LISTENING
                                            testProcessing -> MascotMood.THINKING
                                            pillRunning && !isSnoozed -> MascotMood.LISTENING
                                            else -> MascotMood.IDLE
                                        },
                                        voiceAmp = if (testRecording) testAmp else if (pillRunning) 0.42f else 0.18f
                                    )
                                }
                                Column {
                                    Text(
                                        text = "Sawt Flow",
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = TextPrimary,
                                        letterSpacing = (-0.3).sp
                                    )
                                    Text(
                                        text = when {
                                            isSnoozed -> if (isAr) "في وضع النوم" else "Snoozed"
                                            pillRunning -> if (isAr) "الفقاعة جاهزة" else "Bubble active"
                                            else -> if (isAr) "متوقف" else "Off"
                                        },
                                        fontSize = 11.5.sp,
                                        color = if (pillRunning && !isSnoozed) SawtBrand.Vermilion else TextSecondary
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(SurfaceCardElevated)
                                        .border(0.8.dp, SurfaceHairline, CircleShape)
                                        .clickable {
                                            val next = if (isAr) "en" else "ar"
                                            uiLang = next
                                            DictationVault.setUiLang(context, next)
                                        }
                                        .padding(horizontal = 11.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = if (isAr) "EN" else "عربي",
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TextSecondary
                                    )
                                }
                                LiquidGlassSwitch(
                                    checked = pillRunning && !isSnoozed,
                                    onCheckedChange = { enable ->
                                        if (isSnoozed && enable) {
                                            SoundCuePlayer.playWake(context)
                                            FloatingPillService.wakeNow(context)
                                        } else {
                                            toggleBubbleService(enable)
                                        }
                                    }
                                )
                            }
                        }

                        HorizontalDivider(color = SurfaceHairline.copy(alpha = 0.65f), thickness = 0.7.dp)

                        // Active Screen Content
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp)
                        ) {
                            when (selectedTab) {
                                0 -> HomeFlowScreen(
                                    isAr = isAr,
                                    totalWords = totalWords,
                                    entries = entries,
                                    pillRunning = pillRunning,
                                    isSnoozed = isSnoozed,
                                    snoozeRemainingSec = snoozeRemainingSec,
                                    snoozeMinutes = appearance.snoozeMinutes,
                                    hasMic = hasMic,
                                    hasOverlay = hasOverlay,
                                    hasAccessibility = hasAccessibility,
                                    modelReady = activeDownloaded,
                                    dlState = dlState,
                                    testRecording = testRecording,
                                    testProcessing = testProcessing,
                                    testResult = testResult,
                                    onSnoozeNow = {
                                        SoundCuePlayer.playSnoozeConfirm(context)
                                        FloatingPillService.snooze(context, appearance.snoozeMinutes)
                                    },
                                    onWakeNow = {
                                        SoundCuePlayer.playWake(context)
                                        FloatingPillService.wakeNow(context)
                                    },
                                    onRequestMic = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                    onRequestOverlay = {
                                        context.startActivity(
                                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                        )
                                    },
                                    onOpenAppInfo = {
                                        context.startActivity(
                                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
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
                                    onToggleTestRecord = {
                                        if (!hasMic) {
                                            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            return@HomeFlowScreen
                                        }
                                        if (!activeDownloaded) {
                                            Toast.makeText(
                                                context,
                                                if (isAr) "حمّل نموذج Nano أولاً" else "Download Nano first",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            return@HomeFlowScreen
                                        }
                                        if (testRecording) {
                                            SoundCuePlayer.playConfirm(context)
                                            testRecording = false
                                            testProcessing = true
                                            scope.launch {
                                                val (pcmFloat, _) = withContext(Dispatchers.IO) { testRecorder.stop() }
                                                val mFile = ModelManager.modelFile(context, activeModel)
                                                if (mFile != null && SawtNativeEngine.loadedModelId != activeModel) {
                                                    SawtNativeEngine.loadModel(activeModel, mFile.absolutePath)
                                                }
                                                val res = SawtNativeEngine.transcribe(pcmFloat, language, cleanStyle)
                                                testProcessing = false
                                                val out = res.getOrNull()?.trim().orEmpty()
                                                testResult = if (out.isNotBlank()) {
                                                    SoundCuePlayer.playInserted(context)
                                                    out
                                                } else {
                                                    res.exceptionOrNull()?.message
                                                        ?: if (isAr) "لم يُسمع كلام واضح — جرّب مرة ثانية" else "No speech detected"
                                                }
                                            }
                                        } else if (!testProcessing) {
                                            testResult = null
                                            SoundCuePlayer.playStart(context)
                                            val ok = testRecorder.start(onLevel = { lvl, _ -> testAmp = lvl })
                                            if (ok) {
                                                testRecording = true
                                            } else {
                                                Toast.makeText(context, testRecorder.lastError ?: "Mic busy", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    },
                                    onCopy = { txt ->
                                        SawtAccessibilityService.copyToClipboard(context, txt)
                                        SoundCuePlayer.playInserted(context)
                                        Toast.makeText(context, if (isAr) "تم النسخ ✓" else "Copied ✓", Toast.LENGTH_SHORT).show()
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
                                                DictationVault.updateText(context, item.id, fresh, (System.currentTimeMillis() - t0) / 1000.0)
                                                SoundCuePlayer.playInserted(context)
                                                Toast.makeText(context, if (isAr) "تمت إعادة التفريغ ✓" else "Re-transcribed ✓", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    },
                                    onDelete = { id -> DictationVault.deleteEntry(context, id) }
                                )

                                1 -> BubbleOpticsScreen(
                                    isAr = isAr,
                                    appearance = appearance,
                                    onUpdate = { updated -> DictationVault.setAppearance(context, updated) },
                                    onReset = {
                                        DictationVault.resetAppearance(context, resetPosition = true)
                                        SoundCuePlayer.playSnapTick(context)
                                    }
                                )

                                2 -> SettingsAndModelsScreen(
                                    isAr = isAr,
                                    activeModel = activeModel,
                                    language = language,
                                    cleanStyle = cleanStyle,
                                    soundCues = soundCues,
                                    haptics = haptics,
                                    hasMic = hasMic,
                                    hasOverlay = hasOverlay,
                                    hasAccessibility = hasAccessibility,
                                    dlState = dlState,
                                    refreshTick = modelRefreshTick,
                                    lastErrorText = lastErrorText,
                                    onClearError = {
                                        CrashGuard.clear(context)
                                        lastErrorText = null
                                    },
                                    onRequestMic = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                    onRequestOverlay = {
                                        context.startActivity(
                                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                                        )
                                    },
                                    onOpenAppInfo = {
                                        context.startActivity(
                                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                                        )
                                    },
                                    onRequestAccessibility = {
                                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                    },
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
                }
                }

                // LAYER 2: Floating Real AGSL Liquid Glass Bottom Dock (strictly outside Layer 1, safe to refract contentLayer!)
                val navTabs = remember(isAr) {
                    listOf(
                        Triple(0, Icons.Rounded.Home, if (isAr) "الرئيسية" else "Home"),
                        Triple(1, Icons.Rounded.BlurOn, if (isAr) "الفقاعة" else "Bubble"),
                        Triple(2, Icons.Rounded.Tune, if (isAr) "الإعدادات" else "Settings")
                    )
                }
                CompositionLocalProvider(LocalLiquidGlassBackdrops provides backdrops) {
                    LiquidGlassTabBar(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 22.dp, vertical = 14.dp)
                            .fillMaxWidth(),
                        tabs = navTabs,
                        selectedIndex = selectedTab,
                        onSelect = { idx ->
                            SoundCuePlayer.playSnapTick(context)
                            if (idx == 0 || idx == 2) {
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
}

/** Clean matte content-layer card — zero heavy borders or neon gradients. */
@Composable
private fun ContentCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(18.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(SurfaceCardBg)
            .border(0.8.dp, SurfaceHairline, RoundedCornerShape(22.dp))
            .padding(contentPadding),
        content = content
    )
}

@Composable
private fun HomeFlowScreen(
    isAr: Boolean,
    totalWords: Int,
    entries: List<AndroidDictationEntry>,
    pillRunning: Boolean,
    isSnoozed: Boolean,
    snoozeRemainingSec: Long,
    snoozeMinutes: Int,
    hasMic: Boolean,
    hasOverlay: Boolean,
    hasAccessibility: Boolean,
    modelReady: Boolean,
    dlState: DownloadUiState,
    testRecording: Boolean,
    testProcessing: Boolean,
    testResult: String?,
    onSnoozeNow: () -> Unit,
    onWakeNow: () -> Unit,
    onRequestMic: () -> Unit,
    onRequestOverlay: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onDownloadNano: () -> Unit,
    onToggleTestRecord: () -> Unit,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onRetranscribe: (AndroidDictationEntry) -> Unit,
    onDelete: (String) -> Unit
) {
    val needsSetup = !hasMic || !hasOverlay || !hasAccessibility || !modelReady
    val timeFmt = remember { SimpleDateFormat("h:mm a", Locale.US) }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 114.dp)
    ) {
        // Active Snooze Banner (only when sleeping)
        if (isSnoozed) {
            item {
                val clock = String.format(Locale.US, "%02d:%02d", snoozeRemainingSec / 60L, snoozeRemainingSec % 60L)
                ContentCard(contentPadding = PaddingValues(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isAr) "وضع النوم نشط ($clock)" else "Bubble snoozed ($clock)",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.5.sp,
                                color = TextPrimary
                            )
                            Text(
                                text = if (isAr) "هز الجهاز مرتين أو اضغط للاستيقاظ" else "Double-shake phone or tap to wake",
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        LiquidGlassButton(
                            onClick = onWakeNow,
                            tintedVermilion = true,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(if (isAr) "إيقاظ" else "Wake", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                }
            }
        }

        // Compact Setup Card (auto-hides completely once all 4 requirements are ready!)
        if (needsSetup) {
            item {
                ContentCard(contentPadding = PaddingValues(18.dp)) {
                    Text(
                        text = if (isAr) "إكمال التفعيل السريع" else "Quick setup",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    Spacer(Modifier.height(10.dp))

                    if (!modelReady) {
                        SetupItemCompact(
                            title = if (isAr) "نموذج الصوت الأوفلاين (335 MB)" else "Offline model (335 MB)",
                            done = false,
                            actionLabel = if (dlState.activeModelId != null) "${dlState.percent}%" else (if (isAr) "تحميل" else "Download"),
                            enabled = dlState.activeModelId == null,
                            onClick = onDownloadNano
                        )
                        if (dlState.activeModelId != null) {
                            Spacer(Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = { dlState.percent / 100f },
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                                color = SawtBrand.Vermilion,
                                trackColor = Color(0x28FFFFFF)
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                    }

                    if (!hasMic) {
                        SetupItemCompact(
                            title = if (isAr) "إذن المايكروفون" else "Microphone permission",
                            done = false,
                            actionLabel = if (isAr) "سماح" else "Allow",
                            onClick = onRequestMic
                        )
                        Spacer(Modifier.height(8.dp))
                    }

                    if (!hasOverlay) {
                        SetupItemCompact(
                            title = if (isAr) "الظهور فوق التطبيقات" else "Display over apps",
                            done = false,
                            actionLabel = if (isAr) "تفعيل" else "Enable",
                            onClick = onRequestOverlay
                        )
                        Spacer(Modifier.height(8.dp))
                    }

                    if (!hasAccessibility) {
                        Text(
                            text = if (isAr) "الإدراج التلقائي (إمكانية الوصول)" else "Auto-appear & Direct Insert",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = if (isAr)
                                "في سامسونج: افتح (أ) ← النقاط الثلاث ⋮ ← السماح بالإعدادات المقيدة، ثم (ب) لتفعيل الخدمة."
                            else
                                "Samsung: Open (A) -> 3 dots ⋮ -> Allow restricted settings, then (B).",
                            fontSize = 11.5.sp,
                            color = TextSecondary,
                            lineHeight = 16.5.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LiquidGlassButton(
                                onClick = onOpenAppInfo,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(if (isAr) "أ. معلومات التطبيق" else "A. App Info", fontSize = 12.sp, color = TextPrimary, maxLines = 1)
                            }
                            LiquidGlassButton(
                                onClick = onRequestAccessibility,
                                tintedVermilion = true,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(if (isAr) "ب. تفعيل الوصول" else "B. Accessibility", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        // Wispr-Flow Editorial Word Counter & Quick Actions Card
        item {
            ContentCard(contentPadding = PaddingValues(horizontal = 22.dp, vertical = 22.dp)) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (isAr) "$totalWords كلمة" else "$totalWords words",
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        letterSpacing = (-1.0).sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (isAr) "أُمليت محلياً على جهازك بدون إنترنت" else "dictated 100% offline on this device",
                        fontSize = 13.sp,
                        color = TextSecondary
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (modelReady && hasMic) {
                            LiquidGlassButton(
                                onClick = onToggleTestRecord,
                                tintedVermilion = !testRecording,
                                tintedDark = testRecording,
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)
                            ) {
                                Icon(
                                    if (testRecording) Icons.Rounded.Check else Icons.Rounded.Mic,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = when {
                                        testRecording -> if (isAr) "إنهاء ✓" else "Done ✓"
                                        testProcessing -> if (isAr) "جاري التفريغ..." else "Transcribing..."
                                        else -> if (isAr) "تجربة الصوت" else "Test voice"
                                    },
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }
                        if (pillRunning && !isSnoozed) {
                            LiquidGlassButton(
                                onClick = onSnoozeNow,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Icon(Icons.Rounded.Bedtime, null, tint = TextPrimary, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = if (isAr) "نوم ${snoozeMinutes}د" else "Sleep ${snoozeMinutes}m",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = TextPrimary
                                )
                            }
                        }
                    }

                    if (!testResult.isNullOrBlank()) {
                        Spacer(Modifier.height(14.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(SurfaceCardElevated)
                                .border(0.8.dp, SurfaceHairline, RoundedCornerShape(14.dp))
                                .clickable { onCopy(testResult) }
                                .padding(12.dp)
                        ) {
                            Text(testResult, color = TextPrimary, fontSize = 14.sp, lineHeight = 22.sp)
                        }
                    }
                }
            }
        }

        // Section Header: Recent Dictations (Wispr Flow Mobbin Home Pattern)
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isAr) "سجل الإملاء الأخير" else "Recent dictations",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextSecondary
                )
                if (entries.isNotEmpty()) {
                    Text(
                        text = "${entries.size}",
                        fontSize = 12.sp,
                        color = TextTertiary
                    )
                }
            }
        }

        if (entries.isEmpty()) {
            item {
                ContentCard(contentPadding = PaddingValues(20.dp)) {
                    Text(
                        text = if (isAr) "افتح أي خانة بحث أو واتساب واضغط الفقاعة للتكلم" else "Open any text box and tap the bubble to speak",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextPrimary
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (isAr)
                            "كل جملة تتكلمها تُحفظ هنا تلقائياً مع الصوت — لو احتجت تنسخها أو تتراجع عنها."
                        else
                            "Every dictation is auto-saved here with its audio clip so nothing is ever lost.",
                        fontSize = 12.5.sp,
                        color = TextSecondary,
                        lineHeight = 19.sp
                    )
                }
            }
        } else {
            items(entries, key = { it.id }) { item ->
                ContentCard(contentPadding = PaddingValues(16.dp)) {
                    Text(
                        text = item.text,
                        fontSize = 15.sp,
                        lineHeight = 23.sp,
                        color = TextPrimary
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val stamp = remember(item.timestampMs) {
                            if (item.timestampMs > 0L) timeFmt.format(Date(item.timestampMs)) else ""
                        }
                        Text(
                            text = stamp,
                            fontSize = 11.5.sp,
                            color = TextTertiary
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { onCopy(item.text) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Rounded.ContentCopy, null, tint = TextSecondary, modifier = Modifier.size(17.dp))
                            }
                            IconButton(
                                onClick = { onShare(item.text) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Rounded.Share, null, tint = TextSecondary, modifier = Modifier.size(17.dp))
                            }
                            if (item.audioPath != null) {
                                IconButton(
                                    onClick = { onRetranscribe(item) },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Rounded.Refresh, null, tint = SawtBrand.Vermilion, modifier = Modifier.size(17.dp))
                                }
                            }
                            IconButton(
                                onClick = { onDelete(item.id) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, null, tint = TextTertiary, modifier = Modifier.size(17.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupItemCompact(
    title: String,
    done: Boolean,
    actionLabel: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 13.5.sp,
            color = TextPrimary,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(10.dp))
        if (done) {
            Icon(Icons.Rounded.CheckCircle, null, tint = SawtBrand.Vermilion, modifier = Modifier.size(20.dp))
        } else {
            LiquidGlassButton(
                onClick = onClick,
                tintedVermilion = true,
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 13.dp, vertical = 7.dp)
            ) {
                Text(actionLabel, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
}

/**
 * Tab 1: Dedicated Bubble & Real Liquid Glass Optics Studio.
 * Features a realistic chat backdrop layer right beneath the live Liquid Glass bubble so
 * the user immediately sees 7-band GPU lens refraction bending the text underneath!
 */
@Composable
private fun BubbleOpticsScreen(
    isAr: Boolean,
    appearance: OverlayAppearance,
    onUpdate: (OverlayAppearance) -> Unit,
    onReset: () -> Unit
) {
    val previewBackdrop = rememberGraphicsLayer()
    val previewRecording = remember { java.util.concurrent.atomic.AtomicBoolean(false) }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 114.dp)
    ) {
        // Live Refractive Preview Stage over Realistic Chat Text
        item {
            ContentCard(contentPadding = PaddingValues(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = if (isAr) "معاينة الزجاج السائل الحقيقية" else "Live Liquid Glass Preview",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            text = if (isAr) "التعديلات تتطبق فوراً على الفقاعة العائمة" else "Changes update your floating bubble live",
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    }
                    Text(
                        text = if (isAr) "إعادة ضبط" else "Reset",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SawtBrand.Vermilion,
                        modifier = Modifier.clickable { onReset() }
                    )
                }

                Spacer(Modifier.height(14.dp))

                // Realistic high-contrast chat backdrop recorded into `previewBackdrop`
                // so the Liquid Glass bubble physically refracts the text & accent stripe underneath!
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(132.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .border(0.8.dp, SurfaceHairline, RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawWithContent {
                                previewRecording.set(true)
                                try {
                                    previewBackdrop.record {
                                        this@drawWithContent.drawContent()
                                    }
                                } finally {
                                    previewRecording.set(false)
                                }
                                drawLayer(previewBackdrop)
                            }
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(Color(0xFF1F1C1B), Color(0xFF2B1B17), Color(0xFF1A1D22))
                                )
                            )
                            .padding(14.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF2E2A28))
                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = if (isAr) "السلام عليكم، خلصت العرض الجديد؟" else "Hey! Did you finish the new build?",
                                    fontSize = 12.5.sp,
                                    color = Color(0xFFEBE4E0)
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .align(Alignment.End)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(SawtBrand.Vermilion)
                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = if (isAr) "إيه جاهز وسريع جداً 100% أوفلاين!" else "Yes! Ready & instant 100% offline.",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color.White
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(CircleShape)
                                    .background(Color(0xFF111010))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (isAr) "اكتب رسالة..." else "Message...",
                                    fontSize = 11.5.sp,
                                    color = TextTertiary
                                )
                            }
                        }
                    }

                    // Live Refracting Liquid Glass Floating Bubble Preview
                    val previewTint = when (appearance.glassStyle) {
                        GlassStyle.CLEAR_LIGHT -> Color.White.copy(alpha = (appearance.opacityAlpha() * 0.38f).coerceIn(0.10f, 0.72f))
                        GlassStyle.OBSIDIAN_DARK -> Color(0xFF120F0E).copy(alpha = (appearance.opacityAlpha() * 0.80f).coerceIn(0.20f, 0.90f))
                        GlassStyle.VERMILION_TINT -> SawtBrand.Vermilion.copy(alpha = (appearance.opacityAlpha() * 0.85f).coerceIn(0.25f, 0.92f))
                        GlassStyle.AUTO -> Color(0xFF181413).copy(alpha = (appearance.opacityAlpha() * 0.52f).coerceIn(0.14f, 0.82f))
                    }
                    LiquidGlassSurface(
                        modifier = Modifier.size((appearance.bubbleSizeDp + 10).dp),
                        cornerRadius = (appearance.bubbleCornerRadiusDp() + 3f).dp,
                        tintColor = previewTint,
                        blurRadius = (appearance.blurRadiusPx() / 5f).coerceIn(0f, 14f).dp,
                        refractionHeight = (8f + appearance.refractionNormalized() * 12f).dp,
                        refractionAmount = (appearance.refractionStrengthDp() * 1.05f).dp,
                        dispersion = appearance.refractionNormalized() * 1.15f,
                        highlightAlpha = 0.68f,
                        customBackdropLayer = previewBackdrop,
                        isCustomBackdropRecording = { previewRecording.get() }
                    ) {
                        SawtMascotAnimated(
                            modifier = Modifier.fillMaxSize().padding(5.dp),
                            mood = MascotMood.IDLE,
                            backgroundColor = if (appearance.drawVermilionMascotBg()) SawtBrand.Vermilion else Color.Transparent
                        )
                    }
                }
            }
        }

        // Size & Material Selectors
        item {
            ContentCard(contentPadding = PaddingValues(18.dp)) {
                Text(
                    text = if (isAr) "حجم الفقاعة" else "Bubble size",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OverlayAppearance.ALLOWED_BUBBLE_SIZES_DP.forEach { sz ->
                        val active = appearance.bubbleSizeDp == sz
                        LiquidGlassButton(
                            onClick = { onUpdate(appearance.copy(bubbleSizeDp = sz)) },
                            tintedVermilion = active,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(vertical = 9.dp)
                        ) {
                            Text("${sz}dp", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))

                Text(
                    text = if (isAr) "نمط الزجاج" else "Glass style",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val styles = listOf(
                        GlassStyle.AUTO to (if (isAr) "تلقائي" else "Auto"),
                        GlassStyle.CLEAR_LIGHT to (if (isAr) "شفاف" else "Clear"),
                        GlassStyle.OBSIDIAN_DARK to (if (isAr) "داكن" else "Dark"),
                        GlassStyle.VERMILION_TINT to (if (isAr) "قرمزي" else "Brand")
                    )
                    styles.forEach { (style, label) ->
                        val active = appearance.glassStyle == style
                        LiquidGlassButton(
                            onClick = { onUpdate(appearance.copy(glassStyle = style)) },
                            tintedVermilion = active,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(vertical = 9.dp)
                        ) {
                            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                        }
                    }
                }
            }
        }

        // Optical Sliders (Custom Liquid Glass Sliders)
        item {
            ContentCard(contentPadding = PaddingValues(18.dp)) {
                Text(
                    text = if (isAr) "خصائص الزجاج السائل" else "Optical controls",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Spacer(Modifier.height(10.dp))

                GlassSliderRow(
                    label = if (isAr) "الضبابية (Blur)" else "Blur",
                    value = appearance.blurPercent,
                    range = 0f..100f,
                    onValueChange = { onUpdate(appearance.copy(blurPercent = it)) }
                )
                GlassSliderRow(
                    label = if (isAr) "الشفافية (Opacity)" else "Opacity",
                    value = appearance.opacityPercent,
                    range = 15f..95f,
                    onValueChange = { onUpdate(appearance.copy(opacityPercent = it)) }
                )
                GlassSliderRow(
                    label = if (isAr) "الانكسار الزجاجي (Refraction)" else "Refraction",
                    value = appearance.refractionPercent,
                    range = 0f..100f,
                    onValueChange = { onUpdate(appearance.copy(refractionPercent = it)) }
                )
                GlassSliderRow(
                    label = if (isAr) "وضوح السكون" else "Idle opacity",
                    value = appearance.idleDimPercent,
                    range = 30f..100f,
                    onValueChange = { onUpdate(appearance.copy(idleDimPercent = it)) }
                )
            }
        }

        // Behavior & Snooze Duration
        item {
            ContentCard(contentPadding = PaddingValues(18.dp)) {
                SettingToggleRow(
                    label = if (isAr) "الظهور فقط عند فتح لوحة المفاتيح" else "Show only when keyboard is open",
                    subtitle = if (isAr) "تختفي فوراً بمجرد تنزيل الكيبورد (مثل Wispr Flow)" else "Hides immediately when keyboard lowers",
                    checked = appearance.showOnlyOnInput,
                    onCheckedChange = { onUpdate(appearance.copy(showOnlyOnInput = it)) }
                )
                HorizontalDivider(color = SurfaceHairline, thickness = 0.7.dp, modifier = Modifier.padding(vertical = 8.dp))
                SettingToggleRow(
                    label = if (isAr) "تصغير تلقائي في السكون" else "Auto-shrink when idle",
                    subtitle = if (isAr) "يصغّر الفقاعة تلقائياً بعد 5 ثواني من عدم الاستخدام" else "Shrinks bubble after 5 seconds idle",
                    checked = appearance.autoShrinkEnabled,
                    onCheckedChange = { onUpdate(appearance.copy(autoShrinkEnabled = it, shrinkInSearchFields = it)) }
                )
                HorizontalDivider(color = SurfaceHairline, thickness = 0.7.dp, modifier = Modifier.padding(vertical = 10.dp))

                Text(
                    text = if (isAr) "مدة وضع النوم عند السحب للأسفل" else "Sleep duration (drag down)",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OverlayAppearance.ALLOWED_SNOOZE_MINUTES.forEach { mins ->
                        val active = appearance.snoozeMinutes == mins
                        LiquidGlassButton(
                            onClick = { onUpdate(appearance.copy(snoozeMinutes = mins)) },
                            tintedVermilion = active,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            Text(if (isAr) "${mins}د" else "${mins}m", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassSliderRow(
    label: String,
    value: Int,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Int) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, fontSize = 12.5.sp, color = TextSecondary)
            Text("$value%", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
        }
        Spacer(Modifier.height(4.dp))
        LiquidGlassSlider(
            value = value.toFloat().coerceIn(range.start, range.endInclusive),
            onValueChange = { onValueChange(it.roundToInt()) },
            valueRange = range
        )
    }
}

@Composable
private fun SettingsAndModelsScreen(
    isAr: Boolean,
    activeModel: String,
    language: String,
    cleanStyle: Boolean,
    soundCues: Boolean,
    haptics: Boolean,
    hasMic: Boolean,
    hasOverlay: Boolean,
    hasAccessibility: Boolean,
    dlState: DownloadUiState,
    refreshTick: Int,
    lastErrorText: String?,
    onClearError: () -> Unit,
    onRequestMic: () -> Unit,
    onRequestOverlay: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onRequestAccessibility: () -> Unit,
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
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 114.dp)
    ) {
        item {
            Text(
                text = if (isAr) "النماذج المحلية (أوفلاين)" else "Offline speech models",
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextSecondary,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }

        items(ModelManager.catalog) { spec ->
            val downloaded = remember(spec.id, dlState, refreshTick) {
                ModelManager.isDownloaded(context, spec.id)
            }
            val isActive = downloaded && activeModel == spec.id
            ContentCard(contentPadding = PaddingValues(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isAr) spec.nameAr else spec.nameEn,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.5.sp,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${spec.sizeMb} MB",
                        fontSize = 12.sp,
                        color = if (isActive) SawtBrand.Vermilion else TextSecondary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (isAr) spec.descAr else spec.descEn,
                    fontSize = 12.5.sp,
                    color = TextSecondary,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(12.dp))

                if (dlState.activeModelId == spec.id) {
                    LinearProgressIndicator(
                        progress = { dlState.percent / 100f },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                        color = SawtBrand.Vermilion,
                        trackColor = Color(0x28FFFFFF)
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("${dlState.percent}%", fontSize = 12.sp, color = TextPrimary)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isActive) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color(0x22FF421C))
                                    .border(0.8.dp, SawtBrand.Vermilion.copy(alpha = 0.65f), CircleShape)
                                    .padding(horizontal = 13.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = if (isAr) "نشط وجاهز ✓" else "Active ✓",
                                    color = SawtBrand.Vermilion,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        } else if (downloaded) {
                            LiquidGlassButton(
                                onClick = { onActivate(spec.id) },
                                tintedVermilion = true,
                                contentPadding = PaddingValues(horizontal = 15.dp, vertical = 8.dp)
                            ) {
                                Text(if (isAr) "تفعيل" else "Use", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        } else {
                            LiquidGlassButton(
                                onClick = { onDownload(spec.id) },
                                enabled = dlState.activeModelId == null,
                                tintedVermilion = true,
                                contentPadding = PaddingValues(horizontal = 15.dp, vertical = 8.dp)
                            ) {
                                Text(if (isAr) "تحميل" else "Download", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                        if (downloaded) {
                            LiquidGlassButton(
                                onClick = { onDeleteModel(spec.id) },
                                contentPadding = PaddingValues(horizontal = 13.dp, vertical = 8.dp)
                            ) {
                                Text(if (isAr) "حذف" else "Delete", fontSize = 12.sp, color = TextSecondary)
                            }
                        }
                    }
                }
            }
        }

        // Dictation & Sound Preferences
        item {
            ContentCard(contentPadding = PaddingValues(18.dp)) {
                Text(
                    text = if (isAr) "لغة الإملاء" else "Dictation language",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        "auto" to (if (isAr) "تلقائي" else "Auto"),
                        "ar" to "العربية",
                        "en" to "English"
                    ).forEach { (code, lbl) ->
                        val sel = language == code
                        LiquidGlassButton(
                            onClick = { onLanguageChange(code) },
                            tintedVermilion = sel,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            Text(lbl, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                        }
                    }
                }

                HorizontalDivider(color = SurfaceHairline, thickness = 0.7.dp, modifier = Modifier.padding(vertical = 12.dp))

                SettingToggleRow(
                    label = if (isAr) "الأسلوب النظيف" else "Clean dictation",
                    subtitle = if (isAr) "إزالة الحشو والتأتأة تلقائياً" else "Automatically removes filler words",
                    checked = cleanStyle,
                    onCheckedChange = onCleanStyleChange
                )
                HorizontalDivider(color = SurfaceHairline, thickness = 0.7.dp, modifier = Modifier.padding(vertical = 8.dp))
                SettingToggleRow(
                    label = if (isAr) "أصوات التفاعل الاستوديو" else "Studio tactile SFX",
                    subtitle = if (isAr) "أصوات SFX ناعمة من ElevenLabs عند البدء والإنهاء" else "Subtle ElevenLabs studio SFX on start & finish",
                    checked = soundCues,
                    onCheckedChange = onSoundCuesChange
                )
                HorizontalDivider(color = SurfaceHairline, thickness = 0.7.dp, modifier = Modifier.padding(vertical = 8.dp))
                SettingToggleRow(
                    label = if (isAr) "الاهتزاز اللمسي" else "Haptic feedback",
                    subtitle = if (isAr) "اهتزاز خفيف عند اللمس وتثبيت الحواف" else "Light tactile feedback on tap & snap",
                    checked = haptics,
                    onCheckedChange = onHapticsChange
                )
            }
        }

        // Permissions Status Card
        item {
            ContentCard(contentPadding = PaddingValues(18.dp)) {
                Text(
                    text = if (isAr) "الأذونات" else "Permissions",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Spacer(Modifier.height(10.dp))
                SetupItemCompact(
                    title = if (isAr) "المايكروفون" else "Microphone",
                    done = hasMic,
                    actionLabel = if (isAr) "سماح" else "Allow",
                    onClick = onRequestMic
                )
                Spacer(Modifier.height(8.dp))
                SetupItemCompact(
                    title = if (isAr) "الظهور فوق التطبيقات" else "Display over apps",
                    done = hasOverlay,
                    actionLabel = if (isAr) "تفعيل" else "Enable",
                    onClick = onRequestOverlay
                )
                Spacer(Modifier.height(8.dp))
                SetupItemCompact(
                    title = if (isAr) "خدمة إمكانية الوصول" else "Accessibility service",
                    done = hasAccessibility,
                    actionLabel = if (isAr) "فتح" else "Open",
                    onClick = onRequestAccessibility
                )
                if (!hasAccessibility) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (isAr) "فتح معلومات التطبيق للسماح بالإعدادات المقيدة (سامسونج)" else "Open App Info for Samsung restricted settings",
                        fontSize = 12.sp,
                        color = SawtBrand.Vermilion,
                        modifier = Modifier.clickable { onOpenAppInfo() }
                    )
                }
            }
        }

        if (!lastErrorText.isNullOrBlank()) {
            item {
                ContentCard(contentPadding = PaddingValues(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isAr) "سجل التشخيص" else "Diagnostics",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = SawtBrand.Vermilion
                        )
                        Text(
                            text = if (isAr) "مسح" else "Clear",
                            fontSize = 12.sp,
                            color = TextSecondary,
                            modifier = Modifier.clickable { onClearError() }
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = lastErrorText.take(260),
                        fontSize = 11.sp,
                        color = TextSecondary,
                        lineHeight = 15.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    label: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = label,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                color = TextPrimary
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 11.5.sp,
                    color = TextSecondary,
                    lineHeight = 16.sp
                )
            }
        }
        LiquidGlassSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}
