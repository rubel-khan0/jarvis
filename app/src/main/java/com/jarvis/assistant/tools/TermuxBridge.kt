package com.jarvis.assistant.tools

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.google.gson.JsonObject
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

/** Runs commands through Termux's RUN_COMMAND intent and waits for the result. */
class TermuxBridge(private val context: Context) {

    fun run(command: String): JsonObject {
        val id = ids.incrementAndGet()
        val future = CompletableFuture<JsonObject>()
        pending[id] = future

        val callback = Intent(context, TermuxResultReceiver::class.java).putExtra(EXTRA_ID, id)
        var flags = PendingIntent.FLAG_ONE_SHOT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags = flags or PendingIntent.FLAG_MUTABLE
        val resultIntent = PendingIntent.getBroadcast(context, id, callback, flags)

        val intent = Intent("com.termux.RUN_COMMAND")
            .setClassName("com.termux", "com.termux.app.RunCommandService")
            .putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", command))
            .putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
            .putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            .putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", resultIntent)

        return try {
            context.startService(intent) ?: return error("Termux is not installed.")
            future.get(15, TimeUnit.MINUTES)
        } catch (_: TimeoutException) {
            error("No result after 15 minutes. Check Termux.")
        } catch (t: Throwable) {
            error("Cannot reach Termux: ${t.message}. Check the permission and allow-external-apps.")
        } finally {
            pending.remove(id)
        }
    }

    private fun error(message: String) = JsonObject().apply {
        addProperty("ok", false)
        addProperty("error", message)
    }

    companion object {
        const val EXTRA_ID = "jarvis_command_id"
        val pending = ConcurrentHashMap<Int, CompletableFuture<JsonObject>>()
        private val ids = AtomicInteger((System.currentTimeMillis() % 100_000).toInt())
    }
}

class TermuxResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val future = TermuxBridge.pending[intent.getIntExtra(TermuxBridge.EXTRA_ID, -1)] ?: return
        val result = intent.getBundleExtra("result")
        future.complete(JsonObject().apply {
            val exitCode = result?.getInt("exitCode", -1) ?: -1
            addProperty("ok", exitCode == 0)
            addProperty("exit_code", exitCode)
            addProperty("stdout", result?.getString("stdout").orEmpty().takeLast(46000))
            addProperty("stderr", result?.getString("stderr").orEmpty().takeLast(6000))
            addProperty("errmsg", result?.getString("errmsg").orEmpty())
        })
    }
}
