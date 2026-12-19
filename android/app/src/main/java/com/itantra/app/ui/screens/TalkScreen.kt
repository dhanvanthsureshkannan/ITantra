package com.itantra.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SettingsVoice
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itantra.app.ITantraApp
import com.itantra.app.core.Lang
import com.itantra.app.session.Caption
import com.itantra.app.session.Conn
import com.itantra.app.session.Floor
import com.itantra.app.session.Mode
import com.itantra.app.session.MsgStatus
import com.itantra.app.ui.AppHeader
import com.itantra.app.ui.Avatar
import com.itantra.app.ui.Dot
import com.itantra.app.ui.Pill
import com.itantra.app.ui.Segmented
import com.itantra.app.ui.SignalBars
import com.itantra.app.ui.SosHoldButton
import com.itantra.app.ui.VSpace
import com.itantra.app.ui.theme.C
import kotlin.math.abs
import kotlin.math.sin

@Composable
fun TalkScreen(app: ITantraApp, onSettings: () -> Unit) {
    val s = app.session
    val conn by s.conn.collectAsState()
    val settings by app.prefs.settings.collectAsState()
    val mode by s.mode.collectAsState()
    val floor by s.floor.collectAsState()
    val quality by s.quality.collectAsState()
    val captions by s.captions.collectAsState()
    val speakingId by app.tts.speakingId.collectAsState()
    val level by s.mic.level.collectAsState()
    val processing by s.mic.processing.collectAsState()
    val micActive by s.mic.active.collectAsState()
    val muted by s.muted.collectAsState()
    val peerTalking by s.peerTalking.collectAsState()
    val sosOn by s.sosBroadcasting.collectAsState()
    val sttLang by app.stt.readyLang.collectAsState()

    val peer = when (val c = conn) { is Conn.Connected -> c.peer; is Conn.Reconnecting -> c.peer; else -> null } ?: return
    val reconnecting = conn is Conn.Reconnecting

    Column(Modifier.fillMaxSize()) {
        AppHeader(onSettings = onSettings)
        Column(Modifier.padding(horizontal = 16.dp).weight(1f)) {
            // ---- one status pill: transport + link quality + end
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill(Modifier.weight(1f), border = if (reconnecting) C.Amber else C.Border) {
                    Dot(if (reconnecting) C.Amber else C.Green)
                    Text(if (reconnecting) "Reconnecting to ${peer.name}…" else "${peer.transport.label} · ${quality.label}",
                        color = C.Text, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (!reconnecting) SignalBars(quality.bars)
                }
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = { s.disconnect() }, modifier = Modifier.size(44.dp).clip(CircleShape).background(C.RedDeep)
                    .border(1.dp, C.Red.copy(alpha = 0.6f), CircleShape)) {
                    Icon(Icons.Filled.CallEnd, contentDescription = "End", tint = C.Red)
                }
            }
            VSpace(12.dp)
            Segmented(
                "Walkie-Talkie", "Full-Duplex Phone", mode == Mode.WALKIE,
                onLeft = { s.requestMode(Mode.WALKIE) }, onRight = { s.requestMode(Mode.DUPLEX) },
                leftIcon = { Icon(Icons.Filled.SettingsVoice, null, tint = C.Text, modifier = Modifier.size(18.dp)) },
                rightIcon = { Icon(Icons.Filled.Phone, null, tint = C.Text, modifier = Modifier.size(18.dp)) },
            )
            VSpace(14.dp)

            // ---- participants: You + the other person
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Top) {
                Participant(settings.name, "You · ${settings.lang.native}",
                    speaking = (mode == Mode.WALKIE && floor == Floor.ME) || (mode == Mode.DUPLEX && micActive && level > 0.15f))
                Participant(peer.name, peer.lang.native, speaking = peerTalking || speakingId != null, online = !reconnecting)
            }
            VSpace(6.dp)

            // ---- centre: push-to-talk or the phone-call view
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                if (mode == Mode.WALKIE) {
                    PushToTalk(
                        floor = floor, peerName = peer.name, level = level, processing = processing > 0,
                        lang = settings.lang, enabled = !reconnecting && sttLang != null,
                        onDown = { s.pttDown() }, onUp = { s.pttUp() },
                    )
                } else {
                    DuplexView(level = level, muted = muted, listening = micActive, peerName = peer.name,
                        peerSpeaking = speakingId != null, onMute = { s.setMuted(!muted) }, onEnd = { s.requestMode(Mode.WALKIE) })
                }
            }
            LanguageChip(settings.lang) { app.changeLanguage(it) }
            VSpace(8.dp)

            // ---- temporary captions (voice first: they fade a few seconds after they are spoken)
            LazyColumn(Modifier.fillMaxWidth().height(176.dp), verticalArrangement = Arrangement.spacedBy(8.dp), reverseLayout = true) {
                items(captions.reversed(), key = { it.id }) { c ->
                    CaptionRow(c, playing = speakingId == c.id, onReplay = { s.replay(c) })
                }
            }
        }
        // ---- bottom bar
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Check, null, tint = C.Green, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (reconnecting) "Reconnecting" else "Connected", color = C.Green, fontWeight = FontWeight.SemiBold)
                }
                Text("with ${peer.name}", color = C.Text2, fontSize = 13.sp)
            }
            SosHoldButton(subtitle = if (sosOn) "Broadcasting" else "Hold 2 s", active = sosOn, modifier = Modifier.width(200.dp)) { s.sendSos() }
        }
    }
}

