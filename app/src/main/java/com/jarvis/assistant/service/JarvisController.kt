package com.jarvis.assistant.service

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.jarvis.assistant.chat.ChatClient
import com.jarvis.assistant.chat.ChatLog
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.live.LiveVoiceSession
import android.net.Uri
import com.google.gson.JsonObject
import com.jarvis.assistant.tools.Attachments
import com.jarvis.assistant.tools.MediaEdit
import com.jarvis.assistant.tools.Scheduler
import com.jarvis.assistant.tools.Studio
import com.jarvis.assistant.tools.TermuxBridge
import com.jarvis.assistant.tools.Workspace
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import com.jarvis.assistant.tools.ToolDispatcher
import com.jarvis.assistant.ui.orb.OrbState
import com.jarvis.assistant.wake.WakeWordEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Serializes all microphone transitions so only WakeWordEngine OR LiveVoiceSession owns the mic.
 */
class JarvisController private constructor(context: Context) {

    private val appContext = context.applicationContext
    val prefs = JarvisPreferences(appContext)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val micExecutor = Executors.newSingleThreadExecutor()

    private val wakeWordEngine = WakeWordEngine(appContext)
    private val toolDispatcher = ToolDispatcher(
        context = appContext,
        prefs = prefs,
        onVoiceSwitched = {
            activeSession?.requestVoiceReconnect()
        },
        onCodingTask = { task -> startCodingTask(task) }
    )

    val chatLog = ChatLog(prefs)
    data class Approval(val command: String, val answer: CompletableFuture<Boolean>)

    private val _approval = MutableStateFlow<Approval?>(null)
    val approval: StateFlow<Approval?> = _approval.asStateFlow()

    @Volatile
    private var allowAll = false

    fun allowAllForTask() {
        allowAll = true
    }

    // Commands that destroy data are always shown to the user.
    private val destructive = Regex("""^EMAIL|^EDIT|\b(rm|rmdir|shred|mkfs|dd|reset --hard|push (-f|--force)|repo delete|uninstall)\b""")

    /** Blocks the chat thread until the user taps allow or deny. */
    private fun askApproval(command: String): Boolean {
        if (!prefs.isMasterOn()) return false
        if (allowAll && !destructive.containsMatchIn(command)) {
            chatLog.add(false, "চলছে: ${command.take(200)}")
            return true
        }
        val request = Approval(command, CompletableFuture<Boolean>())
        _approval.value = request
        val answered = runCatching { request.answer.get(3, TimeUnit.MINUTES) }.getOrDefault(false)
        val allowed = answered && prefs.isMasterOn()
        _approval.value = null
        if (allowed) chatLog.add(false, "চলছে: ${command.take(200)}")
        return allowed
    }

    private val chatClient = ChatClient(toolDispatcher, TermuxBridge(appContext), ::askApproval, appContext, prefs::isMasterOn, ::sendEmail, ::editMedia, ::studioTool, ::whatsappTool)
    private val _chatBusy = MutableStateFlow(false)
    val chatBusy: StateFlow<Boolean> = _chatBusy.asStateFlow()

    private fun startCodingTask(task: String): Boolean {
        if (_chatBusy.value || task.isBlank()) return false
        scope.launch { sendChat(task) }
        return true
    }

    private val _attachments = MutableStateFlow<List<File>>(emptyList())
    val attachments: StateFlow<List<File>> = _attachments.asStateFlow()

    fun attach(uris: List<Uri>) {
        scope.launch {
            val copied = withContext(Dispatchers.IO) { uris.map { Attachments.copy(appContext, it) } }
            _attachments.value = _attachments.value + copied.filterNotNull()
            if (copied.any { it == null }) chatLog.add(false, "কিছু ফাইল যোগ হয়নি (৫০০ MB-এর বেশি হলে যায় না)।")
        }
    }

    fun clearAttachments() {
        _attachments.value = emptyList()
    }

