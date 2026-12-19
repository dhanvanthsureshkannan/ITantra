package com.itantra.app.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import com.itantra.app.ITantraApp
import com.itantra.app.core.Lang
import com.itantra.app.net.BluetoothLink
import com.itantra.app.net.WifiDirect
import com.itantra.app.ui.AppHeader
import com.itantra.app.ui.VSpace
import com.itantra.app.ui.theme.C

fun allPermissions(): Array<String> {
    val p = mutableSetOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.ACCESS_FINE_LOCATION)
    p += WifiDirect.requiredPermissions()
    p += BluetoothLink.requiredPermissions()
    if (Build.VERSION.SDK_INT >= 33) p += Manifest.permission.POST_NOTIFICATIONS
    return p.toTypedArray()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(app: ITantraApp) {
    val current = app.prefs.current
    var name by remember { mutableStateOf(current.name) }
    var lang by remember { mutableStateOf(current.lang) }
    var auto by remember { mutableStateOf(current.autoDetect) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        app.prefs.update { it.copy(onboarded = true, name = name.trim(), lang = lang, autoDetect = auto) }
        app.changeLanguage(lang)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        AppHeader(onSettings = null)
        Column(Modifier.padding(20.dp)) {
            Text("Talk without internet", color = C.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            VSpace(6.dp)
            Text("Speak in your language. iTantra turns it into text on your phone, sends it to a nearby phone, " +
                "and that phone speaks it aloud. No mobile network or internet needed.", color = C.Text2)
            VSpace(24.dp)

            Text("Your name", color = C.Text, fontWeight = FontWeight.SemiBold)
            VSpace(8.dp)
            OutlinedTextField(
                value = name, onValueChange = { name = it.take(24) }, singleLine = true,
                placeholder = { Text("e.g. Arjun") },
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = C.Cyan, unfocusedBorderColor = C.Border,
                    focusedTextColor = C.Text, unfocusedTextColor = C.Text),
            )
            VSpace(20.dp)
            Text("Your main language", color = C.Text, fontWeight = FontWeight.SemiBold)
            VSpace(8.dp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Lang.entries.forEach { l ->
                    val sel = l == lang
                    Column(
                        Modifier.clip(RoundedCornerShape(16.dp))
                            .background(if (sel) C.TabBlue.copy(alpha = 0.25f) else C.Surface)
                            .border(1.5.dp, if (sel) C.Cyan else C.Border, RoundedCornerShape(16.dp))
                            .clickable { lang = l }.padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(l.native, color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text(l.english, color = C.Text2, fontSize = 12.sp)
                    }
                }
            }
            VSpace(16.dp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Detect my language automatically", color = C.Text, fontWeight = FontWeight.SemiBold)
                    Text("Speak any of the 11 languages; iTantra hears which one and keeps using it", color = C.Text2, fontSize = 12.sp)
                }
                Switch(auto, { auto = it }, colors = SwitchDefaults.colors(checkedTrackColor = C.Cyan))
            }
            VSpace(24.dp)
            Text("iTantra needs the microphone and nearby-device access (Wi-Fi Direct / Bluetooth). " +
                "Everything stays on your phones.", color = C.Text2, fontSize = 13.sp)
            VSpace(16.dp)
            Button(
                onClick = { launcher.launch(allPermissions()) },
                enabled = name.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = C.Cyan, contentColor = C.BgDeep),
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text("Allow & continue", fontWeight = FontWeight.Bold, fontSize = 17.sp) }
            VSpace(30.dp)
        }
    }
}
