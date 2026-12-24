package dev.sawtstudio.flow

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Hardened Wispr-Flow-style Accessibility Engine for Android 8–15:
 * 1. Detects immediately when the user taps ANY text field or search bar (WhatsApp, TikTok,
 *    Chrome, X, Telegram, Notes) or opens the keyboard, emitting `isInputSessionActive` and
 *    exact `keyboardTopPx`.
 * 2. Caches the focused editable node so tapping the floating Liquid Glass bubble never loses focus.
 * 3. Inserts dictated text directly via ACTION_SET_TEXT with Clipboard+ACTION_PASTE fallback
 *    (restoring previous clipboard) and 1-tap Undo.
 * 4. Every window/node call is Throwable-guarded so stale WhatsApp/TikTok views can NEVER crash the app.
 */
class SawtAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: SawtAccessibilityService? = null
            private set

        @Volatile
        private var lastPreviousText: String? = null

        private val _serviceConnected = MutableStateFlow(false)
        val serviceConnected: StateFlow<Boolean> = _serviceConnected

        private val _isInputSessionActive = MutableStateFlow(false)
        val isInputSessionActive: StateFlow<Boolean> = _isInputSessionActive

        private val _keyboardTopPx = MutableStateFlow(0)
        val keyboardTopPx: StateFlow<Int> = _keyboardTopPx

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

        fun insertTextIntoActiveField(context: Context, textToInsert: String): Boolean {
            val svc = instance
            if (svc != null) {
                val ok = try {
                    svc.insertIntoFocusedNode(textToInsert)
                } catch (t: Throwable) {
                    CrashGuard.record(context, "Accessibility.insert", t)
                    false
                }
                if (ok) return true
            }
            copyToClipboard(context, textToInsert)
            return false
        }

        fun undoLastInsertion(): Boolean {
            val svc = instance ?: return false
            val prev = lastPreviousText ?: return false
            return try {
                svc.restorePreviousText(prev)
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

    override fun onServiceConnected() {
        super.onServiceConnected()
        CrashGuard.install(this)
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
                    if (src != null && isValidTarget(src)) {
                        cachedEditableNode = src
                        cachedTimestampMs = System.currentTimeMillis()
                    }
                    scheduleInspect()
                }
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
                AccessibilityEvent.TYPE_WINDOWS_CHANGED,
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                    scheduleInspect()
                }
            }
        } catch (_: Throwable) {}
    }

    private fun scheduleInspect() {
        mainHandler.removeCallbacks(inspectRunnable)
        mainHandler.postDelayed(inspectRunnable, 90L)
    }

    private fun inspectInputAndKeyboardStateSafe() {
        try {
            inspectInputAndKeyboardState()
        } catch (t: Throwable) {
            CrashGuard.record(this, "Accessibility.inspect", t)
        }
    }

    private fun inspectInputAndKeyboardState() {
        val winList = try { windows } catch (_: Throwable) { emptyList() }
        var imeTop = 0
        var imeVisible = false
        var activeAppPkg = ""

        for (w in winList) {
            try {
                if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                    val rect = Rect()
                    w.getBoundsInScreen(rect)
                    if (rect.height() > 120 && rect.top > 100) {
                        imeVisible = true
                        imeTop = rect.top
                    }
                } else if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION && w.isActive) {
                    activeAppPkg = w.root?.packageName?.toString() ?: ""
                }
            } catch (_: Throwable) {}
        }

        val liveEditable = findLiveFocusedEditable()
        if (liveEditable != null) {
            cachedEditableNode = liveEditable
            cachedTimestampMs = System.currentTimeMillis()
        }

        val inOwnApp = activeAppPkg == packageName
        val inputActive = !inOwnApp && (imeVisible || liveEditable != null)

        _keyboardTopPx.value = if (imeVisible) imeTop else 0
        _isInputSessionActive.value = inputActive

        // Gently start overlay in SPECIAL_USE mode (never MICROPHONE from background on Android 14/15!)
        val now = System.currentTimeMillis()
        if (
            inputActive &&
            !FloatingPillService.running.value &&
            Settings.canDrawOverlays(this) &&
            (now - lastAutoStartAttemptMs) > 10_000L
        ) {
            lastAutoStartAttemptMs = now
            FloatingPillService.startOverlayOnly(this)
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacks(inspectRunnable)
        if (instance === this) {
            instance = null
            _serviceConnected.value = false
            _isInputSessionActive.value = false
            _keyboardTopPx.value = 0
        }
        cachedEditableNode = null
    }

    private fun isValidTarget(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        return try {
            if (!node.isEditable || node.isPassword) return false
            val pkg = node.packageName?.toString() ?: ""
            if (pkg == packageName) return false
            node.isVisibleToUser
        } catch (_: Throwable) {
            false
        }
    }

    private fun findLiveFocusedEditable(): AccessibilityNodeInfo? {
        try {
            val direct = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (isValidTarget(direct)) return direct
        } catch (_: Throwable) {}

        val winList = try { windows } catch (_: Throwable) { emptyList() }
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

    private fun insertIntoFocusedNode(insertText: String): Boolean {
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

        val needSpaceBefore = selStart > 0 && !existing[selStart - 1].isWhitespace()
        val payload = if (needSpaceBefore) " $insertText" else insertText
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

    private fun restorePreviousText(previous: String): Boolean {
        val node = resolveTargetEditable() ?: return false
        try { node.refresh() } catch (_: Throwable) {}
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
        return false
    }
}
