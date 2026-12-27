package com.jarvis.assistant.ui.home

import android.content.Context
import android.os.BatteryManager
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.assistant.R
import com.jarvis.assistant.ui.orb.OrbState

private val Back = Color(0xFF101A28)
private val Panel = Color(0xFF1A2737)
private val Line = Color(0xFF33475C)
private val Accent = Color(0xFF7FD4F5)
private val Soft = Color(0xFF8FA6BC)

private val SKILLS = listOf(
    "লাইভ কথা বলা",
    "\"hey jarvis\" বলে ডাকা",
    "লিখে চ্যাট করা",
    "কণ্ঠস্বর বদলানো",
    "অ্যাপ ও ওয়েব লিংক খোলা",
    "স্ক্রিন দেখা, চাপ দেওয়া, লেখা, Back ও Home",
    "টানা স্ক্রল: উপরে, নিচে, ডানে, বামে",
    "গান-ভিডিও চালানো, থামানো, পরেরটা",
    "ভলিউম ও টর্চ",
    "কল করা",
    "অ্যালার্ম ও টাইমার",
    "রিমাইন্ডার ও নির্ধারিত SMS",
    "ইমেইল ও ফাইল পাঠানো",
    "লং টাইম মেমোরি",
    "কোড লেখা, Termux, APK বিল্ড ও এরর ঠিক করা",
    "APK নামানো ও ইনস্টল",
    "ছবি ও ভিডিও AI এডিটিং",
    "অডিও ও টাইমস্ট্যাম্প থেকে ভিডিও বানানো",
    "CapCut/KineMaster/InShot-এ ভিডিও পাঠানো",
    "অন/অফ সুইচ",
    "কোডিং ওয়ার্কস্পেস: ফাইল, এডিট, রোলব্যাক, বিল্ড লগ",
    "আপনার নামে ওয়েবসাইট বানানো ও প্রকাশ"
)

@Composable
fun HomeScreen(
    orbState: OrbState,
    audioLevel: Float,
    hasApiKey: Boolean,
    transientError: String?,
    lastReply: String?,
    masterOn: Boolean,
    onMasterChange: (Boolean) -> Unit,
    onOrbTap: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenChat: () -> Unit,
    onPrompt: (String) -> Unit,
    onOpenWorkspace: () -> Unit
) {
    val context = LocalContext.current
    val battery = remember(orbState) {
        (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    }
    val live = orbState != OrbState.STANDBY
    var showSkills by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Back)
            .safeDrawingPadding()
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Switch(
                    checked = masterOn,
                    onCheckedChange = onMasterChange,
                    modifier = Modifier.align(Alignment.CenterStart)
                )
                Text(
                    "JARVIS AI",
                    color = Color.White,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.Center)
                )
                Text(
                    "⚙",
                    color = Accent,
                    fontSize = 26.sp,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clickable(onClick = onOpenSettings)
                        .padding(6.dp)
                )
            }
            Text(
                if (!masterOn) "○ SYSTEM: OFF" else if (hasApiKey) "● SYSTEM: ONLINE" else "● SYSTEM: NO API KEY",
                color = Accent,
                fontSize = 13.sp,
                modifier = Modifier
                    .border(1.dp, Line, RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )

            Text(
                if (showSkills) "✦ স্কিল ▲" else "✦ স্কিল ▼",
                color = Color.White,
                fontSize = 13.sp,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .border(1.dp, Accent, RoundedCornerShape(8.dp))
                    .clickable { showSkills = !showSkills }
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            )
            if (showSkills) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Panel)
                        .border(1.dp, Line, RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    SKILLS.forEachIndexed { index, skill ->
                        Text(
                            "${index + 1}. $skill",
                            color = Color.White,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }
                }
            }

            val scale = 1f + audioLevel.coerceIn(0f, 1f) * 0.05f
            Image(
                painter = painterResource(R.drawable.jarvis_reactor),
                contentDescription = "Jarvis",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .clickable(onClick = onOrbTap)
            )

            Text(
                if (live) orbState.statusLabel().uppercase() + "..." else "STANDBY",
                color = Soft,
                fontSize = 14.sp
            )
            Text(
                transientError ?: "“How can I assist you, Sir?”",
                color = Color.White,
                fontSize = if (transientError == null) 20.sp else 14.sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(14.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                InfoCard("SYSTEM TELEMETRY", "∿  Battery $battery%", Modifier.weight(1f))
                InfoCard(
                    "AI STATUS",
                    if (hasApiKey) "▣  Ready" else "▣  Add key",
                    Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Panel)
                    .border(1.dp, Line, RoundedCornerShape(14.dp))
                    .padding(14.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenChat)) {
                    Text("VOICE RESPONSE TEXT PREVIEW   •••", color = Soft, fontSize = 12.sp)
                    Text(
                        lastReply ?: "Jarvis is active. Awaiting commands...",
                        color = Color.White,
                        fontSize = 15.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(vertical = 10.dp)
                    )
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Chip("Analyze") { onPrompt("ফোনের বর্তমান স্ক্রিন দেখে বিশ্লেষণ করো।") }
                    Chip("Smart Home") { onPrompt("স্মার্ট হোম নিয়ে তুমি কী করতে পারো?") }
                    Chip("Tasks") { onPrompt("ফোনে তুমি কী কী কাজ করতে পারো?") }
                    Chip("Automation") { onPrompt("কোন কাজগুলো অটোমেট করতে পারবে?") }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth().background(Panel).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            NavItem("⌂", Accent) {}
            NavItem("▦", Soft, onOpenChat)
            MicButton(live, audioLevel, onOrbTap)
            NavItem("⌨", Soft, onOpenWorkspace)
            NavItem("👤", Soft, onOpenSettings)
        }
    }
}

