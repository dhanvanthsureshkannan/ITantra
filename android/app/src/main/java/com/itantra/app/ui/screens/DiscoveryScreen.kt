package com.itantra.app.ui.screens

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itantra.app.ITantraApp
import com.itantra.app.core.Lang
import com.itantra.app.net.NearbyPeer
import com.itantra.app.net.TransportKind
import com.itantra.app.session.Conn
import com.itantra.app.ui.AppHeader
import com.itantra.app.ui.Dot
import com.itantra.app.ui.Pill
import com.itantra.app.ui.SectionCard
import com.itantra.app.ui.Segmented
import com.itantra.app.ui.SosHoldButton
import com.itantra.app.ui.VSpace
import com.itantra.app.ui.theme.C
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun DiscoveryScreen(app: ITantraApp, onSettings: () -> Unit) {
    val s = app.session
    val settings by app.prefs.settings.collectAsState()
    val transport by s.transport.collectAsState()
    val peers by s.peers.collectAsState()
    val conn by s.conn.collectAsState()
    val wifiOn by s.wifi.enabled.collectAsState()
    val wifiScanning by s.wifi.scanning.collectAsState()
    val btScanning by s.bluetooth.scanning.collectAsState()
    val wifiErr by s.wifi.lastError.collectAsState()
    val btErr by s.bluetooth.lastError.collectAsState()
    val sosOn by s.sosBroadcasting.collectAsState()
    val modelsReady by app.modelsReady.collectAsState()
    val ctx = LocalContext.current
    var confirm by remember { mutableStateOf<NearbyPeer?>(null) }
    var waitedLong by remember { mutableStateOf(false) }
    LaunchedEffect(transport) { waitedLong = false; delay(10_000); waitedLong = true }

    val scanning = if (transport == TransportKind.WIFI_DIRECT) wifiScanning else btScanning
    val outgoing = conn as? Conn.Outgoing

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        AppHeader(onSettings = onSettings)
        Column(Modifier.padding(horizontal = 20.dp)) {
            // Who I am, as other phones see me.
            Pill(Modifier.fillMaxWidth()) {
                Dot(C.Green)
                Text("You: ${settings.name} · ${settings.lang.native} · Visible", color = C.Text, fontSize = 14.sp,
                    modifier = Modifier.weight(1f))
                if (!modelsReady) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = C.Cyan)
                    Text("Loading voice", color = C.Text2, fontSize = 12.sp)
                }
            }
            VSpace(12.dp)
            Segmented(
                "Wi-Fi Direct", "Bluetooth", transport == TransportKind.WIFI_DIRECT,
                onLeft = { s.setTransport(TransportKind.WIFI_DIRECT) },
                onRight = { s.setTransport(TransportKind.BLUETOOTH) },
                leftIcon = { Icon(Icons.Filled.Wifi, null, tint = C.Text, modifier = Modifier.size(18.dp)) },
                rightIcon = { Icon(Icons.Filled.Bluetooth, null, tint = C.Text, modifier = Modifier.size(18.dp)) },
            )
            VSpace(18.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Nearby Device Discovery", color = C.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                Pill(Modifier.clickable { s.rescan() }, border = if (scanning) C.Green.copy(alpha = 0.6f) else C.Border) {
                    if (scanning) Text("Scanning…", color = C.Green, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    else Text("Rescan", color = C.Text, fontSize = 13.sp)
                    Icon(Icons.Filled.Refresh, null, tint = C.Text2, modifier = Modifier.size(16.dp))
                }
            }

            // Problems that stop discovery.
            val problem = when {
                transport == TransportKind.WIFI_DIRECT && !wifiOn -> "Wi-Fi is off. Turn on Wi-Fi (no internet needed) to find nearby phones."
                transport == TransportKind.BLUETOOTH && !s.bluetooth.enabled -> "Bluetooth is off. Turn it on to find nearby phones."
                (if (transport == TransportKind.WIFI_DIRECT) wifiErr else btErr) == "permission" -> "iTantra needs the Nearby devices permission."
                else -> null
            }
            if (problem != null) {
                VSpace(12.dp)
                SectionCard {
                    Column {
                        Text(problem, color = C.Amber)
                        VSpace(8.dp)
                        TextButton(onClick = {
                            val i = when {
                                problem.startsWith("Wi-Fi") -> Intent(Settings.ACTION_WIFI_SETTINGS)
                                problem.startsWith("Bluetooth") -> Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                                else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${ctx.packageName}"))
                            }
                            try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
                        }) { Text("Fix it", color = C.Cyan) }
                    }
                }
            }

            VSpace(8.dp)
            Radar(peers, onTap = { confirm = it })

            // Legend
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Dot(C.Green, 8.dp); Text(" Available   ", color = C.Text2, fontSize = 12.sp)
                Dot(C.Cyan, 8.dp); Text(" Connecting   ", color = C.Text2, fontSize = 12.sp)
                Dot(C.Amber, 8.dp); Text(" Busy", color = C.Text2, fontSize = 12.sp)
            }
            if (peers.isEmpty() && waitedLong) {
                VSpace(8.dp)
                Text("No phones found yet. Ask the other person to open iTantra on this screen" +
                    if (transport == TransportKind.BLUETOOTH) " and make their phone visible." else ".",
                    color = C.Text2, fontSize = 13.sp, modifier = Modifier.fillMaxWidth())
            }
            if (transport == TransportKind.BLUETOOTH) {
                TextButton(onClick = {
                    try {
                        ctx.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                            .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (_: Exception) {}
                }) { Text("Make this phone visible over Bluetooth", color = C.Cyan) }
            }

            // Reconnect to the last person.
            val last = peers.firstOrNull { it.address == settings.lastPeerAddress && settings.lastPeerAddress.isNotEmpty() }
            if (last != null && outgoing == null) {
                VSpace(8.dp)
                Pill(Modifier.clickable { s.connectTo(last) }, border = C.Cyan.copy(alpha = 0.5f)) {
                    Icon(Icons.Filled.Refresh, null, tint = C.Cyan, modifier = Modifier.size(16.dp))
                    Text("Reconnect to ${last.name}", color = C.Cyan)
                }
            }

            if (outgoing != null) {
                VSpace(12.dp)
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = C.Cyan)
                        Spacer(Modifier.width(12.dp))
                        Text(if (outgoing.waitingAccept) "Request sent to ${outgoing.name}… waiting for Accept"
                        else "Connecting to ${outgoing.name}…", color = C.Text, modifier = Modifier.weight(1f))
                        TextButton(onClick = { s.cancelOutgoing() }) { Text("Cancel", color = C.Red) }
                    }
                }
            }

            VSpace(16.dp)
            SosHoldButton(
                subtitle = if (sosOn) "Alerting every nearby iTantra phone. Hold again to resend."
                else "Hold 2 s · Priority delivery · Max-volume alert on every nearby phone",
                active = sosOn,
                modifier = Modifier.fillMaxWidth(),
            ) { s.sendSos() }
            if (sosOn) TextButton(onClick = { s.stopSosBroadcast() }) { Text("Stop SOS broadcast", color = C.Text2) }
            VSpace(24.dp)
        }
    }

    confirm?.let { p ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            containerColor = C.Surface,
            title = { Text("Connect to ${p.name}?", color = C.Text) },
            text = {
                Text(listOfNotNull(Lang.fromCode(p.langCode)?.let { "${it.native} · ${it.english}" }, p.transport.label)
                    .joinToString(" · ") + "\n\nThey will be asked to accept.", color = C.Text2)
            },
            confirmButton = {
                Button(onClick = { s.connectTo(p); confirm = null }, enabled = !p.busy,
                    colors = ButtonDefaults.buttonColors(containerColor = C.Cyan, contentColor = C.BgDeep)) {
                    Text(if (p.busy) "Busy" else "Connect", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel", color = C.Text2) } },
        )
    }
}

@Composable
private fun Radar(peers: List<NearbyPeer>, onTap: (NearbyPeer) -> Unit) {
    val sweep = rememberInfiniteTransition(label = "radar")
    val angle by sweep.animateFloat(0f, 360f, infiniteRepeatable(tween(3200, easing = LinearEasing)), label = "a")
    val pulse by sweep.animateFloat(0.85f, 1f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "p")
    var size by remember { mutableStateOf(IntSize.Zero) }

    Box(Modifier.fillMaxWidth().aspectRatio(1f).onSizeChanged { size = it }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val r = size.width.coerceAtMost(size.height) / 2f * 0.96f
            for (k in 1..4) drawCircle(C.Mint.copy(alpha = 0.10f + 0.04f * k), radius = r * k / 4f, center = c, style = Stroke(1.5f))
            rotate(angle, c) {
                drawArc(
                    brush = Brush.sweepGradient(0f to Color.Transparent, 0.82f to Color.Transparent, 1f to C.Mint.copy(alpha = 0.45f), center = c),
                    startAngle = 0f, sweepAngle = 360f, useCenter = true,
                    topLeft = Offset(c.x - r, c.y - r), size = androidx.compose.ui.geometry.Size(r * 2, r * 2),
                )
            }
        }
        // Centre
        Box(Modifier.size(96.dp * pulse).clip(CircleShape).background(C.BgDeep).border(2.dp, C.Cyan.copy(alpha = 0.7f), CircleShape),
            contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("((•))", color = C.Cyan, fontSize = 12.sp)
                Text("Radar", color = C.Cyan, fontWeight = FontWeight.SemiBold)
            }
        }
        // Peers: the angle is decorative (a phone cannot tell direction); distance from the centre follows
        // Bluetooth signal strength when known.
        val half = size.width / 2f
        peers.forEachIndexed { i, p ->
            val a = Math.toRadians(((p.address.hashCode() and 0x7fffffff) % 360 + i * 47).toDouble())
            val ring = p.rssi?.let { ((-p.rssi - 40) / 60f).coerceIn(0.35f, 0.9f) } ?: 0.66f
            val x = (cos(a) * half * ring).toFloat()
            val y = (sin(a) * half * ring).toFloat()
            val dot = if (p.busy) C.Amber else C.Green
            Box(Modifier.offset { IntOffset(x.roundToInt(), y.roundToInt()) }) {
                Column(
                    Modifier.clip(RoundedCornerShape(14.dp)).background(C.Surface.copy(alpha = 0.92f))
                        .border(1.dp, C.Border, RoundedCornerShape(14.dp)).clickable { onTap(p) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Dot(dot, 9.dp)
                    Text(p.name, color = C.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                    Lang.fromCode(p.langCode)?.let { Text(it.native, color = C.Text2, fontSize = 12.sp) }
                }
            }
        }
    }
}
