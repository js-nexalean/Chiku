package com.example.floatingball

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** Text found under a screen point, plus where it sits on screen (for drawing the translation in place). */
class TextHit(val text: String, val bounds: Rect, val pkg: String)

class ScreenReaderService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: ScreenReaderService? = null

        /** Called on the main thread: (package, scrolled). Used to remove the inline translation. */
        @Volatile
        var onScreenChanged: ((String, Boolean) -> Unit)? = null
    }

    private class Line(val text: String, val mine: Boolean)

    // The text field the user touched / typed in most recently (fixes Gmail "To" vs body confusion)
    private var lastEditable: AccessibilityNodeInfo? = null
    private var lastEditableTime = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        if (event.packageName?.toString() == packageName) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_SCROLLED ->
                onScreenChanged?.invoke(event.packageName?.toString().orEmpty(), true)
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ->
                onScreenChanged?.invoke(event.packageName?.toString().orEmpty(), false)
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> {
                val src = event.source ?: return
                if (isEditableNode(src)) {
                    lastEditable = src
                    lastEditableTime = SystemClock.uptimeMillis()
                }
            }
        }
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

    // ------------------------------------------------------------ windows / nodes

    /** Other apps' windows (our overlay and the keyboard are skipped). */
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

    private fun collectEditables(node: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, depth: Int) {
        if (node == null || depth > 60) return
        if (isEditableNode(node)) out.add(node)
        for (i in 0 until node.childCount) collectEditables(node.getChild(i), out, depth + 1)
    }

    private fun area(n: AccessibilityNodeInfo): Long {
        val r = Rect()
        n.getBoundsInScreen(r)
        return r.width().toLong() * r.height().toLong()
    }

    private fun freshLastEditable(roots: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val n = lastEditable ?: return null
        if (SystemClock.uptimeMillis() - lastEditableTime > 2 * 60_000) return null
        return try {
            if (n.refresh() && n.isVisibleToUser &&
                roots.any { it.packageName == n.packageName }
            ) n else null
        } catch (_: Exception) {
            null
        }
    }

    /** The text box the user is actually writing in. */
    private fun focusedEditable(): AccessibilityNodeInfo? {
        val roots = candidateRoots()
        var focused: AccessibilityNodeInfo? = null
        for (r in roots) {
            val f = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (f != null && isEditableNode(f)) { focused = f; break }
        }
        val last = freshLastEditable(roots)
        if (last != null && (last.isFocused || focused == null)) return last
        if (focused != null) return focused

        val all = mutableListOf<AccessibilityNodeInfo>()
        roots.forEach { collectEditables(it, all, 0) }
        val visible = all.filter { it.isVisibleToUser }
        // Largest box = message / email body (not the small "To" / "Subject" fields)
        return visible.maxByOrNull { area(it) } ?: all.firstOrNull()
    }

    /** Real text of the active box. Empty box hint ("Type a message") is ignored. */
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
        cm.setPrimaryClip(ClipData.newPlainText("Chiku AI", text))
    }

    // ------------------------------------------------------------ reading chats / messages

    /**
     * Last messages visible on screen. Bubble position (left/right) decides
     * "THEM:" (other person) or "ME:" (you).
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
        return deduped.takeLast(8)
            .joinToString("\n") { (if (it.mine) "ME: " else "THEM: ") + it.text }
            .takeLast(1500)
    }

    private fun collectLines(node: AccessibilityNodeInfo?, out: MutableList<Line>, sw: Int, depth: Int) {
        if (node == null || depth > 60) return
        val t = node.text?.toString()?.trim().orEmpty()
        if (t.length > 1 && !isEditableNode(node) && !node.isShowingHintText &&
            node.isVisibleToUser && !isNoise(t)
        ) {
            val r = Rect()
            node.getBoundsInScreen(r)
            out.add(Line(t.take(400), (sw - r.right) < r.left))
        }
        for (i in 0 until node.childCount) collectLines(node.getChild(i), out, sw, depth + 1)
    }

    /** Smallest text element under the screen point (x, y), with its on-screen bounds. Used for drop-to-translate. */
    fun getTextAt(x: Int, y: Int): TextHit? {
        var bestText: String? = null
        var bestRect: Rect? = null
        var bestPkg = ""
        var bestArea = Long.MAX_VALUE
        var curPkg = ""
        val r = Rect()

        fun visit(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 70) return
            node.getBoundsInScreen(r)
            if (r.contains(x, y)) {
                var t = node.text?.toString()?.trim().orEmpty()
                if (t.isBlank() && !isEditableNode(node)) {
                    t = node.contentDescription?.toString()?.trim().orEmpty()
                }
                if (t.length > 1 && !node.isShowingHintText) {
                    val a = r.width().toLong() * r.height().toLong()
                    if (a in 1 until bestArea) {
                        bestArea = a
                        bestText = t
                        bestRect = Rect(r)
                        bestPkg = curPkg
                    }
                }
            }
            for (i in 0 until node.childCount) visit(node.getChild(i), depth + 1)
        }

        for (root in candidateRoots()) {
            curPkg = root.packageName?.toString().orEmpty()
            visit(root, 0)
        }
        val t = bestText ?: return null
        val b = bestRect ?: return null
        return TextHit(t.take(3000), b, bestPkg)
    }

    private val timeRegex = Regex("^\\d{1,2}[:.]\\d{2}(\\s?[ap]\\.?m\\.?)?$", RegexOption.IGNORE_CASE)
    private val noiseWords = setOf(
        "type a message", "message", "today", "yesterday", "online", "typing...", "typing…"
    )

    private fun isNoise(t: String): Boolean =
        timeRegex.matches(t) || noiseWords.contains(t.lowercase())
}
