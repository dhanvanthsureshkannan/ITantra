package com.itantra.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itantra.app.ITantraApp
import com.itantra.app.bench.Benchmark
import com.itantra.app.bench.DeviceResult
import com.itantra.app.bench.LangResult
import com.itantra.app.bench.Metrics
import com.itantra.app.core.Lang
import com.itantra.app.ui.SectionCard
import com.itantra.app.ui.VSpace
import com.itantra.app.ui.theme.C
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BenchmarkScreen(app: ITantraApp, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val bench = remember { Benchmark(app, app.stt, app.tts, app.lid) }
    val settings by app.prefs.settings.collectAsState()
    var status by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    val results = remember { mutableStateListOf<LangResult>() }
    var device by remember { mutableStateOf<DeviceResult?>(null) }
    var readResult by remember { mutableStateOf<Pair<String, Double>?>(null) }
    var recording by remember { mutableStateOf(false) }
    val recorded = remember { StringBuilder() }

    fun run(langs: List<Lang>) {
        if (running) return
        running = true
        results.clear(); device = null
        scope.launch {
            val (_, peak) = bench.trackPeak(scope) {
                withContext(Dispatchers.Default) {
                    for (l in langs) {
                        status = "Testing ${l.english}…"
                        results += bench.runLanguage(l)
                    }
                    app.stt.load(app.prefs.current.lang)      // back to the user's language
                }
            }
            status = "Measuring idle CPU for 10 s — please don't touch the phone…"
            val cpu = bench.idleCpu(10)
            device = DeviceResult(bench.apkMb(), peak, cpu?.first, cpu?.second, Runtime.getRuntime().availableProcessors())
            status = "Done"
            running = false
        }
    }

    fun report(): String = buildString {
        appendLine("iTantra benchmark (${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE})")
        device?.let {
            appendLine("APK size: ${"%.1f".format(it.apkMb)} MB | Peak RAM (PSS): ${"%.0f".format(it.peakPssMb)} MB | " +
                "Idle CPU: ${it.idleCpuPct?.let { v -> "%.2f".format(v) } ?: "n/a"}% of ${it.cores} cores")
        }
        appendLine("lang | TTS RTF | STT RTF | round-trip CER | round-trip WER | UTF-8 B | packed B | on-air B | detected")
        results.forEach { r ->
            appendLine("${r.lang.code} | ${"%.3f".format(r.ttsRtf)} | ${"%.3f".format(r.sttRtf)} | ${"%.1f".format(r.roundTripCer * 100)}% | " +
                "${"%.1f".format(r.roundTripWer * 100)}% | ${r.utf8Bytes} | ${r.packedBytes} | ${r.packetBytes} | ${r.detected}")
        }
        readResult?.let { appendLine("Read-aloud WER (${settings.lang.code}): ${"%.1f".format(it.second * 100)}% — heard: ${it.first}") }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TopBar("Benchmark", onBack)
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("Runs fully on this phone. RTF = processing time ÷ audio length (below 1 = faster than real time). " +
                "Round trip = TTS speech fed back into STT: a proxy for TTS intelligibility.", color = C.Text2, fontSize = 13.sp)
            VSpace(12.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { run(listOf(settings.lang)) }, enabled = !running,
                    colors = ButtonDefaults.buttonColors(containerColor = C.Cyan, contentColor = C.BgDeep)) { Text("My language") }
                OutlinedButton(onClick = { run(Lang.entries) }, enabled = !running) { Text("All 11 languages", color = C.Text) }
            }
            if (status.isNotEmpty()) { VSpace(8.dp); Text(status, color = C.Amber) }
            VSpace(12.dp)

            device?.let { d ->
                SectionCard {
                    Column {
                        Metric("APK size", "${"%.1f".format(d.apkMb)} MB")
                        Metric("Peak RAM (PSS)", "${"%.0f".format(d.peakPssMb)} MB")
                        Metric("Idle CPU", d.idleCpuPct?.let { "${"%.2f".format(it)}% (${"%.1f".format(d.idleCpuOneCorePct)}% of one core)" } ?: "n/a")
                    }
                }
                VSpace(10.dp)
            }
            results.forEach { r ->
                SectionCard {
                    Column {
                        Text("${r.lang.native} · ${r.lang.english}", color = C.Text, fontWeight = FontWeight.Bold)
                        Metric("TTS RTF", "%.3f (%.1f s audio)".format(r.ttsRtf, r.ttsAudioSec))
                        Metric("STT RTF", "%.3f".format(r.sttRtf))
                        Metric("Round-trip CER / WER", "%.1f%% / %.1f%%".format(r.roundTripCer * 100, r.roundTripWer * 100))
                        if (r.detected.isNotEmpty()) Metric("Language detected", r.detected + if (r.detectedOk) " ✓" else " ✗")
                        Metric("Bytes: UTF-8 → packed → on air", "${r.utf8Bytes} → ${r.packedBytes} → ${r.packetBytes}")
                        Text("Heard: ${r.recognised}", color = C.Text2, fontSize = 13.sp)
                    }
                }
                VSpace(10.dp)
            }

            // ---- read-aloud WER test on a real voice
            SectionCard {
                Column {
                    Text("Read-aloud WER test (${settings.lang.native})", color = C.Text, fontWeight = FontWeight.Bold)
                    VSpace(6.dp)
                    Text("Hold the button and read this sentence:", color = C.Text2, fontSize = 13.sp)
                    Text(settings.lang.sampleText, color = C.Text, fontSize = 18.sp)
                    VSpace(10.dp)
                    Box(
                        Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(26.dp))
                            .background(if (recording) C.Green else C.Surface2)
                            .pointerInput(running) {
                                awaitEachGesture {
                                    awaitFirstDown()
                                    if (!running) {
                                        recording = true; recorded.clear(); readResult = null
                                        app.session.mic.start(duplex = false, onSentence = { t, _, _ -> synchronized(recorded) { recorded.append(t).append(' ') } }) {
                                            val heard = synchronized(recorded) { recorded.toString().trim() }
                                            readResult = heard to Metrics.wer(settings.lang.sampleText, heard)
                                        }
                                    }
                                    waitForUpOrCancellation()
                                    recording = false
                                    app.session.mic.stop()
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) { Text(if (recording) "Listening… release when done" else "Hold to read aloud", color = C.Text, fontWeight = FontWeight.SemiBold) }
                    readResult?.let { (heard, w) ->
                        VSpace(8.dp)
                        Metric("WER", "%.1f%%".format(w * 100))
                        Text("Heard: $heard", color = C.Text2, fontSize = 13.sp)
                    }
                }
            }
            VSpace(12.dp)
            OutlinedButton(onClick = {
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("iTantra benchmark", report()))
                status = "Results copied"
            }, enabled = results.isNotEmpty() || readResult != null) { Text("Copy results", color = C.Text) }
            VSpace(24.dp)
        }
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = C.Text2, modifier = Modifier.weight(1f), fontSize = 14.sp)
        Text(value, color = C.Text, fontFamily = FontFamily.Monospace, fontSize = 14.sp)
    }
}
