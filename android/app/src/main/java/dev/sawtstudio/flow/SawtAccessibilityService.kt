package dev.sawtstudio.flow

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Tracks the currently focused editable field across all Android apps (WhatsApp, X, Notes, Chrome),
 * snapshots the prior field text BEFORE inserting transcribed Arabic/English speech,
 * and supports instant 1-tap Undo back to the exact previous text!
 */
class SawtAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: SawtAccessibilityService? = null
            private set

        @Volatile
        private var lastPreviousText: String? = null

        fun isEnabled(): Boolean = instance != null

        fun insertTextIntoActiveField(context: Context, textToInsert: String): Boolean {
            val svc = instance
            if (svc != null) {
                val ok = svc.insertIntoFocusedNode(textToInsert)
                if (ok) return true
            }
            // Fallback: copy cleanly to clipboard so the user never loses text
            copyToClipboard(context, textToInsert)
            return false
        }

        fun undoLastInsertion(): Boolean {
            val svc = instance ?: return false
            val prev = lastPreviousText ?: return false
            return svc.restorePreviousText(prev)
        }

        fun copyToClipboard(context: Context, text: String) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Sawt Flow", text))
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Focus lookup is performed on-demand via findFocus(FOCUS_INPUT) so nodes never go stale.
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
    }

    private fun findFocusedEditable(): AccessibilityNodeInfo? {
        val direct = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (direct != null && direct.isEditable) return direct
        for (window in windows) {
            val root = window.root ?: continue
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null && focused.isEditable) return focused
        }
        return null
    }

    private fun insertIntoFocusedNode(insertText: String): Boolean {
        val node = findFocusedEditable() ?: return false
        val rawExisting = node.text?.toString() ?: ""
        val hintText = if (android.os.Build.VERSION.SDK_INT >= 26) node.hintText?.toString() else null
        val existing = if (hintText != null && rawExisting == hintText) "" else rawExisting

        // Snapshot exact previous text BEFORE inserting so 1-tap Undo always restores cleanly
        lastPreviousText = existing

        val selStart = node.textSelectionStart.coerceIn(0, existing.length)
        val selEnd = node.textSelectionEnd.coerceIn(selStart, existing.length)
        val needSpaceBefore = selStart > 0 && !existing[selStart - 1].isWhitespace()
        val payload = if (needSpaceBefore) " $insertText" else insertText
        val combined = existing.substring(0, selStart) + payload + existing.substring(selEnd)

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, combined)
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            val cursorArgs = Bundle().apply {
                val pos = (selStart + payload.length).coerceAtMost(combined.length)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, pos)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, pos)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, cursorArgs)
            return true
        }

        // Fallback via clipboard + ACTION_PASTE (helps inside WebView / custom editors)
        copyToClipboard(this, payload)
        return node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    private fun restorePreviousText(previous: String): Boolean {
        val node = findFocusedEditable() ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, previous)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }
}