/** Glowing round mic: a slow pulse on standby, rings that follow the voice while live. */
@Composable
private fun MicButton(live: Boolean, level: Float, onClick: () -> Unit) {
    val pulse by rememberInfiniteTransition(label = "mic").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(if (live) 900 else 2200), RepeatMode.Restart),
        label = "pulse"
    )
    val voice by animateFloatAsState(level.coerceIn(0f, 1f), label = "voice")

    Canvas(
        modifier = Modifier
            .size(84.dp)
            .clip(CircleShape)
            .clickable(onClickLabel = if (live) "লাইভ বন্ধ" else "লাইভ কথা", onClick = onClick)
    ) {
        val r = size.minDimension / 2f
        val core = r * 0.64f
        // Expanding ring
        drawCircle(
            Accent.copy(alpha = (1f - pulse) * 0.6f),
            radius = core + (r - core) * pulse,
            style = Stroke(2.dp.toPx())
        )
        // Soft glow that grows with the voice
        drawCircle(
            Brush.radialGradient(
                listOf(Accent.copy(alpha = 0.45f + voice * 0.4f), Color.Transparent),
                center = center,
                radius = r
            ),
            radius = r
        )
        drawCircle(
            Brush.linearGradient(
                if (live) listOf(Color(0xFF8FF0FF), Color(0xFF2F7BFF))
                else listOf(Color(0xFF24405C), Color(0xFF101A28))
            ),
            radius = core
        )
        drawCircle(Accent, radius = core, style = Stroke(1.5.dp.toPx()))

        val ink = if (live) Color(0xFF07121F) else Color.White
        val u = core / 10f
        // Capsule, holder, stem and base of the microphone
        drawRoundRect(
            ink,
            topLeft = Offset(center.x - 2.2f * u, center.y - 5.5f * u),
            size = Size(4.4f * u, 7.4f * u),
            cornerRadius = CornerRadius(2.2f * u)
        )
        drawArc(
            ink,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(center.x - 3.8f * u, center.y - 3.8f * u),
            size = Size(7.6f * u, 7.6f * u),
            style = Stroke(1.1f * u, cap = StrokeCap.Round)
        )
        drawLine(ink, Offset(center.x, center.y + 3.8f * u), Offset(center.x, center.y + 5.6f * u), 1.1f * u, StrokeCap.Round)
        drawLine(ink, Offset(center.x - 2f * u, center.y + 5.8f * u), Offset(center.x + 2f * u, center.y + 5.8f * u), 1.1f * u, StrokeCap.Round)
    }
}

@Composable
private fun InfoCard(title: String, value: String, modifier: Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Panel)
            .border(1.dp, Line, RoundedCornerShape(14.dp))
            .padding(14.dp)
    ) {
        Text(title, color = Soft, fontSize = 11.sp, maxLines = 1)
        Spacer(Modifier.height(10.dp))
        Text(value, color = Color.White, fontSize = 15.sp, maxLines = 1)
    }
}

@Composable
private fun Chip(label: String, onClick: () -> Unit) {
    Text(
        label,
        color = Color.White,
        fontSize = 13.sp,
        modifier = Modifier
            .border(1.dp, Line, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    )
}

@Composable
private fun NavItem(symbol: String, tint: Color, onClick: () -> Unit) {
    Text(symbol, color = tint, fontSize = 24.sp, modifier = Modifier.clickable(onClick = onClick).padding(10.dp))
}
