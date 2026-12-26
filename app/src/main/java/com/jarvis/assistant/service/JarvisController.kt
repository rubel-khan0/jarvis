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
import com.jarvis.assistant.tools.TermuxBridge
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

    val chatLog = ChatLog()
    data class Approval(val command: String, val answer: CompletableFuture<Boolean>)

    private val _approval = MutableStateFlow<Approval?>(null)
    val approval: StateFlow<Approval?> = _approval.asStateFlow()

    @Volatile
    private var allowAll = false

    fun allowAllForTask() {
        allowAll = true
    }

    // Commands that destroy data are always shown to the user.
    private val destructive = Regex("""\b(rm|rmdir|shred|mkfs|dd|reset --hard|push (-f|--force)|repo delete|uninstall)\b""")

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

    private val chatClient = ChatClient(toolDispatcher, TermuxBridge(appContext), ::askApproval, appContext, prefs::isMasterOn)
    private val _chatBusy = MutableStateFlow(false)
    val chatBusy: StateFlow<Boolean> = _chatBusy.asStateFlow()

    private fun startCodingTask(task: String): Boolean {
        if (_chatBusy.value || task.isBlank()) return false
        scope.launch { sendChat(task) }
        return true
    }

    fun setMaster(on: Boolean) {
        prefs.setMasterOn(on)
        if (on) {
            syncWakeWordServiceState()
        } else {
            allowAll = false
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
                    chatClient.send(apiKey, message, prefs.getUserName())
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
