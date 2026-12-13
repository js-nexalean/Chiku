package com.example.floatingball

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

class ScreenReaderService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: ScreenReaderService? = null
    }

    private class Line(val text: String, val mine: Boolean)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Screen on-demand padhi jati hai, yahan kuch nahi karna.
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
    }

    /** Dusri app ki windows (apni overlay aur keyboard ko chhodkar). */
    private fun candidateRoots(): List<AccessibilityNodeInfo> {
        val list = mutableListOf<AccessibilityNodeInfo>()
        try {
            rootInActiveWindow?.let {
                if (it.packageName?.toString() != packageName) list.add(it)
            }
        } catch (_: Exception) {}
        try {
            for (w in windows) {
                if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val r = w.root ?: continue
                if (r.packageName?.toString() == packageName) continue
                if (list.none { it.windowId == r.windowId }) list.add(r)
            }
        } catch (_: Exception) {}
        return list
    }

    private fun isEditableNode(n: AccessibilityNodeInfo): Boolean =
        n.isEditable || n.className?.toString()?.contains("EditText") == true

    private fun focusedEditable(): AccessibilityNodeInfo? {
        val roots = candidateRoots()
        for (r in roots) {
            val f = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (f != null && isEditableNode(f)) return f
        }
        for (r in roots) {
            val e = findEditableNode(r, 0)
            if (e != null) return e
        }
        return null
    }

    private fun findEditableNode(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (node == null || depth > 60) return null
        if (isEditableNode(node)) return node
        for (i in 0 until node.childCount) {
            val found = findEditableNode(node.getChild(i), depth + 1)
            if (found != null) return found
        }
        return null
    }

    /** Typing box ka asli text. Khali box ka hint ("Type a message") nahi lete. */
    fun getActiveInputText(): String {
        val n = focusedEditable() ?: return ""
        if (n.isShowingHintText) return ""
        return n.text?.toString().orEmpty()
    }

    fun pasteIntoActiveInput(newText: String): Boolean {
        val n = focusedEditable()
        if (n != null) {
            n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
            }
            if (n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                val sel = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, newText.length)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, newText.length)
                }
                n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
                return true
            }
        }
        copyToClipboard(newText)
        return false
    }

    fun copyToClipboard(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("AI Typing Ball", text))
    }

    /**
     * Screen par dikh rahi chat ke aakhri messages.
     * Bubble ka left/right position dekhkar "THEM:" (samne wala) aur "ME:" (aap) lagata hai.
     */
    fun getRecentConversation(): String {
        val root = candidateRoots().firstOrNull() ?: return ""
        val sw = resources.displayMetrics.widthPixels
        val lines = mutableListOf<Line>()
        collectLines(root, lines, sw, 0)

        val deduped = mutableListOf<Line>()
        for (l in lines) {
            if (deduped.isEmpty() || deduped.last().text != l.text) deduped.add(l)
        }
        val last = deduped.takeLast(8)
        return last.joinToString("\n") { (if (it.mine) "ME: " else "THEM: ") + it.text }.takeLast(1500)
    }

    private fun collectLines(node: AccessibilityNodeInfo?, out: MutableList<Line>, sw: Int, depth: Int) {
        if (node == null || depth > 60) return
        val t = node.text?.toString()?.trim().orEmpty()
        if (t.length > 1 && !isEditableNode(node) && !node.isShowingHintText &&
            node.isVisibleToUser && !isNoise(t)
        ) {
            val r = Rect()
            node.getBoundsInScreen(r)
            val mine = (sw - r.right) < r.left
            out.add(Line(t.take(400), mine))
        }
        for (i in 0 until node.childCount) {
            collectLines(node.getChild(i), out, sw, depth + 1)
        }
    }

    private val timeRegex = Regex("^\\d{1,2}[:.]\\d{2}(\\s?[ap]\\.?m\\.?)?$", RegexOption.IGNORE_CASE)
    private val noiseWords = setOf(
        "type a message", "message", "today", "yesterday", "online", "typing...", "typing…"
    )

    private fun isNoise(t: String): Boolean =
        timeRegex.matches(t) || noiseWords.contains(t.lowercase())
}
