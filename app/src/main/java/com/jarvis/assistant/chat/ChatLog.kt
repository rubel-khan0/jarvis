package com.jarvis.assistant.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class ChatMessage(val fromUser: Boolean, val text: String, val live: Boolean = false)

/** In-memory list of typed and spoken messages shown on the chat screen. */
class ChatLog {
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    fun add(fromUser: Boolean, text: String) {
        _messages.update { it + ChatMessage(fromUser, text) }
    }

    /** Live transcripts arrive in pieces, so join pieces from the same speaker. */
    fun appendLive(fromUser: Boolean, piece: String) {
        _messages.update { list ->
            val last = list.lastOrNull()
            if (last != null && last.live && last.fromUser == fromUser) {
                list.dropLast(1) + last.copy(text = last.text + piece)
            } else {
                list + ChatMessage(fromUser, piece, live = true)
            }
        }
    }
}