@Composable
private fun Participant(name: String, sub: String, speaking: Boolean, online: Boolean = true) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(140.dp)) {
        Avatar(name, 64.dp, ring = if (speaking) C.Green else C.Border, onlineDot = online)
        VSpace(6.dp)
        Text(name, color = C.Text, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(sub, color = C.Text2, fontSize = 12.sp, maxLines = 1)
        AnimatedVisibility(speaking, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.padding(top = 4.dp).clip(RoundedCornerShape(50)).border(1.dp, C.Green, RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 2.dp)) {
                Text("Speaking…", color = C.Green, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun PushToTalk(
    floor: Floor, peerName: String, level: Float, processing: Boolean, lang: Lang, enabled: Boolean,
    onDown: () -> Unit, onUp: () -> Unit,
) {
    val talking = floor == Floor.ME
    val locked = floor == Floor.PEER
    val glow = rememberInfiniteTransition(label = "glow")
    val breathe by glow.animateFloat(0.92f, 1.05f, infiniteRepeatable(tween(1500), RepeatMode.Reverse), label = "b")
    val wave by glow.animateFloat(0f, 6.283f, infiniteRepeatable(tween(1200)), label = "w")
    val ring by animateFloatAsState(if (talking) 1f + level * 0.25f else 1f, label = "ring")

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Waveform(talking, level, wave, Modifier.weight(1f))
        Box(
            Modifier.size(220.dp).pointerInput(enabled, locked) {
                awaitEachGesture {
                    awaitFirstDown()
                    if (enabled) onDown()
                    waitForUpOrCancellation()
                    if (enabled) onUp()
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            val ringColor = if (locked || !enabled) C.Disabled else C.Cyan
            Canvas(Modifier.size(220.dp).scale(if (talking) ring else breathe)) {
                val r = size.minDimension / 2f
                drawCircle(Brush.radialGradient(listOf(ringColor.copy(alpha = 0.35f), Color.Transparent), radius = r), r)
                drawCircle(ringColor.copy(alpha = 0.35f), r * 0.92f, style = Stroke(2f))
                drawCircle(ringColor.copy(alpha = 0.6f), r * 0.82f, style = Stroke(3f))
                drawCircle(
                    if (locked || !enabled) Brush.linearGradient(listOf(C.Disabled, C.Disabled))
                    else Brush.linearGradient(listOf(C.Cyan, C.Mint), Offset.Zero, Offset(size.width, size.height)),
                    r * 0.74f, style = Stroke(7.dp.toPx(), cap = StrokeCap.Round),
                )
                drawCircle(C.BgDeep, r * 0.70f)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(150.dp)) {
                Icon(if (locked) Icons.Filled.MicOff else Icons.Filled.Mic, null,
                    tint = if (locked || !enabled) C.Text2 else C.Cyan, modifier = Modifier.size(52.dp))
                val (title, sub) = when {
                    !enabled -> "LOADING" to "Preparing speech model…"
                    locked -> "$peerName is" to "speaking…"
                    talking -> "LIVE" to "Sending as you speak…"
                    floor == Floor.REQUESTING -> "WAIT" to "Asking for the turn…"
                    processing -> "SENDING" to "Finishing your last sentence…"
                    else -> "PUSH TO TALK" to "Hold and speak in ${lang.native}"
                }
                Text(title, color = C.Text, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, textAlign = TextAlign.Center, maxLines = 1)
                Text(sub, color = C.Text2, fontSize = 12.sp, textAlign = TextAlign.Center, maxLines = 2)
            }
        }
        Waveform(talking, level, wave + 1.3f, Modifier.weight(1f))
    }
}

@Composable
private fun Waveform(active: Boolean, level: Float, phase: Float, modifier: Modifier) {
    Canvas(modifier.height(80.dp)) {
        val n = 7
        val w = size.width / (n * 2f)
        for (i in 0 until n) {
            val amp = if (active) (0.25f + level * 0.75f) * (0.4f + 0.6f * abs(sin(phase + i * 0.9f))) else 0.12f
            val h = size.height * amp
            val x = w * (i * 2 + 0.5f)
            drawLine(
                Brush.verticalGradient(listOf(C.Mint, C.Cyan)), Offset(x, (size.height - h) / 2), Offset(x, (size.height + h) / 2),
                strokeWidth = w * 0.8f, cap = StrokeCap.Round, alpha = if (active) 1f else 0.4f,
            )
        }
    }
}

@Composable
private fun DuplexView(level: Float, muted: Boolean, listening: Boolean, peerName: String, peerSpeaking: Boolean, onMute: () -> Unit, onEnd: () -> Unit) {
    val t = rememberInfiniteTransition(label = "dup")
    val p by t.animateFloat(0.9f, 1.08f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "p")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(170.dp)) {
            Canvas(Modifier.size(170.dp).scale(if (!muted) p + level * 0.2f else 1f)) {
                drawCircle(Brush.radialGradient(listOf((if (muted) C.Disabled else C.Mint).copy(alpha = 0.35f), Color.Transparent)))
                drawCircle(if (muted) C.Disabled else C.Cyan, size.minDimension * 0.36f, style = Stroke(6.dp.toPx()))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (muted) "MUTED" else if (peerSpeaking) "$peerName" else "LISTENING", color = C.Text, fontWeight = FontWeight.Bold)
                Text(if (muted) "Tap the mic to talk" else if (peerSpeaking) "is speaking" else if (listening) "Just talk" else "Starting…",
                    color = C.Text2, fontSize = 12.sp)
            }
        }
        VSpace(10.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            RoundAction(if (muted) Icons.Filled.MicOff else Icons.Filled.Mic, if (muted) "Unmute" else "Mute", if (muted) C.Amber else C.Text, onMute)
            RoundAction(Icons.Filled.CallEnd, "Walkie", C.Red, onEnd)
        }
    }
}

@Composable
private fun RoundAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = onClick, modifier = Modifier.size(56.dp).clip(CircleShape).background(C.Surface).border(1.dp, C.Border, CircleShape)) {
            Icon(icon, label, tint = tint)
        }
        Text(label, color = C.Text2, fontSize = 12.sp)
    }
}

