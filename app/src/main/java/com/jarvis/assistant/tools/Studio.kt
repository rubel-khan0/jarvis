package com.jarvis.assistant.tools

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.data.JarvisConstants
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

/** Helpers for building videos from audio, pictures and script files. */
class Studio(private val context: Context) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.MINUTES)
        .readTimeout(10, TimeUnit.MINUTES)
        .build()

    /** Copies attachments to a shared folder that Termux can read. */
    fun export(files: List<File>): List<String> {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { "Needs Android 10 or newer" }
        val folder = "${Environment.DIRECTORY_DOWNLOADS}/JarvisMedia/${System.currentTimeMillis()}"
        return files.map { file ->
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Cannot create ${file.name}")
            context.contentResolver.openOutputStream(uri)!!.use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            "/sdcard/$folder/${file.name}"
        }
    }

    fun share(file: File): String {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { "Needs Android 10 or newer" }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/JarvisShare")
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot save the file")
        context.contentResolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
        return uri.toString()
    }

    /** Lets Gemini listen to or look at the files and answer, for example with timestamps. */
    fun analyze(apiKey: String, instruction: String, files: List<File>): String {
        val parts = JsonArray()
        for (file in files) {
            val mime = MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(file.extension.lowercase()) ?: "text/plain"
            val uri = upload(apiKey, file, mime)
            parts.add(JsonObject().apply { addProperty("text", "File: ${file.name}") })
            parts.add(JsonObject().apply {
                add("fileData", JsonObject().apply {
                    addProperty("mimeType", mime)
                    addProperty("fileUri", uri)
                })
            })
        }
        parts.add(JsonObject().apply { addProperty("text", instruction) })
        val body = JsonObject().apply {
            add("contents", JsonArray().apply {
                add(JsonObject().apply { add("parts", parts) })
            })
        }
        val request = Request.Builder()
            .url(JarvisConstants.CHAT_ENDPOINT + JarvisConstants.CHAT_MODEL + ":generateContent")
            .header("x-goog-api-key", apiKey)
            .post(body.toString().toRequestBody(JSON))
            .build()
        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("HTTP ${response.code}: ${raw.take(300)}")
            val output = JsonParser.parseString(raw).asJsonObject.getAsJsonArray("candidates")
                ?.firstOrNull()?.asJsonObject?.getAsJsonObject("content")?.getAsJsonArray("parts")
            return output?.map { it.asJsonObject }
                ?.filter { it.has("text") && it.get("thought")?.asBoolean != true }
                ?.joinToString("") { it.get("text").asString }
                ?.ifBlank { null } ?: error("Empty answer")
        }
    }

    /** Uploads through the Files API, so large audio is not held in memory. */
    private fun upload(apiKey: String, file: File, mime: String): String {
        val start = Request.Builder()
            .url("https://generativelanguage.googleapis.com/upload/v1beta/files")
            .header("x-goog-api-key", apiKey)
            .header("X-Goog-Upload-Protocol", "resumable")
            .header("X-Goog-Upload-Command", "start")
            .header("X-Goog-Upload-Header-Content-Length", file.length().toString())
            .header("X-Goog-Upload-Header-Content-Type", mime)
            .post("{}".toRequestBody(JSON))
            .build()
        val target = http.newCall(start).execute().use {
            it.header("x-goog-upload-url") ?: error("Upload refused: HTTP ${it.code}")
        }
        val send = Request.Builder()
            .url(target)
            .header("X-Goog-Upload-Offset", "0")
            .header("X-Goog-Upload-Command", "upload, finalize")
            .post(file.asRequestBody(mime.toMediaType()))
            .build()
        var info = http.newCall(send).execute().use {
            if (!it.isSuccessful) error("Upload failed: HTTP ${it.code}")
            JsonParser.parseString(it.body!!.string()).asJsonObject.getAsJsonObject("file")
        }
        var tries = 0
        while (info.get("state")?.asString == "PROCESSING" && tries++ < 120) {
            Thread.sleep(3000)
            val poll = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/" + info.get("name").asString)
                .header("x-goog-api-key", apiKey)
                .build()
            info = http.newCall(poll).execute().use {
                JsonParser.parseString(it.body!!.string()).asJsonObject
            }
        }
        return info.get("uri").asString
    }

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}
