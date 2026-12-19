package com.itantra.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itantra.app.R
import com.itantra.app.ui.theme.C
import kotlinx.coroutines.launch

@Composable
fun AppHeader(onSettings: (() -> Unit)?, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.ic_logo_mark), contentDescription = null, modifier = Modifier.size(40.dp))
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text("iTantra", fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = C.Text)
            Text("Speak • Share • Stay Connected", fontSize = 12.sp, color = C.Text2)
        }
        trailing()
        if (onSettings != null) {
            IconButton(onClick = onSettings, modifier = Modifier.size(44.dp).clip(CircleShape).background(C.Surface)
                .border(1.dp, C.Border, CircleShape)) {
                Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = C.Text)
            }
        }
    }
}

@Composable
fun Pill(modifier: Modifier = Modifier, border: Color = C.Border, bg: Color = C.Surface, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.clip(RoundedCornerShape(50)).background(bg).border(1.dp, border, RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
fun Dot(color: Color, size: Dp = 9.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color))
}

@Composable
fun SignalBars(bars: Int, modifier: Modifier = Modifier) {
    val color = when { bars >= 3 -> C.Green; bars == 2 -> C.Amber; else -> C.Red }
    Canvas(modifier.size(width = 22.dp, height = 16.dp)) {
        val w = size.width / 4f
        for (i in 0 until 4) {
            val h = size.height * (i + 1) / 4f
            drawRoundRect(
                color = if (i < bars) color else C.Disabled,
                topLeft = Offset(i * w + w * 0.15f, size.height - h),
                size = Size(w * 0.7f, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f, 3f),
            )
        }
    }
}

/** Initial-letter avatar (no photos: nothing is sent over the slow link). */
@Composable
fun Avatar(name: String, size: Dp = 56.dp, ring: Color? = null, onlineDot: Boolean = false) {
    val palette = listOf(Color(0xFF0EA5E9), Color(0xFF8B5CF6), Color(0xFFF59E0B), Color(0xFF10B981), Color(0xFFEC4899), Color(0xFF6366F1))
    val bg = palette[(name.hashCode() and 0x7fffffff) % palette.size]
    Box(contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(size).clip(CircleShape)
                .then(if (ring != null) Modifier.border(3.dp, ring, CircleShape) else Modifier)
                .padding(if (ring != null) 4.dp else 0.dp)
                .clip(CircleShape).background(bg),
            contentAlignment = Alignment.Center,
        ) {
            Text(name.trim().take(1).uppercase().ifEmpty { "?" }, color = Color.White, fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.4f).sp)
        }
        if (onlineDot) Box(Modifier.align(Alignment.BottomEnd).size(14.dp).clip(CircleShape).background(C.Bg).padding(2.dp)
            .clip(CircleShape).background(C.Green))
    }
}

/** Two-option segmented control (Wi-Fi Direct / Bluetooth, Walkie-Talkie / Phone). */
@Composable
fun Segmented(
    left: String, right: String, selectedLeft: Boolean,
    onLeft: () -> Unit, onRight: () -> Unit,
    leftIcon: (@Composable () -> Unit)? = null, rightIcon: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(C.Surface).border(1.dp, C.Border, RoundedCornerShape(50)).padding(4.dp)) {
        SegItem(left, selectedLeft, onLeft, leftIcon, Modifier.weight(1f))
        SegItem(right, !selectedLeft, onRight, rightIcon, Modifier.weight(1f))
    }
}

@Composable
private fun SegItem(label: String, selected: Boolean, onClick: () -> Unit, icon: (@Composable () -> Unit)?, modifier: Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(50))
            .background(if (selected) androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF1D4ED8), C.TabBlue))
            else androidx.compose.ui.graphics.SolidColor(Color.Transparent))
            .then(if (selected) Modifier.border(1.dp, Color(0xFF3B82F6), RoundedCornerShape(50)) else Modifier)
            .clickable(onClick = onClick).padding(vertical = 11.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { icon(); Spacer(Modifier.width(8.dp)) }
        Text(label, color = if (selected) C.Text else C.Text2, style = MaterialTheme.typography.labelLarge, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Hold-to-confirm SOS button: must be held for [holdMs] (prevents accidental alerts). A ring fills while held.
 */
@Composable
fun SosHoldButton(subtitle: String, active: Boolean, modifier: Modifier = Modifier, holdMs: Int = 2000, onTriggered: () -> Unit) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Row(
        modifier.clip(RoundedCornerShape(20.dp)).background(C.RedDeep).border(BorderStroke(1.5.dp, C.Red.copy(alpha = 0.8f)), RoundedCornerShape(20.dp))
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    val job = scope.launch {
                        progress.snapTo(0f)
                        progress.animateTo(1f, tween(holdMs, easing = LinearEasing))
                        onTriggered()
                        progress.snapTo(0f)
                    }
                    tryAwaitRelease()
                    if (progress.value < 1f) { job.cancel(); scope.launch { progress.animateTo(0f, tween(200)) } }
                })
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(40.dp)) {
            Canvas(Modifier.size(40.dp)) {
                drawArc(C.Red.copy(alpha = 0.25f), 0f, 360f, false, style = Stroke(4.dp.toPx()))
                drawArc(C.Red, -90f, 360f * progress.value, false, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
            }
            Icon(Icons.Filled.Warning, contentDescription = null, tint = C.Red, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(if (active) "SOS BROADCASTING" else "SOS  Emergency Alert", color = C.Red, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(subtitle, color = C.Text2, fontSize = 12.sp, maxLines = 2)
        }
    }
}

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(C.Surface).border(1.dp, C.Border, RoundedCornerShape(20.dp)).padding(16.dp)) {
        content()
    }
}

@Composable
fun VSpace(h: Dp) = Spacer(Modifier.height(h))
