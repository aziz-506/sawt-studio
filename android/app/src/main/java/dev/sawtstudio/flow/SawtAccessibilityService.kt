package dev.sawtstudio.flow

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Reliable Accessibility text-insertion bridge modeled on Wispr Flow Android:
 * - Continuously tracks the last focused editable node across apps (WhatsApp, X, Chrome, Telegram, Notes)
 *   so tapping our floating overlay NEVER loses the target text field.
 * - Skips our own package, keyboards (IME windows), and password fields.
 * - Supports instant cursor-aware ACTION_SET_TEXT with ACTION_PASTE fallback for WebViews/search bars.
 * - Snapshots exact prior text BEFORE inserting so 1-tap Undo always restores cleanly.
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

        fun isEnabled(context: Context? = null): Boolean {
            if (instance != null) return true
            if (context == null) return false
            return try {
                val enabled = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ) ?: return false
                enabled.contains(context.packageName) && enabled.contains("SawtAccessibilityService")
            } catch (_: Exception) {
                false
            }
        }

        /**
         * Inserts text directly into the currently focused editable field.
         * Returns `true` ONLY when text was genuinely inserted into an active text field;
         * returns `false` (and copies to clipboard) when no text field is active or Accessibility is off,
         * so FloatingPillService can display the Wispr-style temporary copy card!
         */
        fun insertTextIntoActiveField(context: Context, textToInsert: String): Boolean {
            val svc = instance
            if (svc != null) {
                val ok = svc.insertIntoFocusedNode(textToInsert)
                if (ok) return true
            }
            copyToClipboard(context, textToInsert)
            return false
        }

        fun undoLastInsertion(): Boolean {
            val svc = instance ?: return false
            val prev = lastPreviousText ?: return false
            return svc.restorePreviousText(prev)
        }

        fun copyToClipboard(context: Context, text: String) {
            try {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Sawt Flow", text))
            } catch (_: Exception) {}
        }
    }

    @Volatile
    private var cachedEditableNode: AccessibilityNodeInfo? = null

    @Volatile
    private var cachedTimestampMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _serviceConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: ""
        if (pkg == packageName) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                val src = event.source ?: return
                if (src.isEditable && !src.isPassword) {
                    cachedEditableNode = src
                    cachedTimestampMs = System.currentTimeMillis()
                }
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                // Keep searching fresh focus when user switches apps
                val live = findLiveFocusedEditable()
                if (live != null) {
                    cachedEditableNode = live
                    cachedTimestampMs = System.currentTimeMillis()
                }
            }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) {
            instance = null
            _serviceConnected.value = false
        }
        cachedEditableNode = null
    }

    private fun isValidTarget(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        if (!node.isEditable || node.isPassword) return false
        val pkg = node.packageName?.toString() ?: ""
        if (pkg == packageName) return false
        return node.isVisibleToUser
    }

    private fun findLiveFocusedEditable(): AccessibilityNodeInfo? {
        // 1. Check active window directly
        val direct = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (isValidTarget(direct)) return direct

        // 2. Scan all interactive application windows (skips IME keyboard & our overlay!)
        val winList = try { windows } catch (_: Exception) { emptyList() }
        for (window in winList) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = window.root ?: continue
            if (root.packageName?.toString() == packageName) continue
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (isValidTarget(focused)) return focused
        }

        // 3. Fallback: deep-scan active application window for any currently focused editable node
        for (window in winList) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = window.root ?: continue
            if (root.packageName?.toString() == packageName) continue
            val found = findEditableRecursive(root, 0)
            if (found != null) return found
        }
        return null
    }

    private fun findEditableRecursive(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > 18) return null
        if (node.isFocused && isValidTarget(node)) return node
        val count = node.childCount
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            val hit = findEditableRecursive(child, depth + 1)
            if (hit != null) return hit
        }
        return null
    }

    private fun resolveTargetEditable(): AccessibilityNodeInfo? {
        val live = findLiveFocusedEditable()
        if (live != null) {
            cachedEditableNode = live
            cachedTimestampMs = System.currentTimeMillis()
            return live
        }
        // Only fall back to cached node if interacted with recently (<= 90 seconds) and still visible/attached
        val cached = cachedEditableNode
        if (cached != null && (System.currentTimeMillis() - cachedTimestampMs) <= 90_000L) {
            if (cached.refresh() && isValidTarget(cached)) {
                return cached
            }
        }
        return null
    }

    private fun insertIntoFocusedNode(insertText: String): Boolean {
        val node = resolveTargetEditable() ?: return false
        node.refresh()

        val rawExisting = node.text?.toString() ?: ""
        val hintText = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString() else null
        val isShowingHint = if (Build.VERSION.SDK_INT >= 26) node.isShowingHintText else false
        val existing = if (isShowingHint || (hintText != null && rawExisting == hintText)) "" else rawExisting

        // Snapshot exact previous text BEFORE inserting so 1-tap Undo restores cleanly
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

        // Ensure focus is active on the target node
        if (!node.isFocused) {
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        }

        // Primary path: direct ACTION_SET_TEXT
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, combined)
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            val pos = (selStart + payload.length).coerceAtMost(combined.length)
            val cursorArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, pos)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, pos)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, cursorArgs)
            return true
        }

        // Secondary path: Clipboard + ACTION_PASTE (essential for Chrome address bar / WebViews / X compose)
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val prevClip = cm.primaryClip
        cm.setPrimaryClip(ClipData.newPlainText("Sawt Flow", payload))
        val pasted = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        if (pasted && prevClip != null) {
            // Preserve user's original clipboard after paste completes
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                try { cm.setPrimaryClip(prevClip) } catch (_: Exception) {}
            }, 350L)
        }
        return pasted
    }

    private fun restorePreviousText(previous: String): Boolean {
        val node = resolveTargetEditable() ?: return false
        node.refresh()
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, previous)
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            val pos = previous.length
            val cursorArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, pos)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, pos)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, cursorArgs)
            return true
        }
        return false
    }
}
