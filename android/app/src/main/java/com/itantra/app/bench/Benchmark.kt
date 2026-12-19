package com.itantra.app.bench

import android.content.Context
import android.os.Debug
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import com.itantra.app.core.Lang
import com.itantra.app.core.TextPack
import com.itantra.app.net.PType
import com.itantra.app.net.Packet
import com.itantra.app.speech.SttEngine
import com.itantra.app.speech.TtsEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class LangResult(
    val lang: Lang,
    val ttsRtf: Double,
    val ttsAudioSec: Double,
    val sttRtf: Double,
    val roundTripCer: Double,
    val roundTripWer: Double,
    val recognised: String,
    val utf8Bytes: Int,
    val packedBytes: Int,
    val packetBytes: Int,
    /** What language detection heard in the TTS audio ("ta 0.96"), or "" when it is not loaded. */
    val detected: String = "",
    val detectedOk: Boolean = true,
)

data class DeviceResult(val apkMb: Double, val peakPssMb: Double, val idleCpuPct: Double?, val idleCpuOneCorePct: Double?, val cores: Int)

/**
 * On-device benchmark for the CH-78 metrics:
 *  - TTS RTF and STT RTF (processing time / audio duration; < 1 is faster than real time)
 *  - TTS intelligibility as a round trip: the TTS output is fed to the STT and compared with the input text
 *    (CER / WER; lower is better). A read-aloud test measures STT WER on a real voice.
 *  - Peak RAM (PSS), APK size, idle CPU while connected/listening but not talking, bytes on the wire.
 */
class Benchmark(private val context: Context, private val stt: SttEngine, private val tts: TtsEngine,
                private val lid: com.itantra.app.speech.LidEngine? = null) {
    @Volatile private var peakPssKb = 0L

    fun apkMb(): Double = File(context.applicationInfo.sourceDir).length() / 1_048_576.0

    /** Runs TTS -> STT for [lang]. Loads that language's STT model (the caller restores the user's language). */
    suspend fun runLanguage(lang: Lang): LangResult {
        stt.load(lang)
        val text = lang.sampleText
        val t0 = SystemClock.elapsedRealtimeNanos()
        val wav = tts.synthesize(text, lang) ?: FloatArray(0)
        val ttsSec = (SystemClock.elapsedRealtimeNanos() - t0) / 1e9
        val audioSec = wav.size / tts.sampleRate().toDouble()
        val pcm16k = resample(wav, tts.sampleRate(), SttEngine.SAMPLE_RATE)
        val t1 = SystemClock.elapsedRealtimeNanos()
        val heard = if (pcm16k.isNotEmpty()) stt.transcribe(pcm16k) else ""
        val sttSec = (SystemClock.elapsedRealtimeNanos() - t1) / 1e9
        val det = if (pcm16k.isNotEmpty()) lid?.scores(pcm16k)?.firstOrNull() else null
        val packed = TextPack.encode(text, lang)
        val packet = Packet(PType.TEXT, 1, 1, lang = lang.ordinal, body = packed).toBytes()
        return LangResult(
            lang = lang,
            ttsRtf = if (audioSec > 0) ttsSec / audioSec else Double.NaN,
            ttsAudioSec = audioSec,
            sttRtf = if (audioSec > 0) sttSec / audioSec else Double.NaN,
            roundTripCer = Metrics.cer(text, heard),
            roundTripWer = Metrics.wer(text, heard),
            recognised = heard,
            utf8Bytes = text.toByteArray().size,
            packedBytes = packed.size,
            packetBytes = packet.size + 1 + 2 + 12 + 16,   // + frame header + AES-GCM nonce and tag
            detected = det?.let { "${it.first.code} ${"%.2f".format(it.second)}" } ?: "",
            detectedOk = det == null || det.first == lang || (lang in setOf(Lang.HI, Lang.UR) && det.first in setOf(Lang.HI, Lang.UR)),
        )
    }

    /** Samples PSS every 200 ms while [block] runs. */
    suspend fun <T> trackPeak(scope: CoroutineScope, block: suspend () -> T): Pair<T, Double> {
        peakPssKb = Debug.getPss()
        val job = scope.launch(Dispatchers.Default) {
            while (isActive) { peakPssKb = maxOf(peakPssKb, Debug.getPss()); delay(200) }
        }
        val r = block()
        job.cancel()
        peakPssKb = maxOf(peakPssKb, Debug.getPss())
        return r to peakPssKb / 1024.0
    }

    /** Process CPU use over [seconds] of idling: % of the whole CPU, and % of one core. */
    suspend fun idleCpu(seconds: Int = 10): Pair<Double, Double>? {
        val hz = try { Os.sysconf(OsConstants._SC_CLK_TCK).toDouble() } catch (_: Exception) { 100.0 }
        val a = cpuTicks() ?: return null
        val w0 = SystemClock.elapsedRealtime()
        delay(seconds * 1000L)
        val b = cpuTicks() ?: return null
        val wall = (SystemClock.elapsedRealtime() - w0) / 1000.0
        val oneCore = (b - a) / hz / wall * 100.0
        return oneCore / Runtime.getRuntime().availableProcessors() to oneCore
    }

    private fun cpuTicks(): Long? = try {
        val f = File("/proc/self/stat").readText()
        val parts = f.substring(f.lastIndexOf(')') + 2).split(' ')
        parts[11].toLong() + parts[12].toLong()        // utime + stime (fields 14 and 15)
    } catch (_: Exception) { null }

    companion object {
        fun resample(x: FloatArray, from: Int, to: Int): FloatArray {
            if (x.isEmpty() || from == to) return x
            val n = (x.size.toLong() * to / from).toInt()
            val out = FloatArray(n)
            val ratio = from.toDouble() / to
            for (i in 0 until n) {
                val p = i * ratio
                val j = p.toInt()
                val f = (p - j).toFloat()
                out[i] = if (j + 1 < x.size) x[j] * (1 - f) + x[j + 1] * f else x[x.size - 1]
            }
            return out
        }
    }
}

object Metrics {
    private fun norm(s: String) = s.lowercase().replace(Regex("[\\p{P}\\p{S}।॥۔،؟]"), " ").replace(Regex("\\s+"), " ").trim()

    fun wer(ref: String, hyp: String): Double {
        val r = norm(ref).split(' ').filter { it.isNotEmpty() }
        val h = norm(hyp).split(' ').filter { it.isNotEmpty() }
        if (r.isEmpty()) return if (h.isEmpty()) 0.0 else 1.0
        return edit(r, h).toDouble() / r.size
    }

    fun cer(ref: String, hyp: String): Double {
        val r = norm(ref).replace(" ", "").codePoints().toArray().toList()
        val h = norm(hyp).replace(" ", "").codePoints().toArray().toList()
        if (r.isEmpty()) return if (h.isEmpty()) 0.0 else 1.0
        return edit(r, h).toDouble() / r.size
    }

    private fun <T> edit(a: List<T>, b: List<T>): Int {
        var prev = IntArray(b.size + 1) { it }
        for (i in 1..a.size) {
            val cur = IntArray(b.size + 1)
            cur[0] = i
            for (j in 1..b.size) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return prev[b.size]
    }
}