@Composable
private fun LanguageChip(lang: Lang, onPick: (Lang) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Pill(Modifier.clickable { open = true }, border = C.Cyan.copy(alpha = 0.4f)) {
            Text("I speak: ${lang.native} ▾", color = C.Text, fontWeight = FontWeight.SemiBold)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Lang.entries.forEach { l ->
                DropdownMenuItem(text = { Text("${l.native}  ·  ${l.english}") }, onClick = { open = false; onPick(l) })
            }
        }
    }
}

@Composable
private fun CaptionRow(c: Caption, playing: Boolean, onReplay: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().animateContentSize().clip(RoundedCornerShape(18.dp)).background(C.Surface)
            .border(1.dp, if (playing) C.Green else C.Border, RoundedCornerShape(18.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(c.speaker, 40.dp, ring = if (playing) C.Green else null)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.speaker, color = if (c.mine) C.Cyan else C.Green, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(" · ${c.lang.english}", color = C.Text2, fontSize = 12.sp)
                Spacer(Modifier.weight(1f))
                StatusIcon(c.status, playing)
            }
            Text(c.text, color = C.Text, fontSize = 18.sp, lineHeight = 25.sp)
        }
        Spacer(Modifier.width(6.dp))
        IconButton(onClick = onReplay, modifier = Modifier.size(40.dp).clip(CircleShape).background(C.Surface2)) {
            Icon(Icons.Filled.PlayArrow, contentDescription = "Play again", tint = C.Cyan)
        }
    }
}

@Composable
private fun StatusIcon(status: MsgStatus, playing: Boolean) {
    val (icon, tint, label) = when {
        playing -> Triple(Icons.AutoMirrored.Filled.VolumeUp, C.Green, "Playing")
        status == MsgStatus.SENDING -> Triple(Icons.Filled.Schedule, C.Text2, "Sending")
        status == MsgStatus.DELIVERED -> Triple(Icons.Filled.DoneAll, C.Cyan, "Delivered")
        status == MsgStatus.FAILED -> Triple(Icons.Filled.ErrorOutline, C.Red, "Not delivered")
        else -> Triple(Icons.Filled.Check, C.Text2, "Received")
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, color = tint, fontSize = 11.sp, modifier = Modifier.alpha(0.9f))
    }
}
