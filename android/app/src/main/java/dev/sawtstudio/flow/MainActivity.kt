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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import java.io.File

private val WarmAlabaster = Color(0xFFF5F2EB)
private val PanelPaper = Color(0xFFFFFDF9)
private val Terracotta = Color(0xFFC44D23)
private val OasisEmerald = Color(0xFF16795A)
private val InkDark = Color(0xFF1A1714)
private val InkMuted = Color(0xFF5C544B)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DictationVault.init(this)
        setContent {
            SawtFlowAndroidApp()
        }
    }
}

@Composable
fun SawtFlowAndroidApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var uiLang by remember { mutableStateOf(DictationVault.getUiLang(context)) }
    val isAr = uiLang == "ar"
    var selectedTab by remember { mutableIntStateOf(0) }

    val pillRunning by FloatingPillService.running.collectAsState()
    val dlState by ModelManager.downloadState.collectAsState()
    val entries by DictationVault.entries.collectAsState()

    var activeModel by remember { mutableStateOf(DictationVault.getActiveModel(context)) }
    var language by remember { mutableStateOf(DictationVault.getLanguage(context)) }
    var cleanStyle by remember { mutableStateOf(DictationVault.isCleanStyle(context)) }
    var modelRefreshTick by remember { mutableIntStateOf(0) }

    var hasMic by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var hasAccessibility by remember { mutableStateOf(SawtAccessibilityService.isEnabled()) }

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMic = granted
    }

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

    val scheme = lightColorScheme(
        primary = Terracotta,
        secondary = OasisEmerald,
        background = WarmAlabaster,
        surface = PanelPaper,
        onBackground = InkDark,
        onSurface = InkDark
    )

    CompositionLocalProvider(
        LocalLayoutDirection provides if (isAr) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        MaterialTheme(colorScheme = scheme) {
            Scaffold(
                containerColor = WarmAlabaster,
                topBar = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = if (isAr) "صَوت فلو" else "Sawt Flow",
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = InkDark
                            )
                            Text(
                                text = "Cohere Transcribe 2.0 Nano · ${if (isAr) "أوفلاين 100%" else "100% Offline"}",
                                fontSize = 12.sp,
                                color = InkMuted
                            )
                        }
                        FilledTonalButton(
                            onClick = {
                                val next = if (isAr) "en" else "ar"
                                uiLang = next
                                DictationVault.setUiLang(context, next)
                            },
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(if (isAr) "EN" else "عربي", fontWeight = FontWeight.SemiBold)
                        }
                    }
                },
                bottomBar = {
                    NavigationBar(containerColor = PanelPaper) {
                        NavigationBarItem(
                            selected = selectedTab == 0,
                            onClick = {
                                hasOverlay = Settings.canDrawOverlays(context)
                                hasAccessibility = SawtAccessibilityService.isEnabled()
                                selectedTab = 0
                            },
                            icon = { Icon(Icons.Rounded.Mic, null) },
                            label = { Text(if (isAr) "الرئيسية" else "Flow") }
                        )
                        NavigationBarItem(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            icon = { Icon(Icons.Rounded.History, null) },
                            label = { Text(if (isAr) "الاستعادة" else "Vault") }
                        )
                        NavigationBarItem(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
                            icon = { Icon(Icons.Rounded.Tune, null) },
                            label = { Text(if (isAr) "النماذج" else "Models") }
                        )
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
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
                            onRequestMic = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                            onRequestOverlay = {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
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
                                hasAccessibility = SawtAccessibilityService.isEnabled()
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
                                    FloatingPillService.stop(context)
                                } else {
                                    FloatingPillService.start(context)
                                }
                            }
                        )

                        1 -> VaultScreen(
                            isAr = isAr,
                            entries = entries,
                            onCopy = { txt ->
                                SawtAccessibilityService.copyToClipboard(context, txt)
                                Toast.makeText(
                                    context,
                                    if (isAr) "تم نسخ النص" else "Copied",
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
                                        Toast.makeText(
                                            context,
                                            if (isAr) "تمت إعادة التفريغ" else "Re-transcribed",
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
                            }
                        )
                    }
                }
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
    onRequestMic: () -> Unit,
    onRequestOverlay: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onDownloadNano: () -> Unit,
    onTogglePill: () -> Unit
) {
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFFF0DFD0), Color(0xFFE7E9E1), Color(0xFFD8E9E1))
                        )
                    )
                    .border(1.dp, Color(0x181A1714), RoundedCornerShape(26.dp))
                    .padding(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = if (isAr) "المربع العائم فوق كل التطبيقات" else "Floating Dictation Square",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = InkDark
                    )
                    Text(
                        text = if (isAr)
                            "اضغط المربع العائم فوق واتساب أو تويتر أو الملاحظات وتكلم، واضغطه مرة ثانية ليدرج الكلام فوراً مع زر تراجع (Undo) ونسخ."
                        else
                            "Tap the floating square over WhatsApp, X, or Notes to speak, tap again to auto-insert with instant Undo and Copy.",
                        fontSize = 13.sp,
                        color = InkMuted,
                        lineHeight = 20.sp
                    )
                    Button(
                        onClick = onTogglePill,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (pillRunning) OasisEmerald else Terracotta
                        ),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Icon(if (pillRunning) Icons.Rounded.StopCircle else Icons.Rounded.Mic, null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (pillRunning) {
                                if (isAr) "إيقاف المربع العائم" else "Stop Floating Square"
                            } else {
                                if (isAr) "تشغيل المربع العائم الآن" else "Enable Floating Square"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        if (!modelReady) {
            item {
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = PanelPaper)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = if (isAr) "حمّل النموذج المحلي (335 MB)" else "Download Offline Model (335 MB)",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        Text(
                            text = if (isAr)
                                "نسخة Cohere Transcribe 2.0 Nano تعمل أوفلاين بالكامل على جهازك بلهجة سعودية وإنجليزي."
                            else
                                "Cohere Transcribe 2.0 Nano runs 100% offline on-device for Arabic, English & 14 languages.",
                            fontSize = 12.5.sp,
                            color = InkMuted
                        )
                        if (dlState.activeModelId != null) {
                            LinearProgressIndicator(
                                progress = { dlState.percent / 100f },
                                modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                                color = Terracotta
                            )
                            Text("${dlState.percent}%", fontSize = 12.sp, color = InkMuted)
                        } else {
                            Button(
                                onClick = onDownloadNano,
                                colors = ButtonDefaults.buttonColors(containerColor = InkDark),
                                shape = RoundedCornerShape(50)
                            ) {
                                Icon(Icons.Rounded.Download, null)
                                Spacer(Modifier.width(6.dp))
                                Text(if (isAr) "تحميل Nano الآن" else "Download Nano")
                            }
                        }
                    }
                }
            }
        }

        item {
            SetupRowCard(
                title = if (isAr) "1. إذن المايكروفون" else "1. Microphone Permission",
                subtitle = if (isAr) "مطلوب لتسجيل صوتك محلياً" else "Required for on-device voice capture",
                ready = hasMic,
                actionLabel = if (isAr) "منح الإذن" else "Grant",
                onAction = onRequestMic
            )
        }
        item {
            SetupRowCard(
                title = if (isAr) "2. الظهور فوق التطبيقات" else "2. Draw Over Other Apps",
                subtitle = if (isAr) "يُظهر المربع العائم فوق واتساب وكل البرامج" else "Displays floating square over WhatsApp & all apps",
                ready = hasOverlay,
                actionLabel = if (isAr) "تفعيل" else "Enable",
                onAction = onRequestOverlay
            )
        }
        item {
            SetupRowCard(
                title = if (isAr) "3. الإدراج التلقائي والتراجع (Undo)" else "3. Auto-Insert & Undo Service",
                subtitle = if (isAr) "يكتب الكلام مباشرة داخل الحقل مع إمكانية التراجع الفوري" else "Inserts text directly at cursor with 1-tap Undo",
                ready = hasAccessibility,
                actionLabel = if (isAr) "إعدادات الوصول" else "Open Settings",
                onAction = onRequestAccessibility
            )
        }
    }
}

