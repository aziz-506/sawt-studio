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
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.graphics.Color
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        DictationVault.init(this)
        setContent {
            SawtFlowBrandApp()
        }
    }
}

@Composable
fun SawtFlowBrandApp() {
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
    var autoShowOnInput by remember { mutableStateOf(DictationVault.isAutoShowOnInput(context)) }
    var userStoppedManually by remember { mutableStateOf(false) }
    var modelRefreshTick by remember { mutableIntStateOf(0) }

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
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(accessibilityConnected) {
        hasAccessibility = SawtAccessibilityService.isEnabled(context)
    }

    // Wispr Flow zero-friction auto-arm: once Mic & Overlay are granted, keep service silently ready!
    LaunchedEffect(hasMic, hasOverlay, userStoppedManually) {
        if (hasMic && hasOverlay && !FloatingPillService.running.value && !userStoppedManually) {
            try { FloatingPillService.start(context) } catch (_: Exception) {}
        }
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

    val colorScheme = darkColorScheme(
        primary = SawtBrand.Vermilion,
        secondary = SawtBrand.White,
        background = SawtBrand.Obsidian,
        surface = SawtBrand.Surface,
        onPrimary = SawtBrand.White,
        onBackground = SawtBrand.White,
        onSurface = SawtBrand.White
    )

    CompositionLocalProvider(
        LocalLayoutDirection provides if (isAr) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        MaterialTheme(colorScheme = colorScheme) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(SawtBrand.Obsidian)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                ) {
                    // Clean Vermilion-accented Header Bar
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
                            SawtMascotAnimated(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(13.dp)),
                                mood = if (pillRunning) MascotMood.LISTENING else MascotMood.IDLE,
                                voiceAmp = if (pillRunning) 0.55f else 0.2f
                            )
                            Column {
                                Text(
                                    text = if (isAr) "صَوت فلو" else "Sawt Flow",
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SawtBrand.White
                                )
                                Text(
                                    text = if (isAr) "إملاء فوري أوفلاين · 14 لغة" else "Offline Voice Flow · 14 Languages",
                                    fontSize = 11.5.sp,
                                    color = SawtBrand.Muted
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(SawtBrand.SurfaceElevated)
                                .border(1.dp, SawtBrand.Border, CircleShape)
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
                                color = SawtBrand.White
                            )
                        }
                    }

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
                                        userStoppedManually = true
                                        SoundCuePlayer.playCancel(context)
                                        FloatingPillService.stop(context)
                                    } else {
                                        userStoppedManually = false
                                        SoundCuePlayer.playStart(context)
                                        FloatingPillService.start(context)
                                    }
                                },
                                onTapMascot = { SoundCuePlayer.playStart(context) }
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
                                autoShowOnInput = autoShowOnInput,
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
                                },
                                onAutoShowChange = { enabled ->
                                    autoShowOnInput = enabled
                                    DictationVault.setAutoShowOnInput(context, enabled)
                                }
                            )
                        }
                    }
                }

                // Crisp solid bottom pill nav dock (NO jelly Liquid Glass!)
                CrispBottomDock(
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
private fun BrandCard(
    modifier: Modifier = Modifier,
    bgColor: Color = SawtBrand.Surface,
    borderColor: Color = SawtBrand.Border,
    contentPadding: PaddingValues = PaddingValues(18.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bgColor)
            .border(1.dp, borderColor, shape)
            .padding(contentPadding),
        content = content
    )
}

