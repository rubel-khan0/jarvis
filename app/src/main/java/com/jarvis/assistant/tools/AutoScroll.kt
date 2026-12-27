package com.jarvis.assistant.tools

import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import android.os.Handler
import android.os.Looper
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.service.JarvisAccessibilityService
import kotlin.concurrent.thread

/** Keeps swiping in one direction until told to stop or the content really ends. */
object AutoScroll {

    @Volatile
    private var generation = 0

    @Volatile
    var running = false
        private set

    @Synchronized
    fun start(context: Context, direction: String): String? {
        if (direction !in listOf("up", "down", "left", "right")) return "Unknown direction."
        if (JarvisAccessibilityService.instance == null) return "Accessibility is off."
        val mine = ++generation
        running = true
        val app = context.applicationContext
        thread { loop(app, direction, mine) }
        return null
    }

    @Synchronized
    fun stop() {
        generation++
        running = false
    }

    private fun loop(context: Context, direction: String, mine: Int) {
        val prefs = JarvisPreferences(context)
        val started = System.currentTimeMillis()
        var leftJarvis = false
        var previous = ""
        var unchanged = 0
        var reason = ""
        while (mine == generation) {
            val service = JarvisAccessibilityService.instance ?: break
            if (!prefs.isMasterOn()) break
            val root = service.rootInActiveWindow
            val pkg = root?.packageName?.toString().orEmpty()
            if (pkg == context.packageName) {
                // Coming back to Jarvis stops the scrolling.
                if (leftJarvis || System.currentTimeMillis() - started > 15_000) break
                Thread.sleep(500)
                continue
            }
            leftJarvis = true
            if (BlockedApps.isBlockedAppOrPackage(pkg, null)) break
            if (System.currentTimeMillis() - started > MAX_MS) {
                reason = "৩০ মিনিট হয়ে গেছে, স্ক্রল থামালাম"
                break
            }

            val signature = StringBuilder().also { describe(root, it, 0) }.toString()
            unchanged = if (signature.isNotEmpty() && signature == previous) unchanged + 1 else 0
            previous = signature
            if (unchanged >= 8) {
                reason = "আর নতুন কিছু আসছে না, স্ক্রল থামালাম"
                break
            }

            val screen = context.resources.displayMetrics
            val w = screen.widthPixels.toFloat()
            val h = screen.heightPixels.toFloat()
            val path = Path()
            when (direction) {
                "down" -> { path.moveTo(w / 2, h * 0.75f); path.lineTo(w / 2, h * 0.3f) }
                "up" -> { path.moveTo(w / 2, h * 0.3f); path.lineTo(w / 2, h * 0.75f) }
                "right" -> { path.moveTo(w * 0.85f, h / 2); path.lineTo(w * 0.15f, h / 2) }
                else -> { path.moveTo(w * 0.15f, h / 2); path.lineTo(w * 0.85f, h / 2) }
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 350))
                .build()
            service.dispatchGesture(gesture, null, null)
            Thread.sleep(1600)
        }
        synchronized(this) { if (mine == generation) running = false }
        if (reason.isNotEmpty()) {
            Handler(Looper.getMainLooper()).post { Toast.makeText(context, reason, Toast.LENGTH_LONG).show() }
        }
    }

    private fun describe(node: AccessibilityNodeInfo?, out: StringBuilder, depth: Int) {
        if (node == null || depth > 25 || out.length > 4000) return
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        val label = node.text ?: node.contentDescription
        if (label != null) out.append(label).append(bounds.left).append(',').append(bounds.top).append(';')
        for (i in 0 until node.childCount) describe(node.getChild(i), out, depth + 1)
    }

    private const val MAX_MS = 30L * 60 * 1000
}