    private fun sendEmail(args: JsonObject): JsonObject {
        fun arg(key: String) = args.get(key)?.takeUnless { it.isJsonNull }?.asString.orEmpty().trim()
        fun fail(message: String) = JsonObject().apply {
            addProperty("ok", false)
            addProperty("message", message)
        }
        if (prefs.getEmailAddress().isBlank() || prefs.getEmailPassword().isBlank()) {
            return fail("Email is not set up. Tell the user to tap the email settings button on the chat screen.")
        }
        val to = arg("to")
        if (!Regex("[^\\s<>@,;]+@[^\\s<>@,;]+\\.[^\\s<>@,;]+").matches(to)) return fail("Invalid email address.")
        val time = arg("time")
        val at = if (time.isEmpty()) null else runCatching {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { isLenient = false }.parse(time)?.time
        }.getOrNull() ?: return fail("time must be yyyy-MM-dd HH:mm")
        if (at != null && at <= System.currentTimeMillis()) return fail("That time is in the past.")
        val files = if (args.get("include_attachments")?.asBoolean == true) _attachments.value else emptyList()
        if (args.get("include_attachments")?.asBoolean == true && files.isEmpty()) return fail("No file is attached.")
        if (Attachments.tooLarge(files)) return fail("Attachments are over 18 MB in total.")
        val subject = arg("subject")
        val body = arg("body")
        val summary = "EMAIL\nকাকে: $to\nকখন: ${time.ifEmpty { "এখনই" }}\nবিষয়: $subject\n" +
            "ফাইল: ${files.joinToString { it.name }.ifEmpty { "নেই" }}\n\n$body"
        if (!askApproval(summary)) return fail("The user did not approve. Do not retry.")
        val result = Scheduler(appContext).email(to, subject, body, at, files.map { it.absolutePath })
        if (result.get("ok").asBoolean) _attachments.value = _attachments.value - files.toSet()
        return result
    }

    private val mediaEdit = MediaEdit(appContext)

    private fun editMedia(args: JsonObject): JsonObject {
        fun reply(ok: Boolean, message: String) = JsonObject().apply {
            addProperty("ok", ok)
            addProperty("message", message)
        }
        val video = args.get("type")?.asString == "video"
        val prompt = args.get("prompt")?.asString.orEmpty()
        val files = _attachments.value.filter {
            val mime = mediaEdit.mimeOf(it)
            mime.startsWith("image") || (video && mime.startsWith("video"))
        }
        if (prompt.isBlank()) return reply(false, "Describe the edit.")
        if (files.isEmpty()) return reply(false, "Ask the user to attach the photo or video with the clip button.")
        if (Attachments.tooLarge(files)) return reply(false, "Editing needs files under 18 MB in total.")
        if (files.count { mediaEdit.mimeOf(it).startsWith("video") } > 1) return reply(false, "Attach only one video.")
        val summary = "EDIT (${if (video) "ভিডিও" else "ছবি"}), এতে API-র খরচ হতে পারে\n" +
            "ফাইল Google-এ যাবে: ${files.joinToString { it.name }}\n\n$prompt"
        if (!askApproval(summary)) return reply(false, "The user did not approve. Do not retry.")
        return try {
            val output = mediaEdit.run(prefs.getApiKey().orEmpty(), video, prompt, files)
            // The result becomes the attachment, so it can be edited again or emailed.
            _attachments.value = listOf(output.file)
            mediaEdit.open(output)
            reply(true, "Saved as ${output.file.name} in the Jarvis folder of the gallery.")
        } catch (t: Throwable) {
            reply(false, t.message ?: "Editing failed")
        }
    }

    private val studio = Studio(appContext)

    private fun studioTool(args: JsonObject): JsonObject {
        fun reply(ok: Boolean, message: String) = JsonObject().apply {
            addProperty("ok", ok)
            addProperty("message", message)
        }
        val files = _attachments.value
        if (files.isEmpty()) return reply(false, "Ask the user to attach the files with the clip button.")
        val action = args.get("action")?.asString
        return try {
            if (action == "export") {
                reply(true, studio.export(files).joinToString("\n"))
            } else {
                val instruction = args.get("instruction")?.asString.orEmpty()
                val media = files.filterNot { it.extension.lowercase() == "zip" }
                if (!askApproval("EDIT: এই ফাইলগুলো Google-এ পাঠানো হবে: ${media.joinToString { it.name }}")) {
                    reply(false, "The user did not approve. Do not retry.")
                } else {
                    reply(true, studio.analyze(prefs.getApiKey().orEmpty(), instruction, media))
                }
            }
        } catch (t: Throwable) {
            reply(false, t.message ?: "Failed")
        }
    }

