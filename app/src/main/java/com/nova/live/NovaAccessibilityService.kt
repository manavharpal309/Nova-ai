package com.nova.live

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class NovaAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: NovaAccessibilityService? = null

        fun isEnabled(ctx: Context): Boolean {
            val expected = ComponentName(ctx, NovaAccessibilityService::class.java)
            val enabled = try {
                Settings.Secure.getString(
                    ctx.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                )
            } catch (_: Throwable) {
                null
            } ?: return false
            return enabled.split(':').any { entry ->
                val comp = ComponentName.unflattenFromString(entry.trim())
                comp != null &&
                    comp.packageName == expected.packageName &&
                    comp.className == expected.className
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        try {
            ClipboardHistory.onAccessibilityEvent(applicationContext, event)
        } catch (_: Throwable) {
        }
        try {
            MacroTool.onAccessibilityEvent(applicationContext, event)
        } catch (_: Throwable) {
        }
        try {
            UltronPilot.onAccessibilityEvent(applicationContext, event)
        } catch (_: Throwable) {
        }
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun screenSize(): Pair<Int, Int> {
        val dm = resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    fun tapAt(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 70))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(50L, 5000L)))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun tapByText(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val q = query.trim().lowercase()
        if (q.isEmpty()) return false
        val matches = mutableListOf<AccessibilityNodeInfo>()
        walk(root) { node ->
            val label = labels(node).joinToString(" ")
            if (label.lowercase().contains(q)) matches.add(node)
        }
        val node = matches.firstOrNull { it.isVisibleToUser } ?: matches.firstOrNull() ?: return false
        return clickNode(node)
    }

    fun longPressAt(x: Float, y: Float, durationMs: Long = 650L): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(
                GestureDescription.StrokeDescription(
                    path, 0, durationMs.coerceIn(400L, 2000L)
                )
            )
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun longPressByText(query: String, durationMs: Long = 650L): Boolean {
        val root = rootInActiveWindow ?: return false
        val q = query.trim().lowercase()
        if (q.isEmpty()) return false
        val matches = mutableListOf<AccessibilityNodeInfo>()
        walk(root) { node ->
            val label = labels(node).joinToString(" ")
            if (label.lowercase().contains(q) && node.isVisibleToUser) matches.add(node)
        }
        val node = matches.firstOrNull() ?: return false
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur.isLongClickable) {
                if (cur.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return true
            }
            val parent = try {
                cur.parent
            } catch (_: Throwable) {
                null
            }
            cur = parent
            depth++
        }
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.width() > 0 && rect.height() > 0) {
            return longPressAt(rect.centerX().toFloat(), rect.centerY().toFloat(), durationMs)
        }
        return false
    }

    fun pressKey(rawKey: String): Boolean {
        val key = rawKey.trim().lowercase()
        try {
            val root = rootInActiveWindow ?: return false
            var focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused == null || (!isEditable(focused) && focused.text.isNullOrEmpty())) {
                focused = findEditable(root) ?: focused
            }
            when (key) {
                "enter", "done", "go", "search", "send", "next" -> {
                    if (focused != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        try {
                            if (focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) return true
                        } catch (_: Throwable) {
                        }
                    }
                    val labels = when (key) {
                        "search" -> listOf("search", "खोजें", "खोज", "find")
                        "send" -> listOf("send", "भेजें", "post", "share")
                        "next" -> listOf("next", "आगे", "continue")
                        "done" -> listOf("done", "ok", "हो गया", "save")
                        else -> listOf("enter", "go", "ok", "done")
                    }
                    return labels.any { label -> tapByText(label) }
                }
                "delete", "backspace" -> {
                    if (focused == null) return false
                    val cur = focused.text?.toString().orEmpty()
                    if (cur.isEmpty()) return false
                    val args = Bundle().apply {
                        putCharSequence(
                            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                            cur.dropLast(1)
                        )
                    }
                    return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                }
                "clear" -> {
                    if (focused == null) return false
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
                    }
                    return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                }
                else -> return false
            }
        } catch (_: Throwable) {
            return false
        }
    }

    fun tapWhatsAppSend(): Boolean {
        val root = rootInActiveWindow ?: return false
        val pkg = root.packageName?.toString().orEmpty()
        if (!pkg.startsWith("com.whatsapp")) return false
        var target: AccessibilityNodeInfo? = null
        walk(root) { node ->
            if (target != null) return@walk
            if (!node.isVisibleToUser) return@walk
            val id = node.viewIdResourceName.orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val text = node.text?.toString()?.trim().orEmpty()
            val isSendId = id.endsWith(":id/send") || id.endsWith("/send")
            val isSendLabel = desc.equals("Send", true) ||
                desc.equals("भेजें", true) ||
                text.equals("Send", true) ||
                text.equals("भेजें", true)
            if (isSendId || isSendLabel) target = node
        }
        val node = target ?: return false
        return clickNode(node)
    }

    fun tapWhatsAppCall(video: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val pkg = root.packageName?.toString().orEmpty()
        if (!pkg.startsWith("com.whatsapp")) return false
        val idHints = if (video) {
            listOf("video_call", "videocall", "video_call_button", "videocall_button")
        } else {
            listOf("voice_call", "voicecall", "voice_call_button", "voip_call", "call_button")
        }
        val labelHints = if (video) {
            listOf("video call", "video call button")
        } else {
            listOf("voice call", "audio call")
        }
        var target: AccessibilityNodeInfo? = null
        walk(root) { node ->
            if (target != null) return@walk
            if (!node.isVisibleToUser) return@walk
            val id = node.viewIdResourceName.orEmpty().lowercase()
            val desc = node.contentDescription?.toString()?.trim().orEmpty().lowercase()
            val text = node.text?.toString()?.trim().orEmpty().lowercase()
            if (!video && id.contains("video")) return@walk
            val idMatch = id.isNotEmpty() && idHints.any { id.contains(it) }
            val labelMatch = labelHints.any { desc == it || text == it }
            if (idMatch || labelMatch) target = node
        }
        val node = target ?: return false
        return clickNode(node)
    }

    private fun labels(node: AccessibilityNodeInfo): List<String> {
        val out = mutableListOf<String>()
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        return out
    }

    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 6) {
            if (current.isClickable) {
                if (current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
            val parent = try {
                current.parent
            } catch (_: Throwable) {
                null
            }
            current = parent
            depth++
        }
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.width() > 0 && rect.height() > 0) {
            return tapAt(rect.centerX().toFloat(), rect.centerY().toFloat())
        }
        return false
    }

    fun typeText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        var target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (target == null || !isEditable(target)) {
            target = findEditable(root)
        }
        if (target == null) return false
        try {
            target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        } catch (_: Throwable) {
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
        return tryPaste(text, target)
    }

    private fun tryPaste(text: String, node: AccessibilityNodeInfo): Boolean {
        return try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Nova", text))
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } catch (_: Throwable) {
            false
        }
    }

    private fun isEditable(node: AccessibilityNodeInfo): Boolean {
        if (node.isEditable) return true
        val cls = node.className?.toString().orEmpty()
        return cls.contains("EditText")
    }

    private fun findEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (isEditable(node) && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val child = try {
                node.getChild(i)
            } catch (_: Throwable) {
                null
            } ?: continue
            findEditable(child)?.let { return it }
        }
        return null
    }

    fun currentPackage(): String? {
        return try {
            rootInActiveWindow?.packageName?.toString()
        } catch (_: Throwable) {
            null
        }
    }

    fun labelAt(x: Float, y: Float): String {
        return try {
            val root = rootInActiveWindow ?: return ""
            val out = LinkedHashSet<String>()
            walk(root) { node ->
                if (!node.isVisibleToUser) return@walk
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                if (bounds.width() <= 0 || bounds.height() <= 0) return@walk
                if (x < bounds.left || x > bounds.right || y < bounds.top || y > bounds.bottom) return@walk
                val text = node.text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) out.add(text)
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                if (desc.isNotEmpty()) out.add(desc)
            }
            out.take(4).joinToString(" ").take(120)
        } catch (_: Throwable) {
            ""
        }
    }

    fun hasSensitiveField(): Boolean {
        return try {
            val root = rootInActiveWindow ?: return false
            var sensitive = false
            walk(root) { node ->
                if (sensitive) return@walk
                if (!node.isVisibleToUser) return@walk
                if (node.isPassword) {
                    sensitive = true
                    return@walk
                }
                val cls = node.className?.toString()
                val editable = node.isEditable || cls.orEmpty().contains("EditText", ignoreCase = true)
                if (!editable) return@walk
                val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    node.hintText?.toString()
                } else null
                if (UltronCore.isSensitiveInputType(node.inputType) ||
                    UltronCore.isSensitiveField(
                        cls,
                        node.viewIdResourceName,
                        hint,
                        node.text?.toString(),
                        false
                    )
                ) {
                    sensitive = true
                }
            }
            sensitive
        } catch (_: Throwable) {
            false
        }
    }

    fun screenText(): String {
        val root = rootInActiveWindow ?: return ""
        val out = LinkedHashSet<String>()
        walk(root) { node ->
            val text = node.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty()) out.add(text)
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            if (desc.isNotEmpty()) out.add("[$desc]")
        }
        return out.take(120).joinToString("\n").take(3500)
    }

    fun captureScreen(callback: (Bitmap?, String?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            callback(null, "Screen capture needs Android 11 or newer.")
            return
        }
        val executor = java.util.concurrent.Executor { command ->
            Handler(Looper.getMainLooper()).post(command)
        }
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                executor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        val buffer = result.hardwareBuffer
                        val bitmap = try {
                            if (buffer == null) {
                                null
                            } else {
                                Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                                    ?.copy(Bitmap.Config.ARGB_8888, false)
                            }
                        } catch (_: Throwable) {
                            null
                        } finally {
                            try {
                                buffer?.close()
                            } catch (_: Throwable) {
                            }
                        }
                        callback(bitmap, if (bitmap == null) "Could not read the screen image" else null)
                    }

                    override fun onFailure(errorCode: Int) {
                        callback(null, "Screen capture failed (error $errorCode)")
                    }
                }
            )
        } catch (t: Throwable) {
            callback(null, "Screen capture failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun performGlobal(action: String): Boolean = when (action) {
        "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
        "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
        "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        "screenshot" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
        } else {
            false
        }
        "screen_off" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        } else {
            false
        }
        else -> false
    }

    private fun walk(node: AccessibilityNodeInfo, visit: (AccessibilityNodeInfo) -> Unit) {
        visit(node)
        for (i in 0 until node.childCount) {
            val child = try {
                node.getChild(i)
            } catch (_: Throwable) {
                null
            } ?: continue
            walk(child, visit)
        }
    }
}