@Composable
private fun SetupRowCard(
    title: String,
    subtitle: String,
    ready: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = PanelPaper)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(subtitle, fontSize = 12.sp, color = InkMuted)
            }
            Spacer(Modifier.width(8.dp))
            if (ready) {
                Icon(Icons.Rounded.CheckCircle, null, tint = OasisEmerald)
            } else {
                FilledTonalButton(onClick = onAction, shape = RoundedCornerShape(50)) {
                    Text(actionLabel, fontSize = 12.sp)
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
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = if (isAr) "كل نص تتكلمه يُحفظ هنا تلقائياً لحمايتك من فقدان الكلام" else "Every dictation is auto-saved here so nothing is ever lost",
                color = InkMuted,
                fontSize = 14.sp
            )
        }
        return
    }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        items(entries, key = { it.id }) { item ->
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = PanelPaper)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(item.text, fontSize = 15.sp, lineHeight = 24.sp, color = InkDark)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(onClick = { onCopy(item.text) }, shape = RoundedCornerShape(50)) {
                            Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (isAr) "نسخ" else "Copy", fontSize = 12.sp)
                        }
                        FilledTonalButton(onClick = { onShare(item.text) }, shape = RoundedCornerShape(50)) {
                            Text(if (isAr) "مشاركة" else "Share", fontSize = 12.sp)
                        }
                        if (item.audioPath != null) {
                            IconButton(onClick = { onRetranscribe(item) }) {
                                Icon(Icons.Rounded.Refresh, null, tint = OasisEmerald)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { onDelete(item.id) }) {
                            Icon(Icons.Rounded.DeleteOutline, null, tint = InkMuted)
                        }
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
    dlState: DownloadUiState,
    refreshTick: Int,
    onDownload: (String) -> Unit,
    onActivate: (String) -> Unit,
    onDeleteModel: (String) -> Unit,
    onLanguageChange: (String) -> Unit,
    onCleanStyleChange: (Boolean) -> Unit
) {
    val context = LocalContext.current
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        items(ModelManager.catalog) { spec ->
            val downloaded = remember(spec.id, dlState, refreshTick) {
                ModelManager.isDownloaded(context, spec.id)
            }
            val isActive = downloaded && activeModel == spec.id
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = PanelPaper)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(if (isAr) spec.nameAr else spec.nameEn, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                        Text("${spec.sizeMb} MB", fontSize = 12.sp, color = Terracotta, fontWeight = FontWeight.SemiBold)
                    }
                    Text(if (isAr) spec.descAr else spec.descEn, fontSize = 12.5.sp, color = InkMuted)

                    if (dlState.activeModelId == spec.id) {
                        LinearProgressIndicator(
                            progress = { dlState.percent / 100f },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                            color = Terracotta
                        )
                        Text("${dlState.percent}%", fontSize = 12.sp, color = InkMuted)
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (isActive) {
                                AssistChip(
                                    onClick = {},
                                    label = { Text(if (isAr) "نشط وجاهز ✓" else "Active & Ready ✓", color = OasisEmerald) }
                                )
                            } else if (downloaded) {
                                Button(
                                    onClick = { onActivate(spec.id) },
                                    colors = ButtonDefaults.buttonColors(containerColor = InkDark),
                                    shape = RoundedCornerShape(50)
                                ) {
                                    Text(if (isAr) "تفعيل" else "Use")
                                }
                            } else {
                                Button(
                                    onClick = { onDownload(spec.id) },
                                    enabled = dlState.activeModelId == null,
                                    colors = ButtonDefaults.buttonColors(containerColor = Terracotta),
                                    shape = RoundedCornerShape(50)
                                ) {
                                    Text(if (isAr) "تحميل النموذج" else "Download")
                                }
                            }
                            if (downloaded) {
                                OutlinedButton(
                                    onClick = { onDeleteModel(spec.id) },
                                    shape = RoundedCornerShape(50)
                                ) {
                                    Text(if (isAr) "حذف" else "Delete")
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = PanelPaper)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        if (isAr) "إعدادات الإملاء" else "Dictation Preferences",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("auto" to (if (isAr) "تلقائي 14 لغة" else "Auto 14"), "ar" to "العربية", "en" to "EN").forEach { (code, lbl) ->
                            FilterChip(
                                selected = language == code,
                                onClick = { onLanguageChange(code) },
                                label = { Text(lbl) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (isAr) "الأسلوب النظيف (إزالة الحشو والتأتأة)" else "Clean Dictation (remove fillers)",
                            fontSize = 13.sp
                        )
                        Switch(checked = cleanStyle, onCheckedChange = onCleanStyleChange)
                    }
                }
            }
        }
    }
}
