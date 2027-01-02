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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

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

// Calm Content-Layer Surface Tokens (iOS 26 Two-Layer HIG: architectural obsidian matte below, real Liquid Glass above)
private val SurfaceCardBg = Color(0xFF151211)
private val SurfaceCardElevated = Color(0xFF1E1A18)
private val SurfaceHairline = Color(0xFF2B2523)
private val SurfaceErrorBg = Color(0x22FF421C)
private val TextPrimary = Color(0xFFFAF8F6)
private val TextSecondary = Color(0xFFA89E9A)
private val TextTertiary = Color(0xFF766D69)
private val StatusGreen = Color(0xFF34D399)

private enum class BubblePreviewMode { IDLE, RECORDING, THINKING, UNDO }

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
    val dictionary by DictationVault.dictionary.collectAsState()
    val snippets by DictationVault.snippets.collectAsState()

    var activeModel by remember { mutableStateOf(DictationVault.getActiveModel(context)) }
    var activatingModelId by remember { mutableStateOf<String?>(null) }
    var retranscribingId by remember { mutableStateOf<String?>(null) }
    var language by remember { mutableStateOf(DictationVault.getLanguage(context)) }
    var cleanStyle by remember { mutableStateOf(DictationVault.isCleanStyle(context)) }
    var soundCues by remember { mutableStateOf(DictationVault.isSoundCuesEnabled(context)) }
    var haptics by remember { mutableStateOf(DictationVault.isHapticsEnabled(context)) }
    var noiseIsolation by remember { mutableStateOf(DictationVault.isNoiseIsolationEnabled(context)) }
    var callSimulation by remember { mutableStateOf(DictationVault.isCallSimulationEnabled(context)) }
    var noticeEnabled by remember { mutableStateOf(DictationVault.isNoticeEnabled(context)) }
    var noticeTextAr by remember { mutableStateOf(DictationVault.getNoticeTextAr(context)) }
    var noticeTextEn by remember { mutableStateOf(DictationVault.getNoticeTextEn(context)) }
    var noticeLangMode by remember { mutableStateOf(DictationVault.getNoticeLangMode(context)) }
    var noticePosition by remember { mutableStateOf(DictationVault.getNoticePosition(context)) }
    var noticeAppMode by remember { mutableStateOf(DictationVault.getNoticeAppMode(context)) }
    var noticeApps by remember { mutableStateOf(DictationVault.getNoticeApps(context)) }
    var noticeOnCopy by remember { mutableStateOf(DictationVault.isNoticeOnCopy(context)) }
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
    var testAmp by remember { mutableFloatStateOf(0.18f) }
    var testResult by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose { testRecorder.cancelAsync() }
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
                modelRefreshTick++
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

    val todayWords = remember(entries, nowMs) {
        val startOfDay = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        entries.filter { it.timestampMs >= startOfDay }.sumOf { e ->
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

    fun startModelDownload(modelId: String) {
        ModelManager.clearError()
        scope.launch {
            val res = ModelManager.downloadAndLoad(context, modelId)
            if (res.isSuccess) {
                activeModel = modelId
                SoundCuePlayer.playConfirm(context)
                Toast.makeText(
                    context,
                    if (isAr) "تم تحميل وتجهيز النموذج أوفلاين ✓" else "Offline model ready ✓",
                    Toast.LENGTH_SHORT
                ).show()
            }
            modelRefreshTick++
        }
    }

    // Live GPU GraphicsLayer capturing scrolling content ONLY on API 33+ for Layer 2 LiquidGlassTabBar
    val useBackdropLayer = Build.VERSION.SDK_INT >= 33
    val contentLayer = rememberGraphicsLayer()
    val backdrops = remember(contentLayer, useBackdropLayer) {
        if (useBackdropLayer) LiquidGlassBackdrops(contentLayer = contentLayer) else null
    }

    val colorScheme = darkColorScheme(
        primary = SawtBrand.Vermilion,
        secondary = SawtBrand.White,
        background = Color(0xFF0A0908),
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
                // LAYER 1: Clean matte content layer. LocalLiquidGlassBackdrops MUST be null here
                // and ZERO child may ever call GraphicsLayer.record() inside this pass!
                CompositionLocalProvider(LocalLiquidGlassBackdrops provides null) {
                    val layerModifier = if (backdrops != null) {
                        Modifier
                            .fillMaxSize()
                            .drawWithContent {
                                if (size.width >= 2f && size.height >= 2f) {
                                    backdrops.isRecording = true
                                    var recordedOk = false
                                    try {
                                        contentLayer.record {
                                            this@drawWithContent.drawContent()
                                        }
                                        recordedOk = true
                                    } catch (_: Throwable) {
                                        recordedOk = false
                                    } finally {
                                        backdrops.isRecording = false
                                    }
                                    if (recordedOk) {
                                        backdrops.hasRecorded = true
                                        drawLayer(contentLayer)
                                    } else {
                                        drawContent()
                                    }
                                } else {
                                    drawContent()
                                }
                            }
                    } else {
                        Modifier.fillMaxSize()
                    }

                    Box(modifier = layerModifier) {
                        SawtStudioCanvas()

                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                        ) {
                            // Wispr-Flow Minimal Studio Header: Brand + Live Status + Lang + Master Switch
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
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(13.dp))
                                            .border(
                                                width = 1.dp,
                                                brush = Brush.verticalGradient(
                                                    colors = listOf(Color(0x66FFFFFF), Color(0x14FFFFFF))
                                                ),
                                                shape = RoundedCornerShape(13.dp)
                                            )
                                    ) {
                                        SawtMascotAnimated(
                                            modifier = Modifier.fillMaxSize(),
                                            mood = when {
                                                testRecording -> MascotMood.LISTENING
                                                testProcessing -> MascotMood.THINKING
                                                pillRunning && !isSnoozed -> MascotMood.LISTENING
                                                else -> MascotMood.IDLE
                                            },
                                            voiceAmp = if (testRecording) testAmp else if (pillRunning) 0.36f else 0.16f
                                        )
                                    }
                                    Column {
                                        Text(
                                            text = "Sawt Flow",
                                            fontSize = 19.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = TextPrimary,
                                            letterSpacing = (-0.4).sp
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        when {
                                                            isSnoozed -> Color(0xFFF59E0B)
                                                            pillRunning && activeDownloaded -> StatusGreen
                                                            pillRunning -> SawtBrand.Vermilion
                                                            else -> TextTertiary
                                                        }
                                                    )
                                            )
                                            Text(
                                                text = when {
                                                    isSnoozed -> if (isAr) "في وضع النوم" else "Sleeping"
                                                    pillRunning && activeDownloaded -> if (isAr) "جاهز · 100% أوفلاين" else "Ready · 100% Offline"
                                                    pillRunning -> if (isAr) "بانتظار تحميل النموذج" else "Waiting for model"
                                                    else -> if (isAr) "الفقاعة متوقفة" else "Bubble off"
                                                },
                                                fontSize = 11.5.sp,
                                                color = TextSecondary
                                            )
                                        }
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
                                                SoundCuePlayer.playSnapTick(context)
                                            }
                                            .padding(horizontal = 11.dp, vertical = 6.dp)
                                    ) {
                                        Text(
                                            text = if (isAr) "EN" else "عربي",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = TextPrimary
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

                            HorizontalDivider(
                                color = SurfaceHairline.copy(alpha = 0.65f),
                                thickness = 0.7.dp
                            )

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
                                        todayWords = todayWords,
                                        entries = entries,
                                        retranscribingId = retranscribingId,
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
                                        testAmp = testAmp,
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
                                        onDownloadNano = { startModelDownload(activeModel) },
                                        onCancelTestRecord = {
                                            SoundCuePlayer.playCancel(context)
                                            testRecording = false
                                            testRecorder.cancelAsync()
                                        },
                                        onToggleTestRecord = {
                                            if (!hasMic) {
                                                micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                                return@HomeFlowScreen
                                            }
                                            if (!activeDownloaded) {
                                                Toast.makeText(
                                                    context,
                                                    if (isAr) "حمّل النموذج الصوتي أولاً" else "Download the speech model first",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                return@HomeFlowScreen
                                            }
                                            if (testRecording) {
                                                SoundCuePlayer.playConfirm(context)
                                                testRecording = false
                                                testProcessing = true
                                                scope.launch {
                                                    val (pcmFloat, pcmShort) = withContext(Dispatchers.IO) { testRecorder.stop() }
                                                    if (pcmFloat.size < 2000) {
                                                        testProcessing = false
                                                        testResult = if (isAr) "التسجيل قصير جداً — جرّب مرة ثانية" else "Too short — try again"
                                                        return@launch
                                                    }
                                                    val mFile = ModelManager.modelFile(context, activeModel)
                                                    if (mFile != null && SawtNativeEngine.loadedModelId != activeModel) {
                                                        val loadRes = SawtNativeEngine.loadModel(activeModel, mFile.absolutePath)
                                                        if (loadRes.isFailure) {
                                                            testProcessing = false
                                                            testResult = loadRes.exceptionOrNull()?.message ?: "Load failed"
                                                            return@launch
                                                        }
                                                    }
                                                    val t0 = System.currentTimeMillis()
                                                    val res = SawtNativeEngine.transcribe(pcmFloat, language, cleanStyle)
                                                    val elapsedSec = (System.currentTimeMillis() - t0) / 1000.0
                                                    testProcessing = false
                                                    val raw = res.getOrNull()?.trim().orEmpty()
                                                    if (raw.isNotBlank()) {
                                                        val processed = TextPostProcessor.apply(
                                                            rawText = raw,
                                                            cleanStyle = DictationVault.getCleanStyleMode(context),
                                                            dictionary = DictationVault.dictionary.value,
                                                            snippets = DictationVault.snippets.value
                                                        ).ifBlank { raw }
                                                        val wavFile = File(
                                                            DictationVault.recordingsDir(context),
                                                            "test_${System.currentTimeMillis()}.wav"
                                                        )
                                                        withContext(Dispatchers.IO) {
                                                            runCatching { AudioRecorder16k.writeWav16k(wavFile, pcmShort) }
                                                        }
                                                        DictationVault.addEntry(
                                                            context = context,
                                                            text = processed,
                                                            durationSec = pcmFloat.size / 16_000.0,
                                                            elapsedSec = elapsedSec,
                                                            modelId = activeModel,
                                                            audioPath = if (wavFile.isFile) wavFile.absolutePath else null
                                                        )
                                                        SoundCuePlayer.playInserted(context)
                                                        testResult = processed
                                                    } else {
                                                        testResult = res.exceptionOrNull()?.message
                                                            ?: if (isAr) "لم يُسمع كلام واضح — جرّب مرة ثانية" else "No speech detected"
                                                    }
                                                }
                                            } else if (!testProcessing) {
                                                testResult = null
                                                SoundCuePlayer.playStart(context)
                                                testRecording = true
                                                scope.launch {
                                                    val ok = withContext(Dispatchers.IO) {
                                                        testRecorder.start(onLevel = { lvl, _ -> testAmp = lvl }, noiseIsolationEnabled = DictationVault.isNoiseIsolationEnabled(context), context = context)
                                                    }
                                                    if (!ok) {
                                                        testRecording = false
                                                        SoundCuePlayer.playCancel(context)
                                                        Toast.makeText(
                                                            context,
                                                            testRecorder.lastError ?: if (isAr) "تعذر فتح المايكروفون" else "Mic busy",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                }
                                            }
                                        },
                                        onCopy = { txt ->
                                            SawtAccessibilityService.copyToClipboard(context, DictationVault.applyNotice(context, txt, targetPackage = null, isCopy = true))
                                            SoundCuePlayer.playInserted(context)
                                            Toast.makeText(context, if (isAr) "تم النسخ ✓" else "Copied ✓", Toast.LENGTH_SHORT).show()
                                        },
                                        onShare = { txt ->
                                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, DictationVault.applyNotice(context, txt, targetPackage = null, isCopy = true))
                                            }
                                            context.startActivity(Intent.createChooser(sendIntent, null))
                                        },
                                        onRetranscribe = { item ->
                                            if (retranscribingId != null) return@HomeFlowScreen
                                            scope.launch {
                                                retranscribingId = item.id
                                                try {
                                                    val wav = item.audioPath?.let { File(it) }
                                                    if (wav == null || !wav.isFile) return@launch
                                                    val mFile = ModelManager.modelFile(context, activeModel) ?: return@launch
                                                    if (SawtNativeEngine.loadedModelId != activeModel) {
                                                        val loadRes = SawtNativeEngine.loadModel(activeModel, mFile.absolutePath)
                                                        if (loadRes.isFailure) {
                                                            Toast.makeText(
                                                                context,
                                                                loadRes.exceptionOrNull()?.message ?: "Load failed",
                                                                Toast.LENGTH_SHORT
                                                            ).show()
                                                            return@launch
                                                        }
                                                    }
                                                    val pcm = withContext(Dispatchers.IO) {
                                                        AudioRecorder16k.readWav16kAsFloat(wav)
                                                    }
                                                    val t0 = System.currentTimeMillis()
                                                    val res = SawtNativeEngine.transcribe(pcm, language, cleanStyle)
                                                    val raw = res.getOrNull()?.trim().orEmpty()
                                                    if (raw.isNotBlank()) {
                                                        val fresh = TextPostProcessor.apply(
                                                            rawText = raw,
                                                            cleanStyle = DictationVault.getCleanStyleMode(context),
                                                            dictionary = DictationVault.dictionary.value,
                                                            snippets = DictationVault.snippets.value
                                                        ).ifBlank { raw }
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
                                                } finally {
                                                    retranscribingId = null
                                                }
                                            }
                                        },
                                        onDelete = { id -> DictationVault.deleteEntry(context, id) }
                                    )

                                    1 -> BubbleOpticsScreen(
                                        isAr = isAr,
                                        appearance = appearance,
                                        onUpdate = { updated -> DictationVault.setAppearance(context, updated) },
                                        onTestCue = { SoundCuePlayer.playStart(context) },
                                        onReset = {
                                            DictationVault.resetAppearance(context, resetPosition = true)
                                            SoundCuePlayer.playSnapTick(context)
                                        }
                                    )

                                    2 -> SettingsAndModelsScreen(
                                        isAr = isAr,
                                        activeModel = activeModel,
                                        activatingModelId = activatingModelId,
                                        language = language,
                                        cleanStyle = cleanStyle,
                                        soundCues = soundCues,
                                        haptics = haptics,
                                        noiseIsolation = noiseIsolation,
                                        callSimulation = callSimulation,
                                        noticeEnabled = noticeEnabled,
                                        noticeTextAr = noticeTextAr,
                                        noticeTextEn = noticeTextEn,
                                        noticeLangMode = noticeLangMode,
                                        noticePosition = noticePosition,
                                        noticeAppMode = noticeAppMode,
                                        noticeApps = noticeApps,
                                        noticeOnCopy = noticeOnCopy,
                                        hasMic = hasMic,
                                        hasOverlay = hasOverlay,
                                        hasAccessibility = hasAccessibility,
                                        dlState = dlState,
                                        refreshTick = modelRefreshTick,
                                        dictionary = dictionary,
                                        snippets = snippets,
                                        lastErrorText = lastErrorText,
                                        onClearError = {
                                            CrashGuard.clear(context)
                                            lastErrorText = null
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
                                        onDownload = { id -> startModelDownload(id) },
                                        onActivate = { id ->
                                            if (activatingModelId != null) return@SettingsAndModelsScreen
                                            scope.launch {
                                                activatingModelId = id
                                                try {
                                                    val f = ModelManager.modelFile(context, id) ?: return@launch
                                                    val res = SawtNativeEngine.loadModel(id, f.absolutePath)
                                                    if (res.isSuccess) {
                                                        DictationVault.setActiveModel(context, id)
                                                        activeModel = id
                                                        SoundCuePlayer.playConfirm(context)
                                                        Toast.makeText(
                                                            context,
                                                            if (isAr) "تم تفعيل النموذج ✓" else "Model activated ✓",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    } else {
                                                        Toast.makeText(
                                                            context,
                                                            res.exceptionOrNull()?.message ?: "Load failed",
                                                            Toast.LENGTH_LONG
                                                        ).show()
                                                    }
                                                    modelRefreshTick++
                                                } finally {
                                                    activatingModelId = null
                                                }
                                            }
                                        },
                                        onDeleteModel = { id ->
                                            ModelManager.deleteModel(context, id)
                                            modelRefreshTick++
                                        },
                                        onAddDictionary = { spoken, replacement ->
                                            DictationVault.upsertDictionaryEntry(
                                                context,
                                                DictionaryEntry(id = "", spoken = spoken, replacement = replacement)
                                            )
                                            SoundCuePlayer.playSnapTick(context)
                                        },
                                        onDeleteDictionary = { id ->
                                            DictationVault.deleteDictionaryEntry(context, id)
                                        },
                                        onAddSnippet = { trigger, expansion ->
                                            DictationVault.upsertSnippet(
                                                context,
                                                VoiceSnippet(id = "", trigger = trigger, expansion = expansion)
                                            )
                                            SoundCuePlayer.playSnapTick(context)
                                        },
                                        onDeleteSnippet = { id ->
                                            DictationVault.deleteSnippet(context, id)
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
                                        },
                                        onNoiseIsolationChange = { enabled ->
                                            noiseIsolation = enabled
                                            DictationVault.setNoiseIsolationEnabled(context, enabled)
                                        },
                                        onCallSimulationChange = { enabled ->
                                            callSimulation = enabled
                                            DictationVault.setCallSimulationEnabled(context, enabled)
                                            if (enabled) SawtCallSimulation.ensureAccount(context)
                                        },
                                        onNoticeEnabledChange = { enabled ->
                                            noticeEnabled = enabled
                                            DictationVault.setNoticeEnabled(context, enabled)
                                        },
                                        onNoticeTextChange = { lang, txt ->
                                            if (lang == "en") noticeTextEn = txt else noticeTextAr = txt
                                            DictationVault.setNoticeTextForLang(context, lang, txt)
                                        },
                                        onNoticeLangModeChange = { mode ->
                                            noticeLangMode = mode
                                            DictationVault.setNoticeLangMode(context, mode)
                                        },
                                        onNoticeReset = { lang ->
                                            val def = DictationVault.resetNoticeTextForLang(context, lang)
                                            if (lang == "en") noticeTextEn = def else noticeTextAr = def
                                        },
                                        onNoticePositionChange = { pos ->
                                            noticePosition = pos
                                            DictationVault.setNoticePosition(context, pos)
                                        },
                                        onNoticeAppModeChange = { mode ->
                                            noticeAppMode = mode
                                            DictationVault.setNoticeAppMode(context, mode)
                                        },
                                        onNoticeAppToggle = { pkg, selected ->
                                            noticeApps = if (selected) noticeApps + pkg else noticeApps - pkg
                                            DictationVault.setNoticeAppSelected(context, pkg, selected)
                                        },
                                        onNoticeOnCopyChange = { enabled ->
                                            noticeOnCopy = enabled
                                            DictationVault.setNoticeOnCopy(context, enabled)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // LAYER 2: Floating Real AGSL Liquid Glass Bottom Dock (strictly outside Layer 1!)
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

/** Machined architectural obsidian card with top-lit specular hairline border (zero neon clutter). */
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
            .border(
                width = 0.85.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0x22FFFFFF), Color(0x0AFFFFFF))
                ),
                shape = RoundedCornerShape(22.dp)
            )
            .padding(contentPadding),
        content = content
    )
}

@Composable
private fun InlineErrorBanner(
    message: String,
    isAr: Boolean,
    onRetry: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SurfaceErrorBg)
            .border(0.8.dp, SawtBrand.Vermilion.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = SawtBrand.Vermilion,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = message,
            fontSize = 12.sp,
            color = TextPrimary,
            lineHeight = 16.sp,
            modifier = Modifier.weight(1f)
        )
        if (onRetry != null) {
            LiquidGlassButton(
                onClick = onRetry,
                tintedVermilion = true,
                contentPadding = PaddingValues(horizontal = 11.dp, vertical = 6.dp)
            ) {
                Text(
                    text = if (isAr) "إعادة" else "Retry",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }
    }
}

/** Animated 9-bar monochrome Wispr-Flow acoustic waveform composable (used in Voice Test & Preview). */
@Composable
private fun WisprNineBarWaveform(
    modifier: Modifier = Modifier,
    amplitude: Float,
    thinkingMode: Boolean = false,
    barColor: Color = Color.White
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

    Canvas(modifier = modifier) {
        val barCount = 9
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val barW = (w / 19f).coerceIn(2.2.dp.toPx(), 3.6.dp.toPx())
        val gap = (w - barW * barCount) / (barCount - 1).coerceAtLeast(1)
        val minH = barW * 1.15f
        val maxH = h * 0.92f
        val centerIdx = (barCount - 1) / 2f

        for (i in 0 until barCount) {
            val distFromCenter = abs(i - centerIdx) / centerIdx
            val envelope = 1f - distFromCenter * 0.56f
            val hFrac = if (thinkingMode) {
                val wave = (sin(timeSec * 5.8f - i * 0.65f) * 0.5f + 0.5f)
                0.20f + wave * 0.48f * envelope
            } else {
                val amp = amplitude.coerceIn(0.14f, 1f)
                val pulse = 0.55f + 0.45f * sin(timeSec * 10.5f + i * 0.92f)
                (0.16f + amp * pulse * envelope * 0.84f).coerceIn(0.16f, 1f)
            }
            val barH = (minH + (maxH - minH) * hFrac).coerceIn(minH, maxH)
            val x = i * (barW + gap)
            val top = (h - barH) * 0.5f
            drawRoundRect(
                color = barColor.copy(alpha = if (thinkingMode) 0.85f else 0.96f),
                topLeft = Offset(x, top),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

@Composable
private fun HomeFlowScreen(
    isAr: Boolean,
    totalWords: Int,
    todayWords: Int,
    entries: List<AndroidDictationEntry>,
    retranscribingId: String?,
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
    testAmp: Float,
    testResult: String?,
    onSnoozeNow: () -> Unit,
    onWakeNow: () -> Unit,
    onRequestMic: () -> Unit,
    onRequestOverlay: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onDownloadNano: () -> Unit,
    onCancelTestRecord: () -> Unit,
    onToggleTestRecord: () -> Unit,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onRetranscribe: (AndroidDictationEntry) -> Unit,
    onDelete: (String) -> Unit
) {
    val completedSteps = listOf(modelReady, hasMic, hasOverlay, hasAccessibility).count { it }
    val needsSetup = completedSteps < 4
    val timeFmt = remember { SimpleDateFormat("h:mm a", Locale.US) }
    var searchQuery by remember { mutableStateOf("") }

    val filteredEntries = remember(entries, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) entries else entries.filter { it.text.contains(q, ignoreCase = true) }
    }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 116.dp)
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
                                text = if (isAr) "وضع النوم نشط ($clock)" else "Bubble sleeping ($clock)",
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

        // Compact Guided Setup Checklist (auto-hides once all 4 requirements are ready!)
        if (needsSetup) {
            item {
                ContentCard(contentPadding = PaddingValues(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isAr) "إكمال التفعيل السريع" else "Quick setup",
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(SurfaceCardElevated)
                                .border(0.8.dp, SurfaceHairline, CircleShape)
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "$completedSteps / 4",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = SawtBrand.Vermilion
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { completedSteps / 4f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape),
                        color = SawtBrand.Vermilion,
                        trackColor = Color(0x22FFFFFF)
                    )
                    Spacer(Modifier.height(14.dp))

                    if (!modelReady) {
                        val isDownloading = dlState.activeModelId != null
                        SetupItemCompact(
                            title = if (isAr) "نموذج الصوت الأوفلاين (335 MB)" else "Offline speech model (335 MB)",
                            done = false,
                            actionLabel = if (isDownloading) "${dlState.percent}%" else (if (isAr) "تحميل" else "Download"),
                            enabled = !isDownloading,
                            onClick = onDownloadNano
                        )
                        if (isDownloading) {
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { dlState.percent / 100f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(CircleShape),
                                color = SawtBrand.Vermilion,
                                trackColor = Color(0x28FFFFFF)
                            )
                            Spacer(Modifier.height(5.dp))
                            val stageLabel = when (dlState.stage) {
                                DownloadStage.LOADING -> if (isAr) "جاري تجهيز المحرك المحلي..." else "Initializing offline engine..."
                                else -> if (isAr) {
                                    "جاري التحميل: ${dlState.downloadedMb} / ${dlState.totalMb} MB (${dlState.percent}%)"
                                } else {
                                    "Downloading: ${dlState.downloadedMb} / ${dlState.totalMb} MB (${dlState.percent}%)"
                                }
                            }
                            Text(text = stageLabel, fontSize = 11.5.sp, color = TextSecondary)
                        }
                        if (!dlState.error.isNullOrBlank()) {
                            Spacer(Modifier.height(8.dp))
                            InlineErrorBanner(
                                message = dlState.error,
                                isAr = isAr,
                                onRetry = onDownloadNano
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                    }

                    if (!hasMic) {
                        SetupItemCompact(
                            title = if (isAr) "إذن المايكروفون" else "Microphone permission",
                            done = false,
                            actionLabel = if (isAr) "سماح" else "Allow",
                            onClick = onRequestMic
                        )
                        Spacer(Modifier.height(10.dp))
                    }

                    if (!hasOverlay) {
                        SetupItemCompact(
                            title = if (isAr) "الظهور فوق التطبيقات" else "Display over apps",
                            done = false,
                            actionLabel = if (isAr) "تفعيل" else "Enable",
                            onClick = onRequestOverlay
                        )
                        Spacer(Modifier.height(10.dp))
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
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LiquidGlassButton(
                                onClick = onOpenAppInfo,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    if (isAr) "أ. معلومات التطبيق" else "A. App Info",
                                    fontSize = 12.sp,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            LiquidGlassButton(
                                onClick = onRequestAccessibility,
                                tintedVermilion = true,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    if (isAr) "ب. تفعيل الوصول" else "B. Accessibility",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // Wispr-Flow Editorial Metrics & Live Acoustic Voice Test Card
        item {
            ContentCard(contentPadding = PaddingValues(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column {
                        Text(
                            text = if (isAr) "إجمالي الكلمات" else "Total words",
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "$totalWords",
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary,
                            letterSpacing = (-1.2).sp
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricMiniPill(
                            label = if (isAr) "اليوم" else "Today",
                            value = "$todayWords"
                        )
                        MetricMiniPill(
                            label = if (isAr) "الإملاءات" else "Clips",
                            value = "${entries.size}"
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
                HorizontalDivider(color = SurfaceHairline.copy(alpha = 0.7f), thickness = 0.7.dp)
                Spacer(Modifier.height(16.dp))

                if (testRecording) {
                    // Wispr-Flow inline 3-piece live recording bar: ( × ) [ ||||||||| ] ( ✓ )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LiquidGlassButton(
                            onClick = onCancelTestRecord,
                            tintedDark = true,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(18.dp))
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .clip(CircleShape)
                                .background(SurfaceCardElevated)
                                .border(0.85.dp, SurfaceHairline, CircleShape)
                                .padding(horizontal = 18.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            WisprNineBarWaveform(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(22.dp),
                                amplitude = testAmp
                            )
                        }
                        LiquidGlassButton(
                            onClick = onToggleTestRecord,
                            tintedVermilion = true,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (modelReady && hasMic) {
                            LiquidGlassButton(
                                onClick = onToggleTestRecord,
                                tintedVermilion = true,
                                enabled = !testProcessing,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 11.dp)
                            ) {
                                if (testProcessing) {
                                    WisprNineBarWaveform(
                                        modifier = Modifier
                                            .width(46.dp)
                                            .height(16.dp),
                                        amplitude = 0.4f,
                                        thinkingMode = true
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = if (isAr) "جاري التفريغ..." else "Transcribing...",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                } else {
                                    Icon(Icons.Rounded.Mic, null, tint = Color.White, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(7.dp))
                                    Text(
                                        text = if (isAr) "تجربة الإملاء الصوتي" else "Test offline dictation",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        if (pillRunning && !isSnoozed) {
                            LiquidGlassButton(
                                onClick = onSnoozeNow,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp)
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
                }

                AnimatedVisibility(visible = !testResult.isNullOrBlank(), enter = fadeIn(), exit = fadeOut()) {
                    testResult?.let { resultText ->
                        Column {
                            Spacer(Modifier.height(12.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(SurfaceCardElevated)
                                    .border(0.8.dp, SurfaceHairline, RoundedCornerShape(14.dp))
                                    .clickable { onCopy(resultText) }
                                    .padding(horizontal = 13.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = resultText,
                                    color = TextPrimary,
                                    fontSize = 14.sp,
                                    lineHeight = 21.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    Icons.Rounded.ContentCopy,
                                    contentDescription = null,
                                    tint = TextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Section Header + Live Search Filter (when 3+ dictations exist)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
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
                            text = "${filteredEntries.size}",
                            fontSize = 12.sp,
                            color = TextTertiary
                        )
                    }
                }

                if (entries.size >= 3) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(SurfaceCardBg)
                            .border(0.8.dp, SurfaceHairline, RoundedCornerShape(16.dp))
                            .padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.Search, null, tint = TextTertiary, modifier = Modifier.size(18.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = if (isAr) "بحث في السجل..." else "Search dictations...",
                                    fontSize = 13.5.sp,
                                    color = TextTertiary
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = TextPrimary, fontSize = 13.5.sp),
                                cursorBrush = SolidColor(SawtBrand.Vermilion),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier
                                    .size(17.dp)
                                    .clickable { searchQuery = "" }
                            )
                        }
                    }
                }
            }
        }

        if (filteredEntries.isEmpty()) {
            item {
                ContentCard(contentPadding = PaddingValues(20.dp)) {
                    Text(
                        text = if (entries.isEmpty()) {
                            if (isAr) "افتح أي تطبيق واضغط الفقاعة للتحدث" else "Open any app and tap the bubble to speak"
                        } else {
                            if (isAr) "لا توجد نتائج مطابقة للبحث" else "No matching dictations"
                        },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextPrimary
                    )
                    if (entries.isEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (isAr)
                                "كل جملة تتكلمها تُحفظ هنا محلياً مع الصوت — يمديك تنسخها، تشاركها، أو تعيد تفريغها بأي وقت."
                            else
                                "Every dictation is saved locally with its audio clip so nothing is ever lost.",
                            fontSize = 12.5.sp,
                            color = TextSecondary,
                            lineHeight = 19.sp
                        )
                    }
                }
            }
        } else {
            items(filteredEntries, key = { it.id }) { item ->
                val isRetranscribing = retranscribingId == item.id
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val stamp = remember(item.timestampMs) {
                                if (item.timestampMs > 0L) timeFmt.format(Date(item.timestampMs)) else ""
                            }
                            if (stamp.isNotEmpty()) {
                                Text(text = stamp, fontSize = 11.5.sp, color = TextTertiary)
                            }
                            if (item.durationSec > 0.1) {
                                val durText = String.format(Locale.US, "%.1fs", item.durationSec)
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(SurfaceCardElevated)
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                ) {
                                    Text(text = durText, fontSize = 10.5.sp, color = TextSecondary)
                                }
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { onCopy(item.text) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Rounded.ContentCopy, null, tint = TextSecondary, modifier = Modifier.size(16.dp))
                            }
                            IconButton(
                                onClick = { onShare(item.text) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Rounded.Share, null, tint = TextSecondary, modifier = Modifier.size(16.dp))
                            }
                            if (item.audioPath != null) {
                                IconButton(
                                    onClick = { onRetranscribe(item) },
                                    enabled = retranscribingId == null,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    if (isRetranscribing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(15.dp),
                                            strokeWidth = 2.dp,
                                            color = SawtBrand.Vermilion
                                        )
                                    } else {
                                        Icon(Icons.Rounded.Refresh, null, tint = SawtBrand.Vermilion, modifier = Modifier.size(17.dp))
                                    }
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
private fun MetricMiniPill(label: String, value: String) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(SurfaceCardElevated)
            .border(0.8.dp, SurfaceHairline, RoundedCornerShape(14.dp))
            .padding(horizontal = 13.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = value, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
        Text(text = label, fontSize = 10.5.sp, color = TextTertiary)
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
            Icon(Icons.Rounded.CheckCircle, null, tint = StatusGreen, modifier = Modifier.size(20.dp))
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
 * Shared realistic Arabic/English chat backdrop rendered behind the Live Liquid Glass Preview.
 * Also reused inside the clipped GPU RenderEffect lens so real 7-band AGSL refraction bends the
 * live chat text underneath with ZERO nested GraphicsLayer.record() calls!
 */
@Composable
private fun PreviewChatScene(isAr: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF1F1B1A), Color(0xFF2D1B16), Color(0xFF181D24))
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
                    .clip(RoundedCornerShape(13.dp))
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
                    .clip(RoundedCornerShape(13.dp))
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
                    .border(0.7.dp, Color(0x22FFFFFF), CircleShape)
                    .padding(horizontal = 13.dp, vertical = 7.dp),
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
}

/**
 * Crash-Free Real GPU Liquid Glass Preview Lens:
 * Applies cached Android 13+ AGSL 7-band spherical refraction + Gaussian blur directly onto an
 * aligned copy of [PreviewChatScene] clipped to the pill shape — ZERO nested `GraphicsLayer.record`!
 */
@Composable
private fun DirectRefractiveGlassChip(
    width: Dp,
    height: Dp,
    cornerRadius: Dp,
    appearance: OverlayAppearance,
    stageSize: IntSize,
    isAr: Boolean,
    tintOverride: Color? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val density = LocalDensity.current
    val lensShader = rememberLiquidGlassLensShader()
    val shape = RoundedCornerShape(cornerRadius)

    val wPx = with(density) { width.toPx() }
    val hPx = with(density) { height.toPx() }
    val cornerPx = with(density) { cornerRadius.toPx() }
    val blurPx = with(density) { (appearance.blurRadiusPx() / 4.2f).coerceIn(0f, 15f).dp.toPx() }
    val refractHPx = with(density) { (8f + appearance.refractionNormalized() * 11f).dp.toPx() }
    val refractAmtPx = with(density) { (appearance.refractionStrengthDp() * 1.0f).dp.toPx() }
    val dispersion = appearance.refractionNormalized() * 1.15f

    val renderFx = remember(lensShader, wPx, hPx, cornerPx, blurPx, refractHPx, refractAmtPx, dispersion) {
        buildCachedLiquidGlassRenderEffect(
            cachedLensShader = lensShader,
            widthPx = wPx,
            heightPx = hPx,
            cornerRadiusPx = cornerPx,
            blurRadiusPx = blurPx,
            refractionHeightPx = refractHPx,
            refractionAmountPx = refractAmtPx,
            dispersionFactor = dispersion,
            saturationBoost = 1.24f
        )
    }

    val glassTint = tintOverride ?: when (appearance.glassStyle) {
        GlassStyle.CLEAR_LIGHT -> Color.White.copy(alpha = (appearance.opacityAlpha() * 0.36f).coerceIn(0.10f, 0.70f))
        GlassStyle.OBSIDIAN_DARK -> Color(0xFF120F0E).copy(alpha = (appearance.opacityAlpha() * 0.80f).coerceIn(0.22f, 0.90f))
        GlassStyle.VERMILION_TINT -> SawtBrand.Vermilion.copy(alpha = (appearance.opacityAlpha() * 0.84f).coerceIn(0.26f, 0.92f))
        GlassStyle.AUTO -> Color(0xFF181413).copy(alpha = (appearance.opacityAlpha() * 0.56f).coerceIn(0.16f, 0.82f))
    }

    Box(
        modifier = Modifier
            .size(width = width, height = height)
            .clip(shape),
        contentAlignment = Alignment.Center
    ) {
        // Real GPU-refracted & blurred backdrop copy aligned identically behind this centered chip!
        if (renderFx != null && stageSize.width > 0 && stageSize.height > 0) {
            val stageW = with(density) { stageSize.width.toDp() }
            val stageH = with(density) { stageSize.height.toDp() }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        clip = true
                        this.shape = shape
                        renderEffect = renderFx
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(modifier = Modifier.requiredSize(stageW, stageH)) {
                    PreviewChatScene(isAr = isAr)
                }
            }
        }

        // Optical tint + dome sheen + specular Fresnel bevel rim
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            glassTint.copy(alpha = (glassTint.alpha + 0.08f).coerceAtMost(0.94f)),
                            glassTint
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
                            0.0f to Color.White.copy(alpha = 0.22f),
                            0.44f to Color.White.copy(alpha = 0.03f),
                            1.0f to Color.Transparent
                        )
                    )
                )
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.72f),
                            Color.White.copy(alpha = 0.14f),
                            Color.White.copy(alpha = 0.36f)
                        )
                    ),
                    shape = shape
                )
        )

        content()
    }
}

/**
 * Tab 1: Dedicated Bubble & Real Liquid Glass Optics Studio.
 * Interactive 4-state live GPU refractive preview (Idle / Recording / Thinking / Undo) + SFX audition!
 */
@Composable
private fun BubbleOpticsScreen(
    isAr: Boolean,
    appearance: OverlayAppearance,
    onUpdate: (OverlayAppearance) -> Unit,
    onTestCue: () -> Unit,
    onReset: () -> Unit
) {
    var previewMode by remember { mutableStateOf(BubblePreviewMode.IDLE) }
    var stageSize by remember { mutableStateOf(IntSize.Zero) }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 116.dp)
    ) {
        // Live Interactive Multi-State Refractive Preview Stage
        item {
            ContentCard(contentPadding = PaddingValues(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isAr) "معاينة الزجاج السائل الحقيقية" else "Live Liquid Glass Studio",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Text(
                            text = if (isAr) "التعديلات تتطبق فوراً على الفقاعة العائمة" else "Updates your floating bubble live",
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.VolumeUp,
                            contentDescription = if (isAr) "اختبار الصوت" else "Test SFX",
                            tint = TextSecondary,
                            modifier = Modifier
                                .size(20.dp)
                                .clickable { onTestCue() }
                        )
                        Text(
                            text = if (isAr) "إعادة ضبط" else "Reset",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SawtBrand.Vermilion,
                            modifier = Modifier.clickable { onReset() }
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Realistic Chat Stage with Zero-Recursion GPU Refracted Floating Preview
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .border(0.85.dp, SurfaceHairline, RoundedCornerShape(18.dp))
                        .onSizeChanged { stageSize = it },
                    contentAlignment = Alignment.Center
                ) {
                    PreviewChatScene(isAr = isAr)

                    when (previewMode) {
                        BubblePreviewMode.IDLE -> {
                            val sz = (appearance.bubbleSizeDp + 10).dp
                            DirectRefractiveGlassChip(
                                width = sz,
                                height = sz,
                                cornerRadius = (appearance.bubbleCornerRadiusDp() + 3f).dp,
                                appearance = appearance,
                                stageSize = stageSize,
                                isAr = isAr
                            ) {
                                SawtMascotAnimated(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(6.dp),
                                    mood = MascotMood.IDLE,
                                    drawBackground = appearance.drawVermilionMascotBg(),
                                    backgroundColor = SawtBrand.Vermilion
                                )
                            }
                        }

                        BubblePreviewMode.RECORDING -> {
                            // Exact Wispr-Flow 3-piece HUD: ( × ) [ ||||||||| ] ( ✓ )
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    DirectRefractiveGlassChip(
                                        width = 40.dp,
                                        height = 40.dp,
                                        cornerRadius = 20.dp,
                                        appearance = appearance,
                                        stageSize = stageSize,
                                        isAr = isAr
                                    ) {
                                        Icon(Icons.Rounded.Close, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    }
                                    DirectRefractiveGlassChip(
                                        width = 92.dp,
                                        height = 40.dp,
                                        cornerRadius = 20.dp,
                                        appearance = appearance,
                                        stageSize = stageSize,
                                        isAr = isAr
                                    ) {
                                        WisprNineBarWaveform(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(22.dp)
                                                .padding(horizontal = 12.dp),
                                            amplitude = 0.72f
                                        )
                                    }
                                    DirectRefractiveGlassChip(
                                        width = 40.dp,
                                        height = 40.dp,
                                        cornerRadius = 20.dp,
                                        appearance = appearance,
                                        stageSize = stageSize,
                                        isAr = isAr,
                                        tintOverride = SawtBrand.Vermilion.copy(alpha = 0.88f)
                                    ) {
                                        Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }

                        BubblePreviewMode.THINKING -> {
                            DirectRefractiveGlassChip(
                                width = 94.dp,
                                height = 40.dp,
                                cornerRadius = 20.dp,
                                appearance = appearance,
                                stageSize = stageSize,
                                isAr = isAr
                            ) {
                                WisprNineBarWaveform(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(20.dp)
                                        .padding(horizontal = 14.dp),
                                    amplitude = 0.5f,
                                    thinkingMode = true
                                )
                            }
                        }

                        BubblePreviewMode.UNDO -> {
                            DirectRefractiveGlassChip(
                                width = 112.dp,
                                height = 38.dp,
                                cornerRadius = 19.dp,
                                appearance = appearance,
                                stageSize = stageSize,
                                isAr = isAr
                            ) {
                                Text(
                                    text = if (isAr) "↩ تراجع" else "↩ Undo",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Interactive Preview Mode Pills
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    val modes = listOf(
                        BubblePreviewMode.IDLE to (if (isAr) "سكون" else "Idle"),
                        BubblePreviewMode.RECORDING to (if (isAr) "تسجيل" else "Speak"),
                        BubblePreviewMode.THINKING to (if (isAr) "تفريغ" else "Think"),
                        BubblePreviewMode.UNDO to (if (isAr) "تراجع" else "Undo")
                    )
                    modes.forEach { (m, label) ->
                        val active = previewMode == m
                        LiquidGlassButton(
                            onClick = { previewMode = m },
                            tintedVermilion = active,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(vertical = 7.dp)
                        ) {
                            Text(
                                text = label,
                                fontSize = 11.5.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) Color.White else TextSecondary,
                                maxLines = 1
                            )
                        }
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
                    text = if (isAr) "نمط الزجاج" else "Glass material",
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

        // Optical Sliders (Cached-Shader Liquid Glass Sliders)
        item {
            ContentCard(contentPadding = PaddingValues(18.dp)) {
                Text(
                    text = if (isAr) "خصائص الزجاج السائل" else "Optical tuning",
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
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
    ) {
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
    activatingModelId: String?,
    language: String,
    cleanStyle: Boolean,
    soundCues: Boolean,
    haptics: Boolean,
    noiseIsolation: Boolean,
    callSimulation: Boolean,
    noticeEnabled: Boolean,
    noticeTextAr: String,
    noticeTextEn: String,
    noticeLangMode: String,
    noticePosition: String,
    noticeAppMode: String,
    noticeApps: Set<String>,
    noticeOnCopy: Boolean,
    hasMic: Boolean,
    hasOverlay: Boolean,
    hasAccessibility: Boolean,
    dlState: DownloadUiState,
    refreshTick: Int,
    dictionary: List<DictionaryEntry>,
    snippets: List<VoiceSnippet>,
    lastErrorText: String?,
    onClearError: () -> Unit,
    onRequestMic: () -> Unit,
    onRequestOverlay: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onDownload: (String) -> Unit,
    onActivate: (String) -> Unit,
    onDeleteModel: (String) -> Unit,
    onAddDictionary: (String, String) -> Unit,
    onDeleteDictionary: (String) -> Unit,
    onAddSnippet: (String, String) -> Unit,
    onDeleteSnippet: (String) -> Unit,
    onLanguageChange: (String) -> Unit,
    onCleanStyleChange: (Boolean) -> Unit,
    onSoundCuesChange: (Boolean) -> Unit,
    onHapticsChange: (Boolean) -> Unit,
    onNoiseIsolationChange: (Boolean) -> Unit,
    onCallSimulationChange: (Boolean) -> Unit,
    onNoticeEnabledChange: (Boolean) -> Unit,
    onNoticeTextChange: (String, String) -> Unit,
    onNoticeLangModeChange: (String) -> Unit,
    onNoticeReset: (String) -> Unit,
    onNoticePositionChange: (String) -> Unit,
    onNoticeAppModeChange: (String) -> Unit,
    onNoticeAppToggle: (String, Boolean) -> Unit,
    onNoticeOnCopyChange: (Boolean) -> Unit
) {
    val context = LocalContext.current
    var vocabTab by remember { mutableIntStateOf(0) } // 0 = Dictionary, 1 = Snippets
    var inputFrom by remember { mutableStateOf("") }
    var inputTo by remember { mutableStateOf("") }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 116.dp)
    ) {
        item {
            Text(
                text = if (isAr) "النماذج المحلية (أوفلاين 100%)" else "Offline speech models",
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextSecondary,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }

        if (!dlState.error.isNullOrBlank()) {
            item {
                InlineErrorBanner(
                    message = dlState.error,
                    isAr = isAr,
                    onRetry = { onDownload(activeModel) }
                )
            }
        }

        items(ModelManager.catalog) { spec ->
            val downloaded = remember(spec.id, dlState, refreshTick) {
                ModelManager.isDownloaded(context, spec.id)
            }
            val isActive = downloaded && activeModel == spec.id
            val isActivating = activatingModelId == spec.id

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
                    Spacer(Modifier.width(8.dp))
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = SawtBrand.Vermilion,
                        trackColor = Color(0x28FFFFFF)
                    )
                    Spacer(Modifier.height(6.dp))
                    val detail = when (dlState.stage) {
                        DownloadStage.LOADING -> if (isAr) "جاري تشغيل النموذج..." else "Loading into engine..."
                        else -> "${dlState.downloadedMb} / ${dlState.totalMb} MB · ${dlState.percent}%"
                    }
                    Text(detail, fontSize = 12.sp, color = TextPrimary)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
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
                                enabled = activatingModelId == null,
                                tintedVermilion = true,
                                contentPadding = PaddingValues(horizontal = 15.dp, vertical = 8.dp)
                            ) {
                                if (isActivating) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(
                                    text = if (isActivating) (if (isAr) "جاري التفعيل..." else "Loading...") else (if (isAr) "تفعيل" else "Use"),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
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
                                enabled = activatingModelId == null,
                                contentPadding = PaddingValues(horizontal = 13.dp, vertical = 8.dp)
                            ) {
                                Text(if (isAr) "حذف" else "Delete", fontSize = 12.sp, color = TextSecondary)
                            }
                        }
                    }
                }
            }
        }

        // Personal Dictionary & Voice Snippets (Offline Post-Processing Vocabulary)
        item {
            ContentCard(contentPadding = PaddingValues(18.dp)) {
                Text(
                    text = if (isAr) "القاموس والاختصارات الصوتية" else "Dictionary & Voice Snippets",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (isAr)
                        "صحّح الكلمات تلقائياً أو أضف اختصاراً صوتياً (مثلاً: «إيميلي» ← بريدك)"
                    else
                        "Auto-correct names or expand spoken triggers offline",
                    fontSize = 12.sp,
                    color = TextSecondary,
                    lineHeight = 17.sp
                )
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LiquidGlassButton(
                        onClick = {
                            vocabTab = 0
                            inputFrom = ""
                            inputTo = ""
                        },
                        tintedVermilion = vocabTab == 0,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 8.dp)
                    ) {
                        Text(
                            text = if (isAr) "القاموس (${dictionary.size})" else "Dictionary (${dictionary.size})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                    LiquidGlassButton(
                        onClick = {
                            vocabTab = 1
                            inputFrom = ""
                            inputTo = ""
                        },
                        tintedVermilion = vocabTab == 1,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 8.dp)
                    ) {
                        Text(
                            text = if (isAr) "الاختصارات (${snippets.size})" else "Snippets (${snippets.size})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Compact 2-field add form
                CompactDarkInput(
                    value = inputFrom,
                    onValueChange = { inputFrom = it },
                    placeholder = if (vocabTab == 0) {
                        if (isAr) "الكلمة المنطوقة (مثلاً: صوت فلو)" else "Spoken word (e.g. sawt flow)"
                    } else {
                        if (isAr) "عبارة التفعيل (مثلاً: إيميلي)" else "Spoken trigger (e.g. my email)"
                    }
                )
                Spacer(Modifier.height(8.dp))
                CompactDarkInput(
                    value = inputTo,
                    onValueChange = { inputTo = it },
                    placeholder = if (vocabTab == 0) {
                        if (isAr) "الكتابة الصحيحة (مثلاً: Sawt Flow)" else "Replacement (e.g. Sawt Flow)"
                    } else {
                        if (isAr) "النص الكامل (مثلاً: name@domain.com)" else "Expanded text (e.g. name@domain.com)"
                    }
                )
                Spacer(Modifier.height(10.dp))
                LiquidGlassButton(
                    onClick = {
                        val a = inputFrom.trim()
                        val b = inputTo.trim()
                        if (a.isNotEmpty() && b.isNotEmpty()) {
                            if (vocabTab == 0) onAddDictionary(a, b) else onAddSnippet(a, b)
                            inputFrom = ""
                            inputTo = ""
                        }
                    },
                    enabled = inputFrom.isNotBlank() && inputTo.isNotBlank(),
                    tintedVermilion = true,
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 9.dp)
                ) {
                    Icon(Icons.Rounded.Add, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (vocabTab == 0) {
                            if (isAr) "إضافة للقاموس" else "Add to dictionary"
                        } else {
                            if (isAr) "إضافة اختصار" else "Add voice snippet"
                        },
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }

                if (vocabTab == 0 && dictionary.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    dictionary.forEach { entry ->
                        VocabRuleRow(
                            from = entry.spoken,
                            to = entry.replacement,
                            onDelete = { onDeleteDictionary(entry.id) }
                        )
                    }
                } else if (vocabTab == 1 && snippets.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    snippets.forEach { snip ->
                        VocabRuleRow(
                            from = snip.trigger,
                            to = snip.expansion,
                            onDelete = { onDeleteSnippet(snip.id) }
                        )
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
                    subtitle = if (isAr) "أصوات ناعمة عند بدء وإنهاء الإملاء" else "Subtle tactile cues on start & finish",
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

        // Ahmad features: noise isolation + fixed notice text
        item {
            ContentCard(contentPadding = PaddingValues(18.dp)) {
                Text(
                    text = if (isAr) "عزل الضوضاء والتنبيه الثابت" else "Noise isolation & fixed notice",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Spacer(Modifier.height(6.dp))
                SettingToggleRow(
                    label = if (isAr) "عزل الضوضاء" else "Noise isolation",
                    subtitle = if (isAr) "تسجيل بأسلوب المكالمة + تنضيف صوت داخل التطبيق قبل التفريغ" else "Call-style capture + in-app denoising before transcription",
                    checked = noiseIsolation,
                    onCheckedChange = onNoiseIsolationChange
                )
                if (noiseIsolation) {
                    Spacer(Modifier.height(6.dp))
                    SettingToggleRow(
                        label = if (isAr) "محاكاة مكالمة أثناء الإملاء" else "Simulate call while dictating",
                        subtitle = if (isAr) "مكالمة إنترنت وهمية عبر نظام الهاتف حتى يظهر خيار Mic mode وVoice Focus تبع سامسونج وقت التسجيل" else "Self-managed VoIP call via Telecom so Samsung Mic mode / Voice Focus may appear while recording",
                        checked = callSimulation,
                        onCheckedChange = onCallSimulationChange
                    )
                    val accountEnabled = remember(callSimulation) {
                        SawtCallSimulation.isAccountEnabled(context)
                    }
                    if (callSimulation && accountEnabled == false) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (isAr) "حساب مكالمات Sawt Flow غير مفعّل بالنظام. فعّله من إعدادات الهاتف ← التطبيقات الافتراضية ← حسابات المكالمات، وبعدها جرّب الإملاء واسحب الشاشة من فوق مرتين وشوف خيار Mic mode."
                            else "Sawt Flow calling account is not enabled. Enable it in system settings (Default apps / Calling accounts), then dictate and swipe down twice to look for Mic mode.",
                            fontSize = 11.5.sp,
                            color = TextSecondary,
                            lineHeight = 16.sp
                        )
                        Spacer(Modifier.height(6.dp))
                        LiquidGlassButton(
                            onClick = {
                                try {
                                    context.startActivity(
                                        Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                } catch (_: Throwable) {
                                    try {
                                        context.startActivity(
                                            Intent(android.provider.Settings.ACTION_SETTINGS)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    } catch (_: Throwable) {}
                                }
                            },
                            tintedVermilion = false,
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            Text(
                                if (isAr) "فتح إعدادات الهاتف" else "Open system settings",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                }
                HorizontalDivider(color = SurfaceHairline, thickness = 0.7.dp, modifier = Modifier.padding(vertical = 8.dp))
                SettingToggleRow(
                    label = if (isAr) "إرفاق تنبيه ثابت مع النص المفرّغ" else "Attach fixed notice to dictated text",
                    subtitle = if (isAr) "بينضاف تلقائياً عند الإدخال أو النسخ، مع سطر فاضي بينه وبين النص. ما بيتكرر التنبيه إذا موجود أصلاً بخانة الكتابة" else "Added automatically on insert/copy, separated by a blank line. Not repeated if already in the input field",
                    checked = noticeEnabled,
                    onCheckedChange = onNoticeEnabledChange
                )
                if (noticeEnabled) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (isAr) "مكان التنبيه" else "Notice position",
                        fontSize = 12.5.sp,
                        color = TextSecondary
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            "top" to (if (isAr) "فوق النص" else "Above text"),
                            "bottom" to (if (isAr) "تحت النص" else "Below text")
                        ).forEach { (pos, lbl) ->
                            val sel = noticePosition == pos
                            LiquidGlassButton(
                                onClick = { onNoticePositionChange(pos) },
                                tintedVermilion = sel,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(lbl, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, textAlign = TextAlign.Center)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = if (isAr) "لغة التنبيه" else "Notice language",
                        fontSize = 12.5.sp,
                        color = TextSecondary
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            "follow" to (if (isAr) "يتبع لغة التطبيق" else "Follow app language"),
                            "ar" to (if (isAr) "عربي دائماً" else "Always Arabic"),
                            "en" to (if (isAr) "إنجليزي دائماً" else "Always English")
                        ).forEach { (mode, lbl) ->
                            val sel = noticeLangMode == mode
                            LiquidGlassButton(
                                onClick = { onNoticeLangModeChange(mode) },
                                tintedVermilion = sel,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                            ) {
                                Text(lbl, fontSize = 10.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, textAlign = TextAlign.Center)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    // Edit-language tabs: edit either text regardless of mode.
                    var noticeEditLang by remember(isAr) {
                        mutableStateOf(
                            when (noticeLangMode) {
                                "ar", "en" -> noticeLangMode
                                else -> if (isAr) "ar" else "en"
                            }
                        )
                    }
                    Text(
                        text = if (isAr) "نص التنبيه" else "Notice text",
                        fontSize = 12.5.sp,
                        color = TextSecondary
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            "ar" to "عربي",
                            "en" to "English"
                        ).forEach { (lang, lbl) ->
                            val sel = noticeEditLang == lang
                            LiquidGlassButton(
                                onClick = { noticeEditLang = lang },
                                tintedVermilion = sel,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(lbl, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, textAlign = TextAlign.Center)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(SurfaceCardElevated)
                            .border(0.8.dp, SurfaceHairline, RoundedCornerShape(13.dp))
                            .padding(horizontal = 13.dp, vertical = 11.dp)
                    ) {
                        BasicTextField(
                            value = if (noticeEditLang == "en") noticeTextEn else noticeTextAr,
                            onValueChange = { txt -> onNoticeTextChange(noticeEditLang, txt) },
                            textStyle = TextStyle(color = TextPrimary, fontSize = 13.sp, lineHeight = 19.sp),
                            cursorBrush = SolidColor(SawtBrand.Vermilion),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    LiquidGlassButton(
                        onClick = { onNoticeReset(noticeEditLang) },
                        tintedVermilion = false,
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = if (isAr) {
                                if (noticeEditLang == "en") "إعادة تعيين النص الإنجليزي للافتراضي"
                                else "إعادة تعيين النص العربي للافتراضي"
                            } else {
                                if (noticeEditLang == "en") "Reset English text to default"
                                else "Reset Arabic text to default"
                            },
                            fontSize = 11.5.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 2,
                            textAlign = TextAlign.Center
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    SettingToggleRow(
                        label = if (isAr) "إرفاق التنبيه عند النسخ اليدوي" else "Attach notice when copying manually",
                        subtitle = if (isAr) "عند النسخ أو المشاركة، لأن وجهة اللصق غير معروفة" else "On copy/share, since the paste destination is unknown",
                        checked = noticeOnCopy,
                        onCheckedChange = onNoticeOnCopyChange
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (isAr) "التنبيه حسب التطبيق" else "Notice per app",
                        fontSize = 12.5.sp,
                        color = TextSecondary
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            "blacklist" to (if (isAr) "كل التطبيقات إلا المختارة" else "All except selected"),
                            "whitelist" to (if (isAr) "بس التطبيقات المختارة" else "Only selected")
                        ).forEach { (mode, lbl) ->
                            val sel = noticeAppMode == mode
                            LiquidGlassButton(
                                onClick = { onNoticeAppModeChange(mode) },
                                tintedVermilion = sel,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                            ) {
                                Text(lbl, fontSize = 10.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, textAlign = TextAlign.Center)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (isAr) {
                            if (noticeAppMode == "whitelist") "اختر التطبيقات اللي بينرفق التنبيه فيها بس، والباقي بيطلع النص فيه نضيف."
                            else "التنبيه بينرفق بكل التطبيقات، إلا اللي بتختارها هون."
                        } else {
                            if (noticeAppMode == "whitelist") "Notice only in the apps you select below."
                            else "Notice in all apps except the ones you select below."
                        },
                        fontSize = 11.5.sp,
                        color = TextSecondary,
                        lineHeight = 16.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    NoticeAppPicker(
                        isAr = isAr,
                        selectedApps = noticeApps,
                        onToggle = onNoticeAppToggle
                    )
                }
                // Ahmad round 7: undo button customization + system voice input
                HorizontalDivider(color = SurfaceHairline, thickness = 0.7.dp, modifier = Modifier.padding(vertical = 8.dp))
                var undoEnabled by remember { mutableStateOf(DictationVault.isUndoEnabled(context)) }
                var undoSec by remember { mutableFloatStateOf(DictationVault.getUndoDurationSec(context)) }
                SettingToggleRow(
                    label = if (isAr) "زر التراجع بعد الإدخال" else "Undo button after inserting",
                    subtitle = if (isAr) "إذا ألغيته، ما بيظهر زر التراجع وبترجع الفقاعة لوضعها الطبيعي مباشرة" else "If off, no Undo button appears and the bubble returns to normal immediately",
                    checked = undoEnabled,
                    onCheckedChange = { enabled ->
                        undoEnabled = enabled
                        DictationVault.setUndoEnabled(context, enabled)
                    }
                )
                if (undoEnabled) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (isAr) "مدة ظهور زر التراجع: ${if (undoSec % 1f == 0f) undoSec.toInt().toString() else undoSec.toString()} ثانية"
                        else "Undo button duration: ${if (undoSec % 1f == 0f) undoSec.toInt().toString() else undoSec.toString()} seconds",
                        fontSize = 12.5.sp,
                        color = TextSecondary
                    )
                    Slider(
                        value = undoSec,
                        onValueChange = { v ->
                            undoSec = v
                            DictationVault.setUndoDurationSec(context, v)
                        },
                        valueRange = 1f..10f,
                        steps = 17,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                HorizontalDivider(color = SurfaceHairline, thickness = 0.7.dp, modifier = Modifier.padding(vertical = 8.dp))
                Text(
                    text = if (isAr) "Sawt كخدمة إدخال صوتي بالنظام" else "Sawt as system voice input",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (isAr) "فعّلها من إعدادات الهاتف: الإدارة العامة ← قائمة لوحات المفاتيح والافتراضي ← فعّل Sawt Flow Voice. ملاحظة مثبتة بالتجربة: قائمة الإدخال الصوتي بكيبورد Samsung ما بتعرض إلا Samsung وGoogle، فما رح تلاقي Sawt فيها. الطريقة الصح: لما بدك تملي، بدّل لخدمة Sawt Flow Voice من زر تبديل لوحة المفاتيح (أسفل الشاشة)، بتبدأ تسمع فوراً، وبعد الإدراج بترجع لكيبوردك تلقائياً. والتطبيقات اللي بتستخدم الإدخال الصوتي على الجهاز (On-device) بتقدر تستخدمها لما تكون الخدمة الافتراضية بالنظام."
                    else "Enable it in phone settings: General management → Keyboard list and default → turn on Sawt Flow Voice. Proven on device: Samsung Keyboard's Voice input list only offers Samsung and Google, so Sawt will not appear there. The working route: when you want to dictate, switch to Sawt Flow Voice from the keyboard-switch button (bottom of the screen); it starts listening immediately and returns to your keyboard automatically after inserting. On-device voice apps can use it when it is the system default recognition service.",
                    fontSize = 11.5.sp,
                    color = TextSecondary,
                    lineHeight = 16.sp
                )
                Spacer(Modifier.height(6.dp))
                LiquidGlassButton(
                    onClick = {
                        try {
                            context.startActivity(
                                Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        } catch (_: Throwable) {
                            try {
                                context.startActivity(
                                    Intent(android.provider.Settings.ACTION_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            } catch (_: Throwable) {}
                        }
                    },
                    tintedVermilion = false,
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        if (isAr) "فتح إعدادات الإدخال بالنظام" else "Open system input settings",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 2,
                        textAlign = TextAlign.Center
                    )
                }
                // Ahmad round 9: history & storage retention
                HorizontalDivider(color = SurfaceHairline, thickness = 0.7.dp, modifier = Modifier.padding(vertical = 8.dp))
                Text(
                    text = if (isAr) "السجل والتخزين" else "History & storage",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Spacer(Modifier.height(4.dp))
                var retStats by remember { mutableStateOf(DictationVault.historyStats(context)) }
                fun refreshRetStats() { retStats = DictationVault.historyStats(context) }
                val retMb = retStats.first / (1024.0 * 1024.0)
                Text(
                    text = if (isAr) "المستهلك حالياً: ${"%.1f".format(retMb)} ميغابايت · ${retStats.second} إدخال بالسجل"
                    else "Currently used: ${"%.1f".format(retMb)} MB · ${retStats.second} history entries",
                    fontSize = 11.5.sp,
                    color = TextSecondary,
                    lineHeight = 16.sp
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (isAr) "القواعد الثلاث مطفأة افتراضياً حتى ما ينحذف شي من سجلك الحالي دون علمك. فعّل اللي بدك ياها وعدّل قيمتها، وبتتطبق عند فتح التطبيق وبعد كل إملاء، والأقدم بينحذف أولاً مع ملف صوته."
                    else "All three rules are off by default so nothing in your current history is deleted without you knowing. Enable the ones you want and adjust their values; they apply when the app opens and after each dictation, oldest first, audio file included.",
                    fontSize = 11.5.sp,
                    color = TextSecondary,
                    lineHeight = 16.sp
                )
                Spacer(Modifier.height(8.dp))
                var retAgeOn by remember { mutableStateOf(DictationVault.isRetentionAgeEnabled(context)) }
                var retAgeDays by remember { mutableFloatStateOf(DictationVault.getRetentionAgeDays(context).toFloat()) }
                SettingToggleRow(
                    label = if (isAr) "حذف الأقدم من مدة معينة" else "Delete older than a set age",
                    subtitle = if (isAr) "بينحذف الإدخال وملف صوته بعد ما يتجاوز المدة" else "Entry and its audio are deleted once older than this",
                    checked = retAgeOn,
                    onCheckedChange = { v ->
                        retAgeOn = v
                        DictationVault.setRetentionAgeEnabled(context, v)
                        refreshRetStats()
                    }
                )
                if (retAgeOn) {
                    Text(
                        text = if (isAr) "المدة: ${retAgeDays.toInt()} يوم" else "Age limit: ${retAgeDays.toInt()} days",
                        fontSize = 12.5.sp, color = TextSecondary
                    )
                    Slider(
                        value = retAgeDays,
                        onValueChange = { v -> retAgeDays = v },
                        onValueChangeFinished = {
                            DictationVault.setRetentionAgeDays(context, retAgeDays.toInt())
                            refreshRetStats()
                        },
                        valueRange = 1f..365f,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(6.dp))
                var retSizeOn by remember { mutableStateOf(DictationVault.isRetentionSizeEnabled(context)) }
                var retSizeMb by remember { mutableFloatStateOf(DictationVault.getRetentionSizeMb(context).toFloat()) }
                SettingToggleRow(
                    label = if (isAr) "حد أقصى لحجم السجل" else "Maximum history size",
                    subtitle = if (isAr) "إذا تجاوز الحجم الحد، بينحذف الأقدم حتى ينزل تحته" else "If size exceeds the limit, oldest entries are deleted until under it",
                    checked = retSizeOn,
                    onCheckedChange = { v ->
                        retSizeOn = v
                        DictationVault.setRetentionSizeEnabled(context, v)
                        refreshRetStats()
                    }
                )
                if (retSizeOn) {
                    Text(
                        text = if (isAr) "الحد: ${retSizeMb.toInt()} ميغابايت" else "Limit: ${retSizeMb.toInt()} MB",
                        fontSize = 12.5.sp, color = TextSecondary
                    )
                    Slider(
                        value = retSizeMb,
                        onValueChange = { v -> retSizeMb = v },
                        onValueChangeFinished = {
                            DictationVault.setRetentionSizeMb(context, retSizeMb.toInt())
                            refreshRetStats()
                        },
                        valueRange = 10f..2000f,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(6.dp))
                var retCountOn by remember { mutableStateOf(DictationVault.isRetentionCountEnabled(context)) }
                var retCountMax by remember { mutableFloatStateOf(DictationVault.getRetentionCountMax(context).toFloat()) }
                SettingToggleRow(
                    label = if (isAr) "حد أقصى لعدد الإدخالات" else "Maximum number of entries",
                    subtitle = if (isAr) "بينحذف الأقدم لما يتجاوز العدد الحد" else "Oldest entries are deleted when the count exceeds the limit",
                    checked = retCountOn,
                    onCheckedChange = { v ->
                        retCountOn = v
                        DictationVault.setRetentionCountEnabled(context, v)
                        refreshRetStats()
                    }
                )
                if (retCountOn) {
                    Text(
                        text = if (isAr) "الحد: ${retCountMax.toInt()} إدخال" else "Limit: ${retCountMax.toInt()} entries",
                        fontSize = 12.5.sp, color = TextSecondary
                    )
                    Slider(
                        value = retCountMax,
                        onValueChange = { v -> retCountMax = v },
                        onValueChangeFinished = {
                            DictationVault.setRetentionCountMax(context, retCountMax.toInt())
                            refreshRetStats()
                        },
                        valueRange = 5f..200f,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(10.dp))
                var showClearHistoryConfirm by remember { mutableStateOf(false) }
                LiquidGlassButton(
                    onClick = { showClearHistoryConfirm = true },
                    tintedVermilion = true,
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp)
                ) {
                    Text(
                        if (isAr) "مسح كل السجل" else "Clear all history",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 2,
                        textAlign = TextAlign.Center
                    )
                }
                if (showClearHistoryConfirm) {
                    AlertDialog(
                        onDismissRequest = { showClearHistoryConfirm = false },
                        title = {
                            Text(if (isAr) "مسح كل السجل؟" else "Clear all history?")
                        },
                        text = {
                            Text(
                                if (isAr) "رح ينحذف كل إدخالات السجل وملفاتها الصوتية نهائياً. النماذج والقاموس والإعدادات ما بينمسّوا."
                                else "All history entries and their audio files will be permanently deleted. Models, dictionary and settings are untouched."
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                DictationVault.clearAllHistory(context)
                                showClearHistoryConfirm = false
                                refreshRetStats()
                            }) {
                                Text(if (isAr) "مسح" else "Clear", color = SawtBrand.Vermilion)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showClearHistoryConfirm = false }) {
                                Text(if (isAr) "إلغاء" else "Cancel")
                            }
                        }
                    )
                }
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
                    Spacer(Modifier.height(8.dp))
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

        // Clean Version Footer
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Sawt Flow v1.9.2-beta-ahmad · 100% Offline",
                    fontSize = 11.5.sp,
                    color = TextTertiary
                )
            }
        }
    }
}

@Composable
private fun CompactDarkInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .background(SurfaceCardElevated)
            .border(0.8.dp, SurfaceHairline, RoundedCornerShape(13.dp))
            .padding(horizontal = 13.dp, vertical = 11.dp)
    ) {
        if (value.isEmpty()) {
            Text(text = placeholder, fontSize = 12.5.sp, color = TextTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = TextPrimary, fontSize = 13.sp),
            cursorBrush = SolidColor(SawtBrand.Vermilion),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun VocabRuleRow(
    from: String,
    to: String,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(SurfaceCardElevated)
            .border(0.7.dp, SurfaceHairline, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = from, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            Text(text = "→ $to", fontSize = 12.sp, color = SawtBrand.Vermilion, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
            Icon(Icons.Rounded.DeleteOutline, null, tint = TextTertiary, modifier = Modifier.size(16.dp))
        }
    }
}


private data class NoticeAppEntry(val label: String, val pkg: String)

@Composable
private fun NoticeAppPicker(
    isAr: Boolean,
    selectedApps: Set<String>,
    onToggle: (String, Boolean) -> Unit
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val appsState = produceState<List<NoticeAppEntry>?>(initialValue = null, expanded) {
        if (!expanded) return@produceState
        value = withContext(Dispatchers.IO) {
            try {
                val pm = context.packageManager
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val resolved = if (Build.VERSION.SDK_INT >= 33) {
                    pm.queryIntentActivities(
                        intent,
                        PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
                }
                resolved
                    .mapNotNull { ri ->
                        val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                        if (pkg == context.packageName) null
                        else NoticeAppEntry(ri.loadLabel(pm).toString(), pkg)
                    }
                    .distinctBy { it.pkg }
                    .sortedBy { it.label.lowercase() }
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }
    val apps = appsState.value
    LiquidGlassButton(
        onClick = { expanded = !expanded },
        tintedVermilion = false,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(vertical = 9.dp)
    ) {
        Text(
            text = (if (isAr) "اختيار التطبيقات" else "Choose apps") +
                " (${selectedApps.size}) " + if (expanded) "▲" else "▼",
            fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1
        )
    }
    if (expanded) {
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(13.dp))
                .background(SurfaceCardElevated)
                .border(0.8.dp, SurfaceHairline, RoundedCornerShape(13.dp))
                .padding(horizontal = 13.dp, vertical = 11.dp)
        ) {
            if (query.isEmpty()) {
                Text(
                    text = if (isAr) "ابحث عن تطبيق…" else "Search apps…",
                    fontSize = 13.sp, color = TextTertiary
                )
            }
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                textStyle = TextStyle(color = TextPrimary, fontSize = 13.sp),
                cursorBrush = SolidColor(SawtBrand.Vermilion),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(Modifier.height(6.dp))
        when {
            apps == null -> Text(
                text = if (isAr) "عم حمّل قائمة التطبيقات…" else "Loading apps…",
                fontSize = 12.sp, color = TextSecondary
            )
            apps.isEmpty() -> Text(
                text = if (isAr) "ما قدرت أقرأ قائمة التطبيقات" else "Could not read app list",
                fontSize = 12.sp, color = TextSecondary
            )
            else -> {
                val filtered = apps.filter {
                    query.isBlank() || it.label.contains(query, ignoreCase = true) ||
                        it.pkg.contains(query, ignoreCase = true)
                }
                // Selected first so Ahmad sees his choices without scrolling.
                val ordered = filtered.sortedWith(
                    compareByDescending<NoticeAppEntry> { selectedApps.contains(it.pkg) }
                        .thenBy { it.label.lowercase() }
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    ordered.forEach { app ->
                        SettingToggleRow(
                            label = app.label,
                            subtitle = app.pkg,
                            checked = selectedApps.contains(app.pkg),
                            onCheckedChange = { onToggle(app.pkg, it) }
                        )
                    }
                    if (ordered.isEmpty()) {
                        Text(
                            text = if (isAr) "ما في تطبيق بهالاسم" else "No app matches",
                            fontSize = 12.sp, color = TextSecondary
                        )
                    }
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
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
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
