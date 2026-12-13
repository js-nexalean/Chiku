package com.example.floatingball

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class ScreenReaderService : AccessibilityService() {

    companion object {
        var instance: ScreenReaderService? = null
    }

    var lastReadMessage: String = ""

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val root = rootInActiveWindow ?: return
        val texts = mutableListOf<String>()
        collectText(root, texts)
        if (texts.isNotEmpty()) {
            lastReadMessage = texts.lastOrNull { it.length > 3 } ?: ""
        }
    }

    private fun collectText(node: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (node == null) return
        if (!node.isEditable && !node.text.isNullOrBlank()) {
            out.add(node.text.toString())
        }
        for (i in 0 until node.childCount) {
            collectText(node.getChild(i), out)
        }
    }

    fun getActiveInputText(): String {
        val root = rootInActiveWindow ?: return ""
        val inputNode = findEditableNode(root) ?: return ""
        return inputNode.text?.toString().orEmpty()
    }

    fun pasteIntoActiveInput(newText: String) {
        val root = rootInActiveWindow ?: return
        val inputNode = findEditableNode(root) ?: return
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
        }
        inputNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun findEditableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable) return node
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
