package com.jarvis.assistant.ui.chat

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jarvis.assistant.chat.ChatMessage
import com.jarvis.assistant.ui.theme.JarvisTypography
import com.jarvis.assistant.ui.theme.LocalJarvisPalette

@Composable
fun ChatScreen(
    messages: List<ChatMessage>,
    busy: Boolean,
    liveActive: Boolean,
    onSend: (String) -> Unit,
    onToggleLive: () -> Unit,
    onBack: () -> Unit,
    attachments: List<String>,
    onAttach: (List<Uri>) -> Unit,
    onClearAttachments: () -> Unit,
    emailAddress: String,
    onSaveEmail: (String, String) -> Unit
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) onAttach(it)
    }
    var showEmail by remember { mutableStateOf(false) }
    if (showEmail) {
        var address by remember { mutableStateOf(emailAddress) }
        var password by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showEmail = false },
            title = { Text("ইমেইল সেটিং") },
            text = {
                Column {
                    OutlinedTextField(address, { address = it }, label = { Text("আপনার Gmail") }, singleLine = true)
                    OutlinedTextField(
                        password,
                        { password = it },
                        label = { Text("App Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = address.isNotBlank() && password.isNotBlank(),
                    onClick = {
                        onSaveEmail(address, password)
                        showEmail = false
                    }
                ) { Text("save") }
            },
            dismissButton = { TextButton(onClick = { showEmail = false }) { Text("বাতিল") } }
        )
    }
    val palette = LocalJarvisPalette.current
    var draft by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .safeDrawingPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = onBack) { Text("← ফিরে যান") }
            TextButton(onClick = { showEmail = true }) { Text("✉ ইমেইল") }
            TextButton(onClick = onToggleLive) {
                Text(if (liveActive) "লাইভ বন্ধ" else "লাইভ কথা")
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(messages) { message ->
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = if (message.fromUser) Alignment.CenterEnd else Alignment.CenterStart
                ) {
                    Text(
                        text = message.text,
                        style = JarvisTypography.bodyLight,
                        color = palette.primary,
                        modifier = Modifier
                            .widthIn(max = 300.dp)
                            .border(1.dp, palette.divider)
                            .padding(10.dp)
                    )
                }
            }
        }

        if (busy) {
            Text("উত্তর আসছে…", style = JarvisTypography.bodyLight, color = palette.secondary)
        }

        if (attachments.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "📎 " + attachments.joinToString(),
                    style = JarvisTypography.bodyLight,
                    color = palette.secondary,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onClearAttachments) { Text("✕") }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TextButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("📎") }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text("এখানে লিখুন") },
                modifier = Modifier.weight(1f),
                maxLines = 4
            )
            Button(
                enabled = !busy && draft.isNotBlank(),
                onClick = {
                    onSend(draft)
                    draft = ""
                }
            ) { Text("পাঠান") }
        }
    }
}
