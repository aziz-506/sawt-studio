package dev.sawtstudio.flow

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Hardened Wispr-Flow-style Accessibility Engine for Android 8–15 (Samsung One UI & Pixel tested):
 * 1. Uses density- and screen-ratio-aware `ImeWindowClassifier` + fullscreen IME child-bound
 *    probing + post-animation re-checks (+180ms, +340ms) + active-only 280ms IME-dismiss watchdog
 *    so the floating bubble appears immediately when opening the keyboard and vanishes in < 250ms
 *    the moment the keyboard lowers (even when a blinking cursor remains on a search bar!).
 * 2. Auto-hides and clears cached nodes in password/OTP/PIN/numeric fields and banking apps.
 * 3. Caches focused editable nodes so tapping the floating Liquid Glass bubble never loses focus.
 * 4. Inserts dictated text via ACTION_SET_TEXT with Clipboard+ACTION_PASTE fallback (restoring
 *    clipboard) and hardened 1-tap in-app Undo (supports both ACTION_SET_TEXT & selection-cut).
 */
class SawtAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: SawtAccessibilityService? = null
            private set

        @Volatile
        private var lastPreviousText: String? = null

        @Volatile
        private var lastInsertedPayload: String? = null

        private val _serviceConnected = MutableStateFlow(false)
        val serviceConnected: StateFlow<Boolean> = _serviceConnected

        private val _isInputSessionActive = MutableStateFlow(false)
        val isInputSessionActive: StateFlow<Boolean> = _isInputSessionActive

        private val _keyboardTopPx = MutableStateFlow(0)
        val keyboardTopPx: StateFlow<Int> = _keyboardTopPx

        private val _isSensitiveContext = MutableStateFlow(false)
        val isSensitiveContext: StateFlow<Boolean> = _isSensitiveContext

        private val _isInRestrictedBankingApp = MutableStateFlow(false)
        val isInRestrictedBankingApp: StateFlow<Boolean> = _isInRestrictedBankingApp

        private val _isSearchFieldFocused = MutableStateFlow(false)
        val isSearchFieldFocused: StateFlow<Boolean> = _isSearchFieldFocused

        // Ahmad round 2: foreground app package for per-app notice rules.
        private val _currentTargetPackage = MutableStateFlow("")
        val currentTargetPackage: StateFlow<String> = _currentTargetPackage

        fun isEnabled(context: Context? = null): Boolean {
            if (instance != null) return true
            if (context == null) return false
            return try {
                val enabled = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ) ?: return false
                enabled.contains(context.packageName) && enabled.contains("SawtAccessibilityService")
            } catch (_: Throwable) {
                false
            }
        }

        /**
         * Round 4: current text of the target input field, read at insertion
         * time for notice dedupe. Null when unreadable / no valid target
         * (password, sensitive and banking fields are excluded by
         * isValidTarget and never read). Hint/placeholder counts as empty.
         */
        fun readActiveFieldText(): String? {
            val svc = instance ?: return null
            return try {
                svc.readFocusedNodeText()
            } catch (_: Throwable) {
                null
            }
        }

        fun insertTextIntoActiveField(
            context: Context,
            textToInsert: String,
            copyFallbackText: String = textToInsert,
            paragraphBreakBefore: Boolean = false
        ): Boolean {
            val svc = instance
            if (svc != null) {
                val ok = try {
                    svc.insertIntoFocusedNode(textToInsert, paragraphBreakBefore)
                } catch (t: Throwable) {
                    CrashGuard.record(context, "Accessibility.insert", t)
                    false
                }
                if (ok) return true
            }
            copyToClipboard(context, copyFallbackText)
            return false
        }

        fun undoLastInsertion(): Boolean {
            val svc = instance ?: return false
            val prev = lastPreviousText ?: return false
            return try {
                svc.restorePreviousText(prev, lastInsertedPayload)
            } catch (_: Throwable) {
                false
            }
        }

        fun copyToClipboard(context: Context, text: String) {
            try {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Sawt Flow", text))
            } catch (_: Throwable) {}
        }
    }

    @Volatile
    private var cachedEditableNode: AccessibilityNodeInfo? = null

    @Volatile
    private var cachedTimestampMs: Long = 0L

    private var lastAutoStartAttemptMs: Long = 0L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val inspectRunnable = Runnable { inspectInputAndKeyboardStateSafe() }
    private val followUp180Runnable = Runnable { inspectInputAndKeyboardStateSafe() }
    private val followUp340Runnable = Runnable { inspectInputAndKeyboardStateSafe() }

    // Runs ONLY while keyboard is open. Round 3: lightweight IME-only check
    // (full inspect walks windows/focus tree on main thread every 260ms and
    // contended with bubble show); full inspect only when IME state changes.
    private val imeDismissWatchdog = object : Runnable {
        override fun run() {
            if (instance !== this@SawtAccessibilityService) return
            try {
                val dm = resources.displayMetrics
                val winList = try { windows } catch (_: Throwable) { emptyList() }
                val rects = extractImeCandidateRects(winList, dm.heightPixels.coerceAtLeast(1))
                val eval = ImeWindowClassifier.evaluate(
                    rects, dm.heightPixels.coerceAtLeast(1), dm.density
                )
                if (!eval.visible && _isInputSessionActive.value) {
                    inspectInputAndKeyboardStateSafe()
                } else if (eval.visible && eval.imeTopPx != _keyboardTopPx.value) {
                    _keyboardTopPx.value = eval.imeTopPx
                }
            } catch (_: Throwable) {}
            if (_isInputSessionActive.value || _keyboardTopPx.value > 0) {
                mainHandler.postDelayed(this, 260L)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        CrashGuard.install(this)
        try {
            DictationVault.init(this)
        } catch (_: Throwable) {}
        instance = this
        _serviceConnected.value = true
        inspectInputAndKeyboardStateSafe()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        try {
            val pkg = event.packageName?.toString() ?: ""
            if (pkg == packageName) return

            when (event.eventType) {
                AccessibilityEvent.TYPE_VIEW_FOCUSED,
                AccessibilityEvent.TYPE_VIEW_CLICKED,
                AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED,
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                    val src = try { event.source } catch (_: Throwable) { null }
                    if (AccessibilityFieldClassifier.isRestrictedBankingPackage(pkg) ||
                        (src != null && isSensitiveNodeSafe(src))
                    ) {
                        cachedEditableNode = null
                        cachedTimestampMs = 0L
                    } else if (src != null && isValidTarget(src)) {
                        cachedEditableNode = src
                        cachedTimestampMs = System.currentTimeMillis()
                    }
                    scheduleInspect(withFollowUps = event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED)
                }
                AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                    if (AccessibilityFieldClassifier.isRestrictedBankingPackage(pkg)) {
                        cachedEditableNode = null
                        cachedTimestampMs = 0L
                    }
                    mainHandler.removeCallbacks(inspectRunnable)
                    mainHandler.post(inspectRunnable)
                    schedulePostAnimationFollowUps()
                }
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                    if (AccessibilityFieldClassifier.isRestrictedBankingPackage(pkg)) {
                        cachedEditableNode = null
                        cachedTimestampMs = 0L
                    }
                    scheduleInspect(withFollowUps = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
                }
            }
        } catch (_: Throwable) {}
    }

    private fun scheduleInspect(withFollowUps: Boolean = false) {
        mainHandler.removeCallbacks(inspectRunnable)
        mainHandler.post(inspectRunnable)
        if (withFollowUps) {
            schedulePostAnimationFollowUps()
        }
    }

    private fun schedulePostAnimationFollowUps() {
        mainHandler.removeCallbacks(followUp180Runnable)
        mainHandler.removeCallbacks(followUp340Runnable)
        mainHandler.postDelayed(followUp180Runnable, 180L)
        mainHandler.postDelayed(followUp340Runnable, 340L)
    }

    private fun inspectInputAndKeyboardStateSafe() {
        try {
            inspectInputAndKeyboardState()
        } catch (t: Throwable) {
            CrashGuard.record(this, "Accessibility.inspect", t)
        }
    }

    private fun extractImeCandidateRects(
        winList: List<AccessibilityWindowInfo>,
        screenHeightPx: Int
    ): List<ImeWindowClassifier.ImeWindowRect> {
        val result = ArrayList<ImeWindowClassifier.ImeWindowRect>(4)
        for (w in winList) {
            try {
                if (w.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
                val rect = Rect()
                w.getBoundsInScreen(rect)
                val h = rect.height()
                if (h <= 0) continue

                // If Samsung wraps the IME in a fullscreen transparent window (height >= 85% screen),
                // inspect visible root children to locate the actual bottom keyboard surface!
                if (screenHeightPx > 0 && h >= (screenHeightPx * 0.82f)) {
                    val root = try { w.root } catch (_: Throwable) { null }
                    if (root != null) {
                        val childCount = root.childCount.coerceAtMost(12)
                        for (i in 0 until childCount) {
                            val ch = try { root.getChild(i) } catch (_: Throwable) { null } ?: continue
                            try {
                                if (!ch.isVisibleToUser) continue
                                val cr = Rect()
                                ch.getBoundsInScreen(cr)
                                if (cr.height() > 0 && cr.height() < (screenHeightPx * 0.80f)) {
                                    result.add(ImeWindowClassifier.ImeWindowRect(cr.top, cr.bottom, cr.height()))
                                }
                            } catch (_: Throwable) {}
                        }
                    }
                } else {
                    result.add(ImeWindowClassifier.ImeWindowRect(rect.top, rect.bottom, h))
                }
            } catch (_: Throwable) {}
        }
        return result
    }

    private fun inspectInputAndKeyboardState() {
        val dm = resources.displayMetrics
        var screenHeightPx = dm.heightPixels.coerceAtLeast(1)
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                val wm = getSystemService(android.view.WindowManager::class.java)
                val h = wm?.currentWindowMetrics?.bounds?.height() ?: 0
                if (h > 0) screenHeightPx = h
            } catch (_: Throwable) {}
        }
        val density = dm.density

        val winList = try { windows } catch (_: Throwable) { emptyList() }
        var activeAppPkg = ""
        for (w in winList) {
            try {
                if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION && w.isActive) {
                    activeAppPkg = w.root?.packageName?.toString() ?: ""
                }
            } catch (_: Throwable) {}
        }

        val imeRects = extractImeCandidateRects(winList, screenHeightPx)
        val imeEval = ImeWindowClassifier.evaluate(imeRects, screenHeightPx, density)
        val imeVisible = imeEval.visible
        val imeTop = imeEval.imeTopPx

        // Inspect raw focused node BEFORE sensitive filtering so password/OTP/numeric fields
        // cannot leak visibility when the soft keyboard (IME) is open!
        val rawFocused = findRawFocusedNode(winList)
        val focusedPkg = try { rawFocused?.packageName?.toString() ?: "" } catch (_: Throwable) { "" }
        val effectivePkg = activeAppPkg.ifBlank { focusedPkg }
        val inOwnApp = effectivePkg == packageName

        val inBankingApp = !inOwnApp && (
            AccessibilityFieldClassifier.isRestrictedBankingPackage(activeAppPkg) ||
                AccessibilityFieldClassifier.isRestrictedBankingPackage(focusedPkg)
            )
        val isSensitiveNode = !inOwnApp && rawFocused != null && isSensitiveNodeSafe(rawFocused)
        val sensitiveContext = inBankingApp || isSensitiveNode

        val liveEditable = if (!inOwnApp && !sensitiveContext) {
            if (rawFocused != null && isValidTarget(rawFocused)) {
                rawFocused
            } else {
                findLiveFocusedEditable(winList)
            }
        } else {
            null
        }

        if (sensitiveContext) {
            cachedEditableNode = null
            cachedTimestampMs = 0L
        } else if (liveEditable != null) {
            cachedEditableNode = liveEditable
            cachedTimestampMs = System.currentTimeMillis()
        }

        val searchFocused = !inOwnApp && !sensitiveContext && imeVisible && liveEditable != null &&
            isSearchNodeSafe(liveEditable, effectivePkg)

        // Strict Wispr Flow behavior: bubble ONLY shows while the real soft keyboard is open!
        // Lowering the keyboard hides the bubble immediately even if a blinking cursor remains.
        val inputActive = !inOwnApp && !sensitiveContext && imeVisible

        _currentTargetPackage.value = if (inOwnApp) "" else effectivePkg
        _isInRestrictedBankingApp.value = inBankingApp
        _isSensitiveContext.value = sensitiveContext
        _isSearchFieldFocused.value = searchFocused
        _keyboardTopPx.value = if (imeVisible) imeTop else 0
        if (_isInputSessionActive.value != inputActive) {
            Log.i("SawtBubble", "inputActive=$inputActive pkg=$effectivePkg t=${System.currentTimeMillis()}")
        }
        _isInputSessionActive.value = inputActive

        // Manage active-only watchdog (runs ONLY while IME is open; stops instantly when dismissed)
        mainHandler.removeCallbacks(imeDismissWatchdog)
        if (imeVisible) {
            mainHandler.postDelayed(imeDismissWatchdog, 260L)
        }

        // Gently start overlay in SPECIAL_USE mode ONLY when not in sensitive context AND not snoozed
        val now = System.currentTimeMillis()
        if (
            inputActive &&
            !sensitiveContext &&
            !DictationVault.isSnoozed(this, now) &&
            !FloatingPillService.running.value &&
            Settings.canDrawOverlays(this) &&
            (now - lastAutoStartAttemptMs) > 1_500L
        ) {
            lastAutoStartAttemptMs = now
            FloatingPillService.startOverlayOnly(this)
        }
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        clearServiceState()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clearServiceState()
        super.onDestroy()
    }

    private fun clearServiceState() {
        mainHandler.removeCallbacks(inspectRunnable)
        mainHandler.removeCallbacks(followUp180Runnable)
        mainHandler.removeCallbacks(followUp340Runnable)
        mainHandler.removeCallbacks(imeDismissWatchdog)
        cachedEditableNode = null
        cachedTimestampMs = 0L
        if (instance === this) {
            instance = null
            _serviceConnected.value = false
            _isInputSessionActive.value = false
            _keyboardTopPx.value = 0
            _isSensitiveContext.value = false
            _isInRestrictedBankingApp.value = false
            _isSearchFieldFocused.value = false
        }
    }

    private fun findRawFocusedNode(
        knownWindows: List<AccessibilityWindowInfo>? = null
    ): AccessibilityNodeInfo? {
        try {
            val direct = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (direct != null && direct.isVisibleToUser && direct.packageName?.toString() != packageName) {
                return direct
            }
        } catch (_: Throwable) {}

        val winList = knownWindows ?: try { windows } catch (_: Throwable) { emptyList() }
        for (window in winList) {
            try {
                if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val root = window.root ?: continue
                if (root.packageName?.toString() == packageName) continue
                val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                if (focused != null && focused.isVisibleToUser) return focused
            } catch (_: Throwable) {}
        }
        return null
    }

    private fun isSensitiveNodeSafe(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        return try {
            val hint = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString() else null
            AccessibilityFieldClassifier.isSensitiveField(
                isPassword = node.isPassword,
                inputType = node.inputType,
                viewIdResourceName = node.viewIdResourceName,
                hintText = hint,
                contentDescription = node.contentDescription?.toString(),
                className = node.className?.toString()
            )
        } catch (_: Throwable) {
            false
        }
    }

    private fun isSearchNodeSafe(node: AccessibilityNodeInfo?, pkg: String): Boolean {
        if (node == null) return false
        return try {
            val hint = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString() else null
            val imeLabel = if (Build.VERSION.SDK_INT >= 30) {
                node.actionList
                    ?.firstOrNull { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id }
                    ?.label
                    ?.toString()
            } else {
                null
            }
            AccessibilityFieldClassifier.isSearchField(
                inputType = node.inputType,
                viewIdResourceName = node.viewIdResourceName,
                hintText = hint,
                contentDescription = node.contentDescription?.toString(),
                className = node.className?.toString(),
                packageName = pkg.ifBlank { node.packageName?.toString() },
                imeActionLabel = imeLabel
            )
        } catch (_: Throwable) {
            false
        }
    }

    private fun isValidTarget(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        return try {
            if (!node.isEditable || node.isPassword) return false
            val pkg = node.packageName?.toString() ?: ""
            if (pkg == packageName) return false
            if (AccessibilityFieldClassifier.isRestrictedBankingPackage(pkg)) return false
            if (isSensitiveNodeSafe(node)) return false
            node.isVisibleToUser
        } catch (_: Throwable) {
            false
        }
    }

    private fun findLiveFocusedEditable(
        knownWindows: List<AccessibilityWindowInfo>? = null
    ): AccessibilityNodeInfo? {
        try {
            val direct = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (isValidTarget(direct)) return direct
        } catch (_: Throwable) {}

        val winList = knownWindows ?: try { windows } catch (_: Throwable) { emptyList() }
        for (window in winList) {
            try {
                if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val root = window.root ?: continue
                if (root.packageName?.toString() == packageName) continue
                val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                if (isValidTarget(focused)) return focused
            } catch (_: Throwable) {}
        }

        for (window in winList) {
            try {
                if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val root = window.root ?: continue
                if (root.packageName?.toString() == packageName) continue
                val found = findEditableRecursive(root, 0)
                if (found != null) return found
            } catch (_: Throwable) {}
        }
        return null
    }

    private fun findEditableRecursive(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > 16) return null
        return try {
            if (node.isFocused && isValidTarget(node)) return node
            val count = node.childCount.coerceAtMost(40)
            for (i in 0 until count) {
                val child = node.getChild(i) ?: continue
                val hit = findEditableRecursive(child, depth + 1)
                if (hit != null) return hit
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveTargetEditable(): AccessibilityNodeInfo? {
        val live = findLiveFocusedEditable()
        if (live != null) {
            cachedEditableNode = live
            cachedTimestampMs = System.currentTimeMillis()
            return live
        }
        val cached = cachedEditableNode
        if (cached != null && (System.currentTimeMillis() - cachedTimestampMs) <= 90_000L) {
            return try {
                if (cached.refresh() && isValidTarget(cached)) cached else null
            } catch (_: Throwable) {
                null
            }
        }
        return null
    }

    private fun readFocusedNodeText(): String? {
        val node = resolveTargetEditable() ?: return null
        try { node.refresh() } catch (_: Throwable) {}
        if (node.isPassword) return null
        val raw = node.text?.toString() ?: return null
        val hintText = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString() else null
        val isShowingHint = if (Build.VERSION.SDK_INT >= 26) node.isShowingHintText else false
        return if (isShowingHint || (hintText != null && raw == hintText)) "" else raw
    }

    private fun insertIntoFocusedNode(
        insertText: String,
        paragraphBreakBefore: Boolean = false
    ): Boolean {
        val node = resolveTargetEditable() ?: return false
        try { node.refresh() } catch (_: Throwable) {}

        val rawExisting = node.text?.toString() ?: ""
        val hintText = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString() else null
        val isShowingHint = if (Build.VERSION.SDK_INT >= 26) node.isShowingHintText else false
        val existing = if (isShowingHint || (hintText != null && rawExisting == hintText)) "" else rawExisting

        lastPreviousText = existing

        val selStart = if (node.textSelectionStart >= 0) {
            node.textSelectionStart.coerceIn(0, existing.length)
        } else {
            existing.length
        }
        val selEnd = if (node.textSelectionEnd >= selStart) {
            node.textSelectionEnd.coerceIn(selStart, existing.length)
        } else {
            selStart
        }

        // Round 4: a deduped burst appended at the end of a non-empty field
        // gets a blank line before it (new paragraph), not a single space.
        val payload = when {
            paragraphBreakBefore && selStart > 0 && selStart >= existing.length -> when {
                existing.endsWith("\n\n") -> insertText
                existing.endsWith("\n") -> "\n$insertText"
                else -> "\n\n$insertText"
            }
            selStart > 0 && !existing[selStart - 1].isWhitespace() -> " $insertText"
            else -> insertText
        }
        lastInsertedPayload = payload
        val combined = existing.substring(0, selStart) + payload + existing.substring(selEnd)

        if (!node.isFocused) {
            try { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) } catch (_: Throwable) {}
        }

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, combined)
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            val pos = (selStart + payload.length).coerceAtMost(combined.length)
            val cursorArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, pos)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, pos)
            }
            try { node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, cursorArgs) } catch (_: Throwable) {}
            return true
        }

        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val prevClip = try { cm.primaryClip } catch (_: Throwable) { null }
        cm.setPrimaryClip(ClipData.newPlainText("Sawt Flow", payload))
        val pasted = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        if (pasted && prevClip != null) {
            mainHandler.postDelayed({
                try { cm.setPrimaryClip(prevClip) } catch (_: Throwable) {}
            }, 350L)
        }
        return pasted
    }

    private fun restorePreviousText(previous: String, insertedPayload: String?): Boolean {
        val node = resolveTargetEditable() ?: return false
        try { node.refresh() } catch (_: Throwable) {}
        if (!node.isFocused) {
            try { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) } catch (_: Throwable) {}
        }

        // 1. Primary path: direct ACTION_SET_TEXT back to exact pre-dictation text
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, previous)
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            val pos = previous.length
            val cursorArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, pos)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, pos)
            }
            try { node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, cursorArgs) } catch (_: Throwable) {}
            return true
        }

        // 2. Fallback for WebViews / custom editors that required ACTION_PASTE:
        // Select the newly inserted trailing span (or full field if previous was empty) and CUT it!
        val current = node.text?.toString() ?: ""
        if (current.isNotEmpty()) {
            val cutStart = if (previous.isEmpty()) {
                0
            } else if (!insertedPayload.isNullOrEmpty() && current.endsWith(insertedPayload)) {
                (current.length - insertedPayload.length).coerceAtLeast(0)
            } else {
                previous.length.coerceAtMost(current.length)
            }
            val selArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cutStart)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, current.length)
            }
            if (node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val prevClip = try { cm.primaryClip } catch (_: Throwable) { null }
                val cutOk = node.performAction(AccessibilityNodeInfo.ACTION_CUT)
                if (cutOk && prevClip != null) {
                    mainHandler.postDelayed({
                        try { cm.setPrimaryClip(prevClip) } catch (_: Throwable) {}
                    }, 350L)
                }
                if (cutOk) return true
            }
        }
        return false
    }
}
