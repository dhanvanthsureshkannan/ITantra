package com.itantra.app.ui.screens

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itantra.app.BuildConfig
import com.itantra.app.ITantraApp
import com.itantra.app.core.Lang
import com.itantra.app.service.CommService
import com.itantra.app.ui.Page
import com.itantra.app.ui.SectionCard
import com.itantra.app.ui.VSpace
import com.itantra.app.ui.theme.C

@Composable
fun TopBar(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = C.Text) }
        Text(title, color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun SettingsScreen(app: ITantraApp, onBack: () -> Unit, onOpen: (Page) -> Unit) {
    val s by app.prefs.settings.collectAsState()
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(s.name) }
    var sos by remember { mutableStateOf(s.sosText) }
    var langOpen by remember { mutableStateOf(false) }
    val fieldColors = OutlinedTextFieldDefaults.colors(focusedBorderColor = C.Cyan, unfocusedBorderColor = C.Border,
        focusedTextColor = C.Text, unfocusedTextColor = C.Text)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TopBar("Settings", onBack)
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("Your name", color = C.Text2)
            OutlinedTextField(name, { name = it.take(24); app.prefs.update { p -> p.copy(name = name.trim()) }; app.session.publishRecord() },
                singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors)
            VSpace(16.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Detect my language automatically", color = C.Text)
                    Text("Speak any of the 11 languages", color = C.Text2, fontSize = 12.sp)
                }
                Switch(s.autoDetect, { v -> app.setAutoDetect(v) }, colors = SwitchDefaults.colors(checkedTrackColor = C.Cyan))
            }
            VSpace(8.dp)
            Text(if (s.autoDetect) "Your main language (used first, and for Hindi / Urdu)" else "Your language", color = C.Text2)
            Row(Modifier.fillMaxWidth().clickable { langOpen = true }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${s.lang.native} · ${s.lang.english}", color = C.Text, fontSize = 18.sp, modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = C.Text2)
                DropdownMenu(langOpen, { langOpen = false }) {
                    Lang.entries.forEach { l -> DropdownMenuItem({ Text("${l.native} · ${l.english}") }, { langOpen = false; app.changeLanguage(l) }) }
                }
            }
            VSpace(8.dp)
            Text("SOS message (empty = \"${s.lang.sosText}\")", color = C.Text2)
            OutlinedTextField(sos, { sos = it.take(120); app.prefs.update { p -> p.copy(sosText = sos) } },
                modifier = Modifier.fillMaxWidth(), colors = fieldColors, placeholder = { Text(s.lang.sosText) })
            VSpace(16.dp)
            Text("Speaking speed: ${"%.1f".format(s.ttsSpeed)}×", color = C.Text2)
            Slider(s.ttsSpeed, { v -> app.prefs.update { it.copy(ttsSpeed = (v * 10).toInt() / 10f) } }, valueRange = 0.7f..1.5f,
                colors = SliderDefaults.colors(thumbColor = C.Cyan, activeTrackColor = C.Cyan))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Play messages automatically", color = C.Text)
                    Text("Recommended for people who cannot read", color = C.Text2, fontSize = 12.sp)
                }
                Switch(s.autoPlay, { v -> app.prefs.update { it.copy(autoPlay = v) } }, colors = SwitchDefaults.colors(checkedTrackColor = C.Cyan))
            }
            VSpace(20.dp)
            SectionCard {
                Column {
                    Link("Benchmark (WER, RTF, RAM, APK size, idle CPU)") { onOpen(Page.BENCHMARK) }
                    Link("Licences & credits") { onOpen(Page.LICENCES) }
                    Link("Stop iTantra (stops discovery and SOS listening)") {
                        ctx.startService(Intent(ctx, CommService::class.java).setAction(CommService.ACTION_STOP))
                    }
                }
            }
            VSpace(12.dp)
            Text("iTantra ${BuildConfig.VERSION_NAME} · works fully offline · no data leaves your phones except to the phone you connect to",
                color = C.Text2, fontSize = 12.sp)
            VSpace(24.dp)
        }
    }
}

@Composable
private fun Link(label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = C.Text, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = C.Text2)
    }
}
