package com.jarvis.assistant.ui.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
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
    onPrompt: (String) -> Unit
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
            NavItem("✎", Soft, onOpenChat)
            NavItem("👤", Soft, onOpenSettings)
        }
    }
}

/** Professional live mic: glass button on standby, voice-reactive equaliser ring while live. */
@Composable
private fun MicButton(live: Boolean, level: Float, onClick: () -> Unit) {
    val motion = rememberInfiniteTransition(label = "mic")
    val phase by motion.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "phase"
    )
    // sqrt lifts quiet speech so the ring still reacts to it
    val voice by animateFloatAsState(
        sqrt(level.coerceIn(0f, 1f)),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "voice"
    )
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 0.92f else 1f, label = "press")

    Canvas(
        modifier = Modifier
            .size(92.dp)
            .graphicsLayer {
                scaleX = press
                scaleY = press
            }
            .clip(CircleShape)
            .clickable(
                interactionSource = touch,
                indication = null,
                onClickLabel = if (live) "লাইভ বন্ধ" else "লাইভ কথা",
                role = Role.Button,
                onClick = onClick
            )
            .semantics { contentDescription = "মাইক্রোফোন" }
    ) {
        val r = size.minDimension / 2f
        val core = r * 0.62f
        val turn = phase * 2f * PI.toFloat()
        val breath = 0.5f + 0.5f * sin(turn)

        // Ambient glow
        val glow = if (live) 0.22f + voice * 0.30f else 0.08f + breath * 0.10f
        drawCircle(
            Brush.radialGradient(
                listOf(Accent.copy(alpha = glow), Color.Transparent),
                center = center,
                radius = r
            ),
            radius = r
        )

        if (live) {
            // Equaliser bars around the button, driven by the voice
            val inner = core + 4.dp.toPx()
            val longest = r - 1.5.dp.toPx() - inner
            val bars = 48
            for (i in 0 until bars) {
                val angle = i * 2f * PI.toFloat() / bars
                val wave = 0.5f + 0.25f * sin(turn * 2f + i * 0.785f) + 0.25f * sin(turn * 3f - i * 1.309f)
                val length = 1.dp.toPx() + (longest - 1.dp.toPx()) * (0.18f + voice * 0.82f) * wave
                val dir = Offset(cos(angle), sin(angle))
                drawLine(
                    Accent.copy(alpha = 0.45f + wave * 0.55f),
                    start = center + dir * inner,
                    end = center + dir * (inner + length),
                    strokeWidth = 1.6.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        } else {
            // Thin guide ring with a slowly rotating highlight
            val ring = core + 6.dp.toPx()
            drawCircle(Accent.copy(alpha = 0.18f), radius = ring, style = Stroke(1.dp.toPx()))
            drawArc(
                Accent.copy(alpha = 0.85f),
                startAngle = phase * 360f,
                sweepAngle = 70f,
                useCenter = false,
                topLeft = Offset(center.x - ring, center.y - ring),
                size = Size(ring * 2f, ring * 2f),
                style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round)
            )
        }

        // Button body
        drawCircle(
            Brush.verticalGradient(
                if (live) listOf(Color(0xFF4FD8FF), Color(0xFF2257E6))
                else listOf(Color(0xFF29486A), Color(0xFF0D1826)),
                startY = center.y - core,
                endY = center.y + core
            ),
            radius = core
        )
        // Metallic rim
        drawCircle(
            Brush.verticalGradient(
                listOf(Color(0xFFBDEEFF), Accent.copy(alpha = 0.25f)),
                startY = center.y - core,
                endY = center.y + core
            ),
            radius = core,
            style = Stroke(1.5.dp.toPx())
        )
        // Glass highlight along the top edge
        val gloss = core - 3.5.dp.toPx()
        drawArc(
            Color.White.copy(alpha = 0.22f),
            startAngle = 215f,
            sweepAngle = 110f,
            useCenter = false,
            topLeft = Offset(center.x - gloss, center.y - gloss),
            size = Size(gloss * 2f, gloss * 2f),
            style = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
        )

        // Studio microphone icon: capsule, holder, stem and base
        val u = core / 12f
        val ink = Color.White
        drawRoundRect(
            ink,
            topLeft = Offset(center.x - 2.4f * u, center.y - 6.5f * u),
            size = Size(4.8f * u, 8.5f * u),
            cornerRadius = CornerRadius(2.4f * u)
        )
        drawArc(
            ink,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(center.x - 4.4f * u, center.y - 4.9f * u),
            size = Size(8.8f * u, 8.8f * u),
            style = Stroke(1.2f * u, cap = StrokeCap.Round)
        )
        drawLine(ink, Offset(center.x, center.y + 3.9f * u), Offset(center.x, center.y + 6.2f * u), 1.2f * u, StrokeCap.Round)
        drawLine(ink, Offset(center.x - 2.4f * u, center.y + 6.2f * u), Offset(center.x + 2.4f * u, center.y + 6.2f * u), 1.2f * u, StrokeCap.Round)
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
