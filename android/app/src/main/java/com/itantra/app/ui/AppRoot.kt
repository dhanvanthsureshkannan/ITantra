package com.itantra.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itantra.app.ITantraApp
import com.itantra.app.service.CommService
import com.itantra.app.session.Conn
import com.itantra.app.session.Mode
import com.itantra.app.ui.screens.BenchmarkScreen
import com.itantra.app.ui.screens.DiscoveryScreen
import com.itantra.app.ui.screens.LicencesScreen
import com.itantra.app.ui.screens.OnboardingScreen
import com.itantra.app.ui.screens.SettingsScreen
import com.itantra.app.ui.screens.TalkScreen
import com.itantra.app.ui.theme.C

enum class Page { HOME, SETTINGS, LICENCES, BENCHMARK }

@Composable
fun AppRoot(app: ITantraApp) {
    val settings by app.prefs.settings.collectAsState()
    val conn by app.session.conn.collectAsState()
    val sos by app.session.sosAlert.collectAsState()
    val modeReq by app.session.modeRequest.collectAsState()
    var page by remember { mutableStateOf(Page.HOME) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) { app.session.notices.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(settings.onboarded) {
        if (settings.onboarded) {
            CommService.start(app)
            app.session.start()
        }
    }
    BackHandler(enabled = page != Page.HOME) { page = if (page == Page.LICENCES) Page.SETTINGS else Page.HOME }

    Box(Modifier.fillMaxSize().background(C.Bg)) {
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            when {
                !settings.onboarded -> OnboardingScreen(app)
                page == Page.SETTINGS -> SettingsScreen(app, onBack = { page = Page.HOME }, onOpen = { page = it })
                page == Page.LICENCES -> LicencesScreen(onBack = { page = Page.SETTINGS })
                page == Page.BENCHMARK -> BenchmarkScreen(app, onBack = { page = Page.SETTINGS })
                conn is Conn.Connected || conn is Conn.Reconnecting -> TalkScreen(app, onSettings = { page = Page.SETTINGS })
                else -> DiscoveryScreen(app, onSettings = { page = Page.SETTINGS })
            }
        }

        // ---- consent: incoming connection request
        (conn as? Conn.Incoming)?.let { c ->
            AlertDialog(
                onDismissRequest = {},
                containerColor = C.Surface,
                title = { Text("Connection request", color = C.Text) },
                text = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Avatar(c.peer.name, 72.dp)
                        VSpace(12.dp)
                        Text(c.peer.name, color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("${c.peer.lang.native} · ${c.peer.lang.english} · ${c.peer.transport.label}", color = C.Text2)
                        VSpace(8.dp)
                        Text("wants to talk with you. Your speech will be sent to this phone as text.", color = C.Text2,
                            textAlign = TextAlign.Center)
                    }
                },
                confirmButton = {
                    Button(onClick = { app.session.acceptIncoming() }, colors = ButtonDefaults.buttonColors(containerColor = C.Green)) {
                        Text("Accept", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = { TextButton(onClick = { app.session.rejectIncoming() }) { Text("Reject", color = C.Red) } },
            )
        }

        // ---- the other phone asks to switch to full-duplex phone mode
        modeReq?.let { m ->
            AlertDialog(
                onDismissRequest = { app.session.answerModeRequest(false) },
                containerColor = C.Surface,
                title = { Text(if (m == Mode.DUPLEX) "Switch to Phone mode?" else "Switch mode?", color = C.Text) },
                text = { Text("Both of you can talk at the same time. Your microphone stays on until you mute it or end the call.", color = C.Text2) },
                confirmButton = { Button(onClick = { app.session.answerModeRequest(true) }) { Text("Switch") } },
                dismissButton = { TextButton(onClick = { app.session.answerModeRequest(false) }) { Text("Stay on walkie-talkie") } },
            )
        }

        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 90.dp))

        // ---- full-screen SOS alert (cannot be missed; Acknowledge to dismiss)
        sos?.let { a ->
            val pulse = rememberInfiniteTransition(label = "sos")
            val s by pulse.animateFloat(0.9f, 1.1f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "s")
            BackHandler {}
            Column(
                Modifier.fillMaxSize().background(Color(0xFFB0001A)).safeDrawingPadding().padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = Color.White, modifier = Modifier.size(120.dp).scale(s))
                VSpace(16.dp)
                Text("SOS", color = Color.White, fontSize = 56.sp, fontWeight = FontWeight.Black)
                Text("from ${a.from}", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Text(a.lang.native + if (a.viaBroadcast) " · nearby broadcast" else "", color = Color.White.copy(alpha = 0.8f))
                VSpace(24.dp)
                Box(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.25f), RoundedCornerShape(20.dp)).padding(20.dp)) {
                    Text(a.text, color = Color.White, fontSize = 26.sp, lineHeight = 34.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(36.dp))
                Button(
                    onClick = { app.session.acknowledgeSos() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White),
                    modifier = Modifier.fillMaxWidth().height(60.dp),
                ) { Text("Acknowledge", color = Color(0xFFB0001A), fontSize = 20.sp, fontWeight = FontWeight.Bold) }
            }
        }
    }
}
