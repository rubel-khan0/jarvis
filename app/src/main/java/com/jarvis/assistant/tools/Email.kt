package com.jarvis.assistant.tools

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.provider.OpenableColumns
import android.util.Base64
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.data.JarvisPreferences
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.thread

/** Files picked in chat are copied into app storage so they still exist at send time. */
object Attachments {
    private const val MAX_BYTES = 18L * 1024 * 1024
    private const val MAX_COPY_BYTES = 500L * 1024 * 1024

    fun copy(context: Context, uri: Uri): File? = runCatching {
        var name = "file"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) name = it.getString(0) ?: name
        }
        val folder = File(context.filesDir, "attachments/${System.nanoTime()}").apply { mkdirs() }
        val target = File(folder, name.replace(Regex("[\\\\/\r\n\"]"), "_"))
        context.contentResolver.openInputStream(uri)!!.use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
        if (target.length() > MAX_COPY_BYTES) {
            target.delete()
            null
        } else target
    }.getOrNull()

    fun tooLarge(files: List<File>) = files.sumOf { it.length() } > MAX_BYTES
}

/** Minimal Gmail SMTP client over TLS. */
object Smtp {
    class Rejected(message: String) : Exception(message)

    /** Thrown when the connection dropped after the message body went out. */
    class Unknown(message: String) : Exception(message)

    fun send(user: String, password: String, to: String, subject: String, body: String, files: List<File>) {
        val socket = SSLSocketFactory.getDefault().createSocket() as SSLSocket
        socket.use {
            it.connect(InetSocketAddress("smtp.gmail.com", 465), 20_000)
            it.soTimeout = 60_000
            it.startHandshake()
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify("smtp.gmail.com", it.session)) {
                throw IOException("Server certificate does not match")
            }
            val reader = BufferedReader(InputStreamReader(it.inputStream, Charsets.US_ASCII))
            val out = it.outputStream

            fun expect(code: String) {
                var line: String
                do {
                    line = reader.readLine() ?: throw IOException("Connection closed")
                } while (line.length > 3 && line[3] == '-')
                if (!line.startsWith(code)) {
                    if (line.startsWith("4")) throw IOException(line)
                    throw Rejected(line)
                }
            }

            fun command(text: String, code: String) {
                out.write("$text\r\n".toByteArray())
                out.flush()
                expect(code)
            }

            expect("220")
            command("EHLO localhost", "250")
            command("AUTH LOGIN", "334")
            command(b64(user.toByteArray()), "334")
            command(b64(password.replace(" ", "").toByteArray()), "235")
            command("MAIL FROM:<$user>", "250")
            command("RCPT TO:<$to>", "250")
            command("DATA", "354")
            write(out, user, to, subject, body, files)
            try {
                out.write("\r\n.\r\n".toByteArray())
                out.flush()
                expect("250")
            } catch (e: IOException) {
                throw Unknown(e.message ?: "No reply")
            }
        }
    }

    private fun write(out: OutputStream, from: String, to: String, subject: String, body: String, files: List<File>) {
        val boundary = "jarvis-${System.nanoTime()}"
        fun line(text: String = "") = out.write("$text\r\n".toByteArray())
        fun encoded(bytes: ByteArray) = b64(bytes).chunked(76).forEach { line(it) }

        line("From: <$from>")
        line("To: <$to>")
        line("Subject: =?UTF-8?B?${b64(subject.take(150).toByteArray())}?=")
        line("MIME-Version: 1.0")
        line("Content-Type: multipart/mixed; boundary=\"$boundary\"")
        line()
        line("--$boundary")
        line("Content-Type: text/plain; charset=UTF-8")
        line("Content-Transfer-Encoding: base64")
        line()
        encoded(body.toByteArray())
        for (file in files) {
            val name = URLEncoder.encode(file.name, "UTF-8").replace("+", "%20")
            line("--$boundary")
            line("Content-Type: application/octet-stream")
            line("Content-Disposition: attachment; filename*=UTF-8''$name")
            line("Content-Transfer-Encoding: base64")
            line()
            encoded(file.readBytes())
        }
        line("--$boundary--")
    }

    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
}

/** Runs as soon as there is a network; survives the app being closed. */
class EmailJobService : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        val raw = params.extras.getString("item") ?: return false
        thread {
            val item = JsonParser.parseString(raw).asJsonObject
            val prefs = JarvisPreferences(this)
            val to = item.get("number").asString
            var retry = false
            val status = when {
                !prefs.isMasterOn() -> "Jarvis বন্ধ ছিল, ইমেইল পাঠানো হয়নি"
                else -> try {
                    val files = item.getAsJsonArray("files")?.map { File(it.asString) }.orEmpty()
                    if (files.any { !it.exists() }) throw Smtp.Rejected("attachment missing")
                    Smtp.send(
                        prefs.getEmailAddress(), prefs.getEmailPassword(), to,
                        item.get("subject").asString, item.get("text").asString, files
                    )
                    "ইমেইল পাঠানো হয়েছে"
                } catch (e: Smtp.Rejected) {
                    "ইমেইল যায়নি: ${e.message}"
                } catch (e: Smtp.Unknown) {
                    "ইমেইল গেছে কিনা নিশ্চিত নয়, Sent ফোল্ডার দেখুন"
                } catch (e: IOException) {
                    retry = true
                    "নেটওয়ার্ক সমস্যা, আবার চেষ্টা হবে"
                }
            }
            showNotice(this, params.jobId, status, to)
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        fun enqueue(context: Context, id: Int, item: JsonObject) {
            val builder = JobInfo.Builder(id, ComponentName(context, EmailJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .setExtras(PersistableBundle().apply { putString("item", item.toString()) })
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setExpedited(true)
            (context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler).schedule(builder.build())
        }
    }
}
