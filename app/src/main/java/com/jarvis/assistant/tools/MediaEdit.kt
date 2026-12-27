package com.jarvis.assistant.tools

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.MimeTypeMap
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

/** Photo and video editing through Google's hosted models, which apply their own safety filters. */
class MediaEdit(private val context: Context) {

    class Output(val file: File, val shared: Uri?, val mime: String)

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.MINUTES)
        .readTimeout(10, TimeUnit.MINUTES)
        .build()

    /** Blocking. Throws with a readable message on failure. */
    fun run(apiKey: String, video: Boolean, prompt: String, files: List<File>): Output {
        val bytes = if (video) videoBytes(apiKey, prompt, files) else imageBytes(apiKey, prompt, files)
        return save(bytes, video)
    }

    fun mimeOf(file: File): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
            ?: "application/octet-stream"

    private fun imageBytes(apiKey: String, prompt: String, files: List<File>): ByteArray {
        val parts = JsonArray()
        for (file in files) {
            parts.add(JsonObject().apply {
                add("inlineData", JsonObject().apply {
                    addProperty("mimeType", mimeOf(file))
                    addProperty("data", encode(file))
                })
            })
        }
        parts.add(JsonObject().apply { addProperty("text", prompt) })
        val body = JsonObject().apply {
            add("contents", JsonArray().apply {
                add(JsonObject().apply { add("parts", parts) })
            })
        }
        val json = post(apiKey, "models/$IMAGE_MODEL:generateContent", body)
        val output = json.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
            ?.getAsJsonObject("content")?.getAsJsonArray("parts")
        val data = output?.map { it.asJsonObject }?.lastOrNull { it.has("inlineData") }
            ?.getAsJsonObject("inlineData")?.get("data")?.asString
            ?: error("The model returned no image. It may have refused this request.")
        return Base64.decode(data, Base64.DEFAULT)
    }

    private fun videoBytes(apiKey: String, prompt: String, files: List<File>): ByteArray {
        val input = JsonArray()
        // The source video goes first, then the reference photos.
        for (file in files.sortedBy { !mimeOf(it).startsWith("video") }) {
            val mime = mimeOf(file)
            input.add(JsonObject().apply {
                addProperty("type", if (mime.startsWith("video")) "video" else "image")
                addProperty("mime_type", mime)
                addProperty("data", encode(file))
            })
        }
        input.add(JsonObject().apply {
            addProperty("type", "text")
            addProperty("text", prompt)
        })
        val body = JsonObject().apply {
            addProperty("model", VIDEO_MODEL)
            add("input", input)
            add("response_format", JsonObject().apply { addProperty("type", "video") })
        }
        val json = post(apiKey, "interactions", body)
        val video = json.getAsJsonArray("steps")
            ?.flatMap { it.asJsonObject.getAsJsonArray("content")?.toList().orEmpty() }
            ?.map { it.asJsonObject }
            ?.lastOrNull { it.get("type")?.asString == "video" }
            ?: error("The model returned no video. It may have refused this request.")
        video.get("data")?.asString?.let { return Base64.decode(it, Base64.DEFAULT) }
        val uri = video.get("uri")?.asString ?: error("No video data")
        val request = Request.Builder().url(uri).header("x-goog-api-key", apiKey).build()
        http.newCall(request).execute().use {
            if (!it.isSuccessful) error("Download failed: HTTP ${it.code}")
            return it.body!!.bytes()
        }
    }

    private fun post(apiKey: String, path: String, body: JsonObject): JsonObject {
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/$path")
            .header("x-goog-api-key", apiKey)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            val json = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
            if (!response.isSuccessful) {
                val detail = json?.getAsJsonObject("error")?.get("message")?.asString ?: raw.take(300)
                error("HTTP ${response.code}: $detail")
            }
            return json ?: error("Empty response")
        }
    }

    private fun save(bytes: ByteArray, video: Boolean): Output {
        val png = bytes.size > 3 && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte()
        val mime = if (video) "video/mp4" else if (png) "image/png" else "image/jpeg"
        val extension = if (video) "mp4" else if (png) "png" else "jpg"
        val name = "jarvis-${System.currentTimeMillis()}.$extension"
        val folder = File(context.filesDir, "attachments/results").apply { mkdirs() }
        val file = File(folder, name).apply { writeBytes(bytes) }

        var shared: Uri? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                val base = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$base/Jarvis")
            }
            val collection = if (video) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            shared = context.contentResolver.insert(collection, values)?.also { uri ->
                context.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
            }
        }
        return Output(file, shared, mime)
    }

    /** Opens the saved result in the gallery or player. */
    fun open(output: Output) {
        val uri = output.shared ?: return
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, output.mime)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        }
    }

    private fun encode(file: File) = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)

    private companion object {
        const val IMAGE_MODEL = "gemini-nano-banana-2.1"
        const val VIDEO_MODEL = "gemini-omni-1.2-flash"
    }
}