@Composable
private fun CrispBottomDock(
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
            .background(SawtBrand.Surface)
            .border(1.dp, SawtBrand.Border, CircleShape)
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEach { (idx, icon, label) ->
            val selected = selectedTab == idx
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (selected) SawtBrand.Vermilion else Color.Transparent)
                    .clickable { onSelect(idx) }
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (selected) SawtBrand.White else SawtBrand.Muted,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = label,
                    fontSize = 12.5.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) SawtBrand.White else SawtBrand.Muted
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
    onTogglePill: () -> Unit,
    onTapMascot: () -> Unit
) {
    var mascotHappy by remember { mutableStateOf(false) }
    LaunchedEffect(mascotHappy) {
        if (mascotHappy) {
            delay(900L)
            mascotHappy = false
        }
    }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = 112.dp)
    ) {
        // Signature Bold #FF421C Vermilion Mascot Hero Card!
        item {
            BrandCard(
                bgColor = SawtBrand.Vermilion,
                borderColor = Color(0x44FFFFFF),
                contentPadding = PaddingValues(20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(86.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .border(2.dp, Color(0x55FFFFFF), RoundedCornerShape(22.dp))
                            .clickable {
                                mascotHappy = true
                                onTapMascot()
                            }
                    ) {
                        SawtMascotAnimated(
                            modifier = Modifier.fillMaxSize(),
                            mood = when {
                                mascotHappy -> MascotMood.HAPPY
                                pillRunning -> MascotMood.LISTENING
                                else -> MascotMood.IDLE
                            },
                            voiceAmp = if (pillRunning) 0.62f else 0.25f
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isAr) "تكلّم في أي تطبيق" else "Speak in any app",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = SawtBrand.White
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (isAr)
                                "اضغط الشخصية العائمة وتكلّم، ثم اضغط ✓ ليكتب فوراً أو يطلع لك بطاقة نسخ مؤقتة."
                            else
                                "Tap the docked Sawt buddy, speak naturally, and tap ✓ to insert instantly or copy.",
                            fontSize = 12.5.sp,
                            color = Color(0xF0FFFFFF),
                            lineHeight = 19.sp
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = onTogglePill,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (pillRunning) SawtBrand.Obsidian else SawtBrand.White,
                        contentColor = if (pillRunning) SawtBrand.White else SawtBrand.Vermilion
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
                            if (isAr) "إيقاف الفقاعة العائمة" else "Stop Floating Buddy"
                        } else {
                            if (isAr) "تشغيل الفقاعة العائمة الآن" else "Start Floating Buddy"
                        },
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 14.5.sp
                    )
                }
            }
        }

        if (!modelReady) {
            item {
                BrandCard(borderColor = SawtBrand.Vermilion) {
                    Text(
                        text = if (isAr) "حمّل النموذج الأوفلاين (335 MB)" else "Download Offline Model (335 MB)",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = SawtBrand.White
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (isAr)
                            "Cohere Transcribe 2.0 Nano يعمل 100% على جهازك بدون إنترنت — سعودي + إنجليزي + 14 لغة."
                        else
                            "Cohere Transcribe 2.0 Nano runs 100% offline on-device for Arabic, English & 14 languages.",
                        fontSize = 12.5.sp,
                        color = SawtBrand.Muted
                    )
                    Spacer(Modifier.height(12.dp))
                    if (dlState.activeModelId != null) {
                        LinearProgressIndicator(
                            progress = { dlState.percent / 100f },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                            color = SawtBrand.Vermilion,
                            trackColor = SawtBrand.SurfaceElevated
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("${dlState.percent}%", fontSize = 12.sp, color = SawtBrand.White)
                    } else {
                        Button(
                            onClick = onDownloadNano,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SawtBrand.Vermilion,
                                contentColor = SawtBrand.White
                            ),
                            shape = CircleShape
                        ) {
                            Icon(Icons.Rounded.Download, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isAr) "تحميل Nano الآن" else "Download Nano", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Magnetic 6-Slot Edge Dock Picker
        item {
            BrandCard {
                Text(
                    text = if (isAr) "موقع تثبيت الفقاعة على طرف الشاشة" else "Magnetic Edge Dock Slot",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = SawtBrand.White
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (isAr)
                        "تنجذب الفقاعة لأحد هذه المواضع الـ 6 تلقائياً ولا تعلق بنص الشاشة أبداً."
                    else
                        "Snaps cleanly to one of 6 edge positions — never blocks the center of your screen.",
                    fontSize = 12.sp,
                    color = SawtBrand.Muted
                )
                Spacer(Modifier.height(12.dp))
                DockPositionPicker(selected = selectedDock, onSelect = onSelectDock)
            }
        }

        item {
            SetupRow(
                icon = Icons.Rounded.Mic,
                title = if (isAr) "1. إذن المايكروفون" else "1. Microphone",
                subtitle = if (isAr) "لتسجيل صوتك محلياً على جهازك" else "On-device speech capture",
                ready = hasMic,
                actionLabel = if (isAr) "سماح" else "Allow",
                onAction = onRequestMic
            )
        }

        item {
            SetupRow(
                icon = Icons.Rounded.Layers,
                title = if (isAr) "2. الظهور فوق التطبيقات" else "2. Display Over Apps",
                subtitle = if (isAr) "لإظهار الفقاعة العائمة فوق واتساب وكل التطبيقات" else "Displays bubble over all apps",
                ready = hasOverlay,
                actionLabel = if (isAr) "تفعيل" else "Enable",
                onAction = onRequestOverlay
            )
        }

        item {
            BrandCard(
                borderColor = if (hasAccessibility) SawtBrand.Vermilion else SawtBrand.Border,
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
                            tint = if (hasAccessibility) SawtBrand.Vermilion else SawtBrand.White
                        )
                        Column {
                            Text(
                                text = if (isAr) "3. الكتابة المباشرة والتراجع (Undo)" else "3. Direct Auto-Insert & Undo",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = SawtBrand.White
                            )
                            Text(
                                text = if (isAr)
                                    if (hasAccessibility) "مفعّل — يكتب مباشرة داخل أي حقل كتابة ✓"
                                    else "يكتب الكلام تلقائياً في شريط الكتابة (مثل Wispr Flow)"
                                else
                                    if (hasAccessibility) "Active — inserts text directly at cursor ✓"
                                    else "Inserts dictated text directly into text boxes",
                                fontSize = 12.sp,
                                color = SawtBrand.Muted
                            )
                        }
                    }
                    if (hasAccessibility) {
                        Icon(Icons.Rounded.CheckCircle, null, tint = SawtBrand.Vermilion)
                    }
                }

                if (!hasAccessibility) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = if (isAr)
                            "لأجهزة سامسونج/أندرويد 14+: اضغط (أ) ثم النقاط الثلاث (⋮) فوق ← «السماح بالإعدادات المقيدة»، ثم اضغط (ب) لتفعيل الإدراج التلقائي."
                        else
                            "Samsung/Android 14+: Tap (A) -> 3 dots (⋮) -> \"Allow restricted settings\", then tap (B).",
                        fontSize = 11.5.sp,
                        color = Color(0xFFD8CCC8),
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
                            border = BorderStroke(1.dp, SawtBrand.Border),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                if (isAr) "أ. معلومات التطبيق" else "A. App Info",
                                fontSize = 12.sp,
                                color = SawtBrand.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = onRequestAccessibility,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SawtBrand.Vermilion,
                                contentColor = SawtBrand.White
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
private fun DockPositionPicker(selected: DockSlot, onSelect: (DockSlot) -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(132.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(SawtBrand.Obsidian)
                .border(1.dp, SawtBrand.Border, RoundedCornerShape(18.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Column(
                modifier = Modifier.align(Alignment.CenterStart).fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                listOf(DockSlot.LEFT_TOP, DockSlot.LEFT_MID, DockSlot.LEFT_BOTTOM).forEach { slot ->
                    DockSlotPill(active = selected == slot) { onSelect(slot) }
                }
            }

            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Rounded.Smartphone, null, tint = SawtBrand.Border, modifier = Modifier.size(28.dp))
                Spacer(Modifier.height(4.dp))
                Text(
                    text = selected.key.replace("_", " · ").uppercase(),
                    fontSize = 10.sp,
                    color = SawtBrand.Muted,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Column(
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                listOf(DockSlot.RIGHT_TOP, DockSlot.RIGHT_MID, DockSlot.RIGHT_BOTTOM).forEach { slot ->
                    DockSlotPill(active = selected == slot) { onSelect(slot) }
                }
            }
        }
    }
}

@Composable
private fun DockSlotPill(active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .width(42.dp)
            .height(28.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) SawtBrand.Vermilion else SawtBrand.SurfaceElevated)
            .border(1.dp, if (active) SawtBrand.White else SawtBrand.Border, RoundedCornerShape(10.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        if (active) {
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(SawtBrand.White))
        }
    }
}

@Composable
private fun SetupRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    ready: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    BrandCard(
        borderColor = if (ready) Color(0x66FF421C) else SawtBrand.Border,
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
                Icon(icon, null, tint = if (ready) SawtBrand.Vermilion else SawtBrand.Muted)
                Column {
                    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = SawtBrand.White)
                    Text(subtitle, fontSize = 12.sp, color = SawtBrand.Muted)
                }
            }
            Spacer(Modifier.width(8.dp))
            if (ready) {
                Icon(Icons.Rounded.CheckCircle, null, tint = SawtBrand.Vermilion)
            } else {
                Button(
                    onClick = onAction,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SawtBrand.Vermilion,
                        contentColor = SawtBrand.White
                    ),
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(actionLabel, fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
            BrandCard(modifier = Modifier.padding(horizontal = 8.dp)) {
                Text(
                    text = if (isAr) "سجل الأمان فارغ حالياً" else "Safety Vault is empty",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = SawtBrand.White
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (isAr)
                        "كل جملة تتكلمها تُحفظ هنا تلقائياً مع ملف الصوت عشان ما يضيع كلامك أبداً."
                    else
                        "Every dictation and its audio clip are auto-saved here so you never lose a word.",
                    color = SawtBrand.Muted,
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
            BrandCard(contentPadding = PaddingValues(16.dp)) {
                Text(item.text, fontSize = 15.sp, lineHeight = 24.sp, color = SawtBrand.White)
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { onCopy(item.text) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SawtBrand.Vermilion,
                            contentColor = SawtBrand.White
                        ),
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(if (isAr) "نسخ" else "Copy", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { onShare(item.text) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SawtBrand.SurfaceElevated,
                            contentColor = SawtBrand.White
                        ),
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(if (isAr) "مشاركة" else "Share", fontSize = 12.sp)
                    }
                    if (item.audioPath != null) {
                        IconButton(onClick = { onRetranscribe(item) }) {
                            Icon(Icons.Rounded.Refresh, null, tint = SawtBrand.Vermilion)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { onDelete(item.id) }) {
                        Icon(Icons.Rounded.DeleteOutline, null, tint = SawtBrand.Muted)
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
    autoShowOnInput: Boolean,
    dlState: DownloadUiState,
    refreshTick: Int,
    onDownload: (String) -> Unit,
    onActivate: (String) -> Unit,
    onDeleteModel: (String) -> Unit,
    onLanguageChange: (String) -> Unit,
    onCleanStyleChange: (Boolean) -> Unit,
    onSoundCuesChange: (Boolean) -> Unit,
    onHapticsChange: (Boolean) -> Unit,
    onAutoShowChange: (Boolean) -> Unit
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
            BrandCard(borderColor = if (isActive) SawtBrand.Vermilion else SawtBrand.Border) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (isAr) spec.nameAr else spec.nameEn, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, color = SawtBrand.White)
                    Text("${spec.sizeMb} MB", fontSize = 12.sp, color = SawtBrand.Vermilion, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(4.dp))
                Text(if (isAr) spec.descAr else spec.descEn, fontSize = 12.5.sp, color = SawtBrand.Muted)
                Spacer(Modifier.height(12.dp))

                if (dlState.activeModelId == spec.id) {
                    LinearProgressIndicator(
                        progress = { dlState.percent / 100f },
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                        color = SawtBrand.Vermilion,
                        trackColor = SawtBrand.SurfaceElevated
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("${dlState.percent}%", fontSize = 12.sp, color = SawtBrand.White)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isActive) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(SawtBrand.VermilionSoft)
                                    .border(1.dp, SawtBrand.Vermilion, CircleShape)
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    if (isAr) "نشط وجاهز ✓" else "Active & Ready ✓",
                                    color = SawtBrand.Vermilion,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        } else if (downloaded) {
                            Button(
                                onClick = { onActivate(spec.id) },
                                colors = ButtonDefaults.buttonColors(containerColor = SawtBrand.White, contentColor = SawtBrand.Obsidian),
                                shape = CircleShape
                            ) {
                                Text(if (isAr) "تفعيل" else "Use", fontWeight = FontWeight.Bold)
                            }
                        } else {
                            Button(
                                onClick = { onDownload(spec.id) },
                                enabled = dlState.activeModelId == null,
                                colors = ButtonDefaults.buttonColors(containerColor = SawtBrand.Vermilion, contentColor = SawtBrand.White),
                                shape = CircleShape
                            ) {
                                Text(if (isAr) "تحميل النموذج" else "Download", fontWeight = FontWeight.Bold)
                            }
                        }
                        if (downloaded) {
                            OutlinedButton(
                                onClick = { onDeleteModel(spec.id) },
                                shape = CircleShape,
                                border = BorderStroke(1.dp, SawtBrand.Border)
                            ) {
                                Text(if (isAr) "حذف" else "Delete", color = SawtBrand.Muted)
                            }
                        }
                    }
                }
            }
        }

        item {
            BrandCard {
                Text(
                    if (isAr) "تفضيلات الإملاء والصوت" else "Dictation & Audio Feedback",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = SawtBrand.White
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("auto" to (if (isAr) "تلقائي 14 لغة" else "Auto 14"), "ar" to "العربية", "en" to "EN").forEach { (code, lbl) ->
                        val sel = language == code
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (sel) SawtBrand.Vermilion else SawtBrand.SurfaceElevated)
                                .border(1.dp, if (sel) SawtBrand.Vermilion else SawtBrand.Border, CircleShape)
                                .clickable { onLanguageChange(code) }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                lbl,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = SawtBrand.White
                            )
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                SettingToggleRow(
                    label = if (isAr) "الظهور التلقائي عند فتح أي خانة بحث أو كتابة (مثل Wispr Flow)" else "Auto-appear only in text/search fields (Wispr Flow)",
                    checked = autoShowOnInput,
                    onCheckedChange = onAutoShowChange
                )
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
            color = SawtBrand.White,
            modifier = Modifier.weight(1f).padding(end = 10.dp)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = SawtBrand.White,
                checkedTrackColor = SawtBrand.Vermilion,
                uncheckedThumbColor = SawtBrand.Muted,
                uncheckedTrackColor = SawtBrand.SurfaceElevated
            )
        )
    }
}