    fun workspace(action: String, path: String, text: String): JsonObject =
        if (prefs.isMasterOn()) {
            Workspace(TermuxBridge(appContext)).run(action, path, text)
        } else {
            JsonObject().apply { addProperty("error", "Jarvis বন্ধ আছে") }
        }

    private fun whatsappTool(args: JsonObject): JsonObject {
        fun reply(message: String) = JsonObject().apply {
            addProperty("ok", false)
            addProperty("message", message)
        }
        val time = args.get("time")?.asString.orEmpty()
        val at = runCatching {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { isLenient = false }.parse(time)?.time
        }.getOrNull() ?: return reply("time must be yyyy-MM-dd HH:mm")
        if (at <= System.currentTimeMillis()) return reply("That time is in the past.")
        val number = args.get("number")?.asString.orEmpty().filter { it.isDigit() }
        val text = args.get("text")?.asString.orEmpty()
        val wantsFile = args.get("include_attachment")?.asBoolean == true
        val file = if (wantsFile) _attachments.value.singleOrNull() ?: return reply("Attach exactly one file.") else null
        if (file == null && (number.length < 8 || text.isBlank())) return reply("Number with country code and text are required.")
        return runCatching {
            // A copy in Downloads gives WhatsApp a readable URI later, even after a restart.
            val uri = file?.let { Studio(appContext).share(it) }.orEmpty()
            Scheduler(appContext).whatsapp(number, text, at, uri, file?.let { mediaEdit.mimeOf(it) }.orEmpty())
        }.getOrElse { reply(it.message ?: "Could not schedule") }
    }

    fun setMaster(on: Boolean) {
        prefs.setMasterOn(on)
        if (on) {
            syncWakeWordServiceState()
        } else {
            allowAll = false
            com.jarvis.assistant.tools.AutoScroll.stop()
            _approval.value?.answer?.complete(false)
            toolDispatcher.cancel()
            stopAll()
            appContext.stopService(Intent(appContext, JarvisForegroundService::class.java))
        }
    }

    fun sendChat(text: String) {
        val message = text.trim()
        if (message.isEmpty() || _chatBusy.value) return
        if (!prefs.isMasterOn()) {
            chatLog.add(false, "Jarvis বন্ধ আছে। হোম স্ক্রিনের সুইচ অন করুন।")
            return
        }
        val apiKey = prefs.getApiKey()
        if (apiKey.isNullOrBlank()) {
            chatLog.add(false, "আগে settings → api key-তে Gemini API key বসান।")
            return
        }
        chatLog.add(true, message)
        allowAll = false
        _chatBusy.value = true
        scope.launch {
            try {
                val reply = withContext(Dispatchers.IO) {
                    chatClient.send(
                        apiKey, message, prefs.getUserName(),
                        prefs.memoryContext() + "\nFiles attached in chat right now: " +
                            _attachments.value.joinToString { it.name }.ifEmpty { "none" }
                    )
                }
                chatLog.add(false, reply)
            } finally {
                _chatBusy.value = false
            }
        }
    }

    private val _orbState = MutableStateFlow(OrbState.STANDBY)
    val orbState: StateFlow<OrbState> = _orbState.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _transientError = MutableStateFlow<String?>(null)
    val transientError: StateFlow<String?> = _transientError.asStateFlow()

    private val _phoneTaskRunning = MutableStateFlow(false)
    val phoneTaskRunning: StateFlow<Boolean> = _phoneTaskRunning.asStateFlow()

    @Volatile
    private var activeSession: LiveVoiceSession? = null
    private var errorClearJob: Job? = null

    fun syncWakeWordServiceState() {
        val shouldRun = prefs.isMasterOn() && prefs.isWakeWordEnabled() && hasRecordAudioPermission()
        if (shouldRun) {
            val intent = Intent(appContext, JarvisForegroundService::class.java)
            runCatching { ContextCompat.startForegroundService(appContext, intent) }
            ensureWakeListeningIfStandby()
        } else {
            stopWakeWordOnly()
            if (activeSession == null) {
                appContext.stopService(Intent(appContext, JarvisForegroundService::class.java))
            }
        }
    }

