package com.example.floatingball

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

class ScreenReaderService : AccessibilityService() {

    companion object {
        var instance: ScreenReaderService? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Live reading is performed on-demand via getAppRoot()
    }

    private fun getAppRoot(): AccessibilityNodeInfo? {
        try {
            val winList = windows
            if (!winList.isNullOrEmpty()) {
                for (win in winList) {
                    if (win.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                        val r = win.root
                        val pkg = r?.packageName?.toString().orEmpty()
                        if (r != null && pkg != packageName && !pkg.contains("inputmethod")) {
                            return r
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return rootInActiveWindow
    }

    fun getLastIncomingMessage(): String {
        val root = getAppRoot() ?: return ""
        val texts = mutableListOf<String>()
        collectReadableText(root, texts)
        val filtered = texts.filter { t ->
            val clean = t.trim()
            clean.length > 2 &&
                !clean.matches(Regex("^\\d{1,2}:\\d{2}(\\s?[ap]m)?$", RegexOption.IGNORE_CASE)) &&
                !clean.equals("Type a message", ignoreCase = true) &&
                !clean.equals("Message", ignoreCase = true)
        }
        return filtered.takeLast(3).joinToString("\n")
    }

    private fun collectReadableText(node: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (node == null) return
        val isInput = node.isEditable || node.className?.toString()?.contains("EditText") == true
        if (!isInput && !node.text.isNullOrBlank()) {
            out.add(node.text.toString())
        }
        for (i in 0 until node.childCount) {
            collectReadableText(node.getChild(i), out)
        }
    }

    fun getActiveInputText(): String {
        val root = getAppRoot() ?: return ""
        val inputNode = findEditableNode(root) ?: return ""
        return inputNode.text?.toString().orEmpty()
    }

    fun pasteIntoActiveInput(newText: String): Boolean {
        val root = getAppRoot()
        val inputNode = if (root != null) findEditableNode(root) else null
        if (inputNode != null) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
            }
            val ok = inputNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (ok) return true
        }
        // Fallback: copy to clipboard so user can paste with 1 tap
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("AI Typing Ball", newText))
        return false
    }

    private fun findEditableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable || node.className?.toString()?.contains("EditText") == true) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findEditableNode(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        instance = null
    }
}
