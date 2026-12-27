package com.jarvis.assistant.ui.code

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Projects, files, editor and build log. Taps here are the user's own, so no dialog is shown. */
@Composable
fun WorkspaceScreen(run: (String, String, String) -> JsonObject, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var project by remember { mutableStateOf("") }
    var file by remember { mutableStateOf("") }
    var list by remember { mutableStateOf(emptyList<String>()) }
    var content by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun call(action: String, path: String, text: String = "", done: (String) -> Unit) {
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { run(action, path, text) }
            busy = false
            val ok = result.get("ok")?.asBoolean == true
            val out = result.get("stdout")?.asString.orEmpty()
            status = if (ok) "" else listOf("stderr", "errmsg", "error")
                .mapNotNull { result.get(it)?.asString }.joinToString(" ").ifBlank { "ব্যর্থ" }
            if (ok) done(out)
        }
    }

    fun openProjects() = call("projects", "~") {
        project = ""; file = ""; list = it.lines().filter(String::isNotBlank)
    }
    fun openProject(path: String) = call("list", path) {
        project = path; file = ""; list = it.lines().filter(String::isNotBlank)
    }
    LaunchedEffect(Unit) { openProjects() }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF101A28)).safeDrawingPadding().padding(12.dp)
    ) {
        Row {
            TextButton(onClick = {
                when {
                    file.startsWith("@") || file.isNotEmpty() -> openProject(project)
                    project.isNotEmpty() -> openProjects()
                    else -> onBack()
                }
            }) { Text("← ফিরে") }
            if (file.isNotEmpty() && !file.startsWith("@")) {
                TextButton(enabled = !busy, onClick = {
                    call("write", "$project/$file", content) { status = "সেভ হয়েছে" }
                }) { Text("সেভ") }
                TextButton(enabled = !busy, onClick = {
                    val path = "$project/$file"
                    call("rollback", path) { call("read", path) { content = it; status = "আগেরটা ফিরেছে" } }
                }) { Text("রোলব্যাক") }
            }
            if (file.isEmpty() && project.isNotEmpty()) {
                TextButton(enabled = !busy, onClick = {
                    call("log", project) { content = it; file = "@log" }
                }) { Text("বিল্ড লগ") }
            }
        }
        Text(
            if (busy) "চলছে…" else status.ifBlank { file.ifEmpty { project.ifEmpty { "প্রজেক্ট" } } },
            color = Color(0xFF7FD4F5), fontSize = 12.sp
        )
        if (file.isNotEmpty()) {
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                readOnly = file.startsWith("@"),
                textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
        } else {
            LazyColumn(Modifier.weight(1f)) {
                items(list) { entry ->
                    Text(
                        entry,
                        color = Color.White,
                        fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth().clickable(enabled = !busy) {
                            if (project.isEmpty()) openProject(entry)
                            else call("read", "$project/$entry") { content = it; file = entry }
                        }.padding(vertical = 10.dp)
                    )
                }
            }
        }
    }
}