    fun ensureWakeListeningIfStandby() {
        micExecutor.execute {
            if (activeSession != null) return@execute
            if (!prefs.isMasterOn() || !prefs.isWakeWordEnabled() || !hasRecordAudioPermission()) {
                wakeWordEngine.stopSync()
                return@execute
            }
            if (!wakeWordEngine.isRunning()) {
                wakeWordEngine.start(
                    onWakeDetected = { onWakePhraseDetected() },
                    onError = { err -> showTransientError(err) }
                )
            }
        }
    }

    fun stopWakeWordOnly() {
        micExecutor.execute {
            wakeWordEngine.stopSync()
        }
    }

    fun toggleManualSession() {
        micExecutor.execute {
            val running = activeSession
            if (running != null) {
                running.stop()
                return@execute
            }
            if (!hasRecordAudioPermission()) {
                showTransientError("mic permission needed")
                return@execute
            }
            if (prefs.getApiKey().isNullOrBlank()) {
                showTransientError("add your api key in settings")
                return@execute
            }
            wakeWordEngine.stopSync()
            startLiveSessionInternal()
        }
    }

    fun cancelActiveTask() {
        toolDispatcher.cancel()
        _phoneTaskRunning.value = false
        JarvisForegroundService.updateNotificationState(appContext, taskRunning = false)
    }

    fun stopAll() {
        micExecutor.execute {
            activeSession?.stop()
            activeSession = null
            wakeWordEngine.stopSync()
            _orbState.value = OrbState.STANDBY
            _audioLevel.value = 0f
            _phoneTaskRunning.value = false
        }
    }

    private fun onWakePhraseDetected() {
        micExecutor.execute {
            wakeWordEngine.stopSync()
            if (prefs.getApiKey().isNullOrBlank()) {
                showTransientError("add your api key in settings")
                if (prefs.isWakeWordEnabled() && hasRecordAudioPermission()) {
                    wakeWordEngine.start(
                        onWakeDetected = { onWakePhraseDetected() },
                        onError = { err -> showTransientError(err) }
                    )
                }
                return@execute
            }
            startLiveSessionInternal()
        }
    }

    private fun startLiveSessionInternal() {
        if (activeSession != null) return
        if (!prefs.isMasterOn()) {
            showTransientError("Jarvis বন্ধ আছে")
            return
        }
        val session = LiveVoiceSession(
            context = appContext,
            prefs = prefs,
            toolDispatcher = toolDispatcher,
            onStateChanged = { state -> _orbState.value = state },
            onAudioLevel = { level -> _audioLevel.value = level },
            onPhoneTaskRunning = { running ->
                _phoneTaskRunning.value = running
                if (prefs.isWakeWordEnabled()) {
                    JarvisForegroundService.updateNotificationState(appContext, taskRunning = running)
                }
            },
            onTranscript = { fromUser, text -> chatLog.appendLive(fromUser, text) },
            onError = { err ->
                showTransientError(err)
                chatLog.add(false, "লাইভ সমস্যা: $err")
            },
            onSessionFinished = { handleSessionFinished() }
        )
        activeSession = session
        session.start()
    }

    private fun handleSessionFinished() {
        micExecutor.execute {
            activeSession = null
            _orbState.value = OrbState.STANDBY
            _audioLevel.value = 0f
            _phoneTaskRunning.value = false
            if (prefs.isMasterOn() && prefs.isWakeWordEnabled() && hasRecordAudioPermission()) {
                JarvisForegroundService.updateNotificationState(appContext, taskRunning = false)
                wakeWordEngine.start(
                    onWakeDetected = { onWakePhraseDetected() },
                    onError = { err -> showTransientError(err) }
                )
            }
        }
    }

    private fun showTransientError(message: String) {
        scope.launch {
            errorClearJob?.cancel()
            _transientError.value = message
            errorClearJob = launch {
                delay(15_000L)
                _transientError.value = null
            }
        }
    }

    private fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    companion object {
        @Volatile
        private var instance: JarvisController? = null

        fun getInstance(context: Context): JarvisController {
            return instance ?: synchronized(this) {
                instance ?: JarvisController(context.applicationContext).also { instance = it }
            }
        }
    }
}
