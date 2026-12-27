package com.jarvis.assistant.tools

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.data.JarvisPreferences
import kotlinx.coroutines.runBlocking
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Saves reminders and SMS messages to run later, even if the app is closed. */
class Scheduler(private val context: Context) {

    private val store = context.getSharedPreferences("jarvis_schedule", Context.MODE_PRIVATE)
    private val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun schedule(type: String, time: String, number: String, text: String, confirmed: Boolean): JsonObject {
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { isLenient = false }
        val at = runCatching { format.parse(time)?.time }.getOrNull()
            ?: return result(false, "time must be yyyy-MM-dd HH:mm")
        if (at <= System.currentTimeMillis()) return result(false, "That time is in the past.")
        if (type != "reminder" && type != "sms") return result(false, "type must be reminder or sms")
        if (type == "sms") {
            if (number.count { it.isDigit() } < 3 || text.isBlank()) {
                return result(false, "A phone number and a message are required.")
            }
            if (!confirmed) return result(false, "Read back number, message and time, and wait for a yes.")
            val granted = runBlocking {
                PermissionProxyActivity.ensurePermissions(context, arrayOf(Manifest.permission.SEND_SMS))
            }
            if (!granted) return result(false, "SMS permission was denied.")
        }
        val id = (System.currentTimeMillis() % Int.MAX_VALUE).toInt()
        val item = JsonObject().apply {
            addProperty("id", id)
            addProperty("type", type)
            addProperty("time", time)
            addProperty("at", at)
            addProperty("number", number)
            addProperty("text", text)
        }
        return runCatching {
            arm(id, at)
            store.edit().putString(id.toString(), item.toString()).apply()
            result(true, "Scheduled for $time with id $id")
        }.getOrElse { result(false, "Could not schedule: ${it.message}") }
    }

    /** Called only after the user approved the dialog. A time of null means now. */
    fun email(to: String, subject: String, body: String, at: Long?, files: List<String>): JsonObject {
        val id = (System.currentTimeMillis() % Int.MAX_VALUE).toInt()
        val item = JsonObject().apply {
            addProperty("id", id)
            addProperty("type", "email")
            addProperty("at", at ?: System.currentTimeMillis())
            addProperty("number", to)
            addProperty("subject", subject)
            addProperty("text", body)
            add("files", JsonArray().also { array -> files.forEach { array.add(it) } })
        }
        return runCatching {
            if (at == null) {
                EmailJobService.enqueue(context, id, item)
                result(true, "Queued, not sent yet. A notification will report the result.")
            } else {
                arm(id, at)
                store.edit().putString(id.toString(), item.toString()).apply()
                result(true, "Email scheduled with id $id")
            }
        }.getOrElse { result(false, "Could not schedule: ${it.message}") }
    }

    fun whatsapp(number: String, text: String, at: Long, uri: String, mime: String): JsonObject {
        val id = (System.currentTimeMillis() % Int.MAX_VALUE).toInt()
        val item = JsonObject().apply {
            addProperty("id", id)
            addProperty("type", "whatsapp")
            addProperty("at", at)
            addProperty("number", number)
            addProperty("text", text)
            addProperty("uri", uri)
            addProperty("mime", mime)
        }
        arm(id, at)
        store.edit().putString(id.toString(), item.toString()).apply()
        return result(true, "Scheduled with id $id. The user presses Send when the notification arrives.")
    }

    fun list(): JsonObject = result(true, "Scheduled items").apply {
        add("items", JsonArray().also { array -> items().forEach { array.add(it) } })
    }

    fun cancel(id: Int): JsonObject {
        if (!store.contains(id.toString())) return result(false, "No item with that id.")
        alarms.cancel(pending(id))
        store.edit().remove(id.toString()).apply()
        return result(true, "Cancelled")
    }

    /** Alarms are lost on reboot, so set them again. */
    fun rearm() {
        items().forEach { item ->
            val at = item.get("at").asLong
            runCatching { arm(item.get("id").asInt, maxOf(at, System.currentTimeMillis() + 5_000)) }
        }
    }

    fun take(id: Int): JsonObject? {
        val raw = store.getString(id.toString(), null) ?: return null
        store.edit().remove(id.toString()).apply()
        return JsonParser.parseString(raw).asJsonObject
    }

    private fun items() = store.all.values.map { JsonParser.parseString(it as String).asJsonObject }

    private fun arm(id: Int, at: Long) {
        alarms.setAlarmClock(AlarmManager.AlarmClockInfo(at, null), pending(id))
    }

    private fun pending(id: Int): PendingIntent = PendingIntent.getBroadcast(
        context,
        id,
        Intent(context, ScheduleReceiver::class.java).putExtra("id", id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun result(ok: Boolean, message: String) = JsonObject().apply {
        addProperty("ok", ok)
        addProperty("message", message)
    }
}

class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val scheduler = Scheduler(context)
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            scheduler.rearm()
            return
        }
        val id = intent.getIntExtra("id", -1)
        if (!JarvisPreferences(context).isMasterOn()) {
            // Keep the saved task while switched off.
            showNotice(context, id, "Jarvis বন্ধ ছিল", "নির্ধারিত কাজটি জমা আছে, করা হয়নি")
            return
        }
        val item = scheduler.take(id) ?: return
        val type = item.get("type").asString
        val text = item.get("text").asString
        val number = item.get("number").asString

        if (!JarvisPreferences(context).isMasterOn()) {
            showNotice(context, id, "Jarvis বন্ধ ছিল, কাজটি করা হয়নি", text, false)
            return
        }
        if (type == "whatsapp") {
            val uri = item.get("uri").asString
            val open = if (uri.isEmpty()) {
                Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$number?text=${Uri.encode(text)}"))
            } else {
                Intent(Intent.ACTION_SEND)
                    .setType(item.get("mime").asString)
                    .putExtra(Intent.EXTRA_STREAM, Uri.parse(uri))
                    .putExtra(Intent.EXTRA_TEXT, text)
                    .setPackage("com.whatsapp")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val tap = PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE)
            showNotice(context, id, "WhatsApp পাঠানোর সময়: চাপ দিন", "$number $text", true, tap)
            return
        }
        if (type == "email") {
            EmailJobService.enqueue(context, id, item)
            return
        }
        if (type != "sms") {
            showNotice(context, id, "Jarvis মনে করিয়ে দিচ্ছে", text, true)
            return
        }
        val sent = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED &&
            runCatching {
                @Suppress("DEPRECATION")
                val sms = SmsManager.getDefault()
                sms.sendMultipartTextMessage(number, null, sms.divideMessage(text), null, null)
            }.isSuccess
        val title = if (sent) "SMS পাঠাতে দেওয়া হয়েছে: $number" else "SMS পাঠানো যায়নি: $number"
        showNotice(context, id, title, text, false)
    }
}

fun showNotice(context: Context, id: Int, title: String, text: String, ring: Boolean = false, tap: PendingIntent? = null) {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val channelId = if (ring) "jarvis_reminder" else "jarvis_schedule"
    val channel = NotificationChannel(channelId, channelId, NotificationManager.IMPORTANCE_HIGH)
    if (ring) {
        channel.setSound(
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
        )
        channel.enableVibration(true)
    }
    manager.createNotificationChannel(channel)
    val notification = Notification.Builder(context, channelId)
        .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
        .setContentTitle(title)
        .setContentText(text)
        .setAutoCancel(true)
        .setContentIntent(tap)
        .build()
    // Keep ringing until the user swipes the reminder away.
    if (ring) notification.flags = notification.flags or Notification.FLAG_INSISTENT
    manager.notify(id, notification)
}
