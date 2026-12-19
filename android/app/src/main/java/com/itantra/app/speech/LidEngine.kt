package com.itantra.app.speech

import android.content.Context
import android.util.Log
import com.itantra.app.core.Lang
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** JNI bridge to the language-ID network (app/src/main/cpp/lid_jni.cpp), run on sherpa-onnx's ONNX Runtime. */
object LidNative {
    init {
        System.loadLibrary("onnxruntime")      // from the sherpa-onnx AAR; dlopen()ed again by the JNI code
        System.loadLibrary("tinyvoca_jni")
    }
    @JvmStatic external fun nativeInit(model: ByteArray, threads: Int): Long
    @JvmStatic external fun nativeRelease(handle: Long)
    @JvmStatic external fun nativeLastError(): String
    @JvmStatic external fun nativeRun(handle: Long, features: FloatArray, nFrames: Long): FloatArray?
}

/**
 * Whisper log-mel features exactly as transformers' WhisperFeatureExtractor(chunk_length=4) computes them:
 * 4 s at 16 kHz, n_fft 400, hop 160, periodic Hann window, reflect padding, 80 Slaney mel bins (0-8 kHz),
 * log10, floor at max-8, then (x+4)/4. Output: 80 x 400, mel bin first. Checked against transformers (max diff 1e-7).
 */
object WhisperMel {
    const val SAMPLES = 64_000
    private const val N_FFT = 400
    private const val HOP = 160
    private const val BINS = N_FFT / 2 + 1     // 201
    const val MELS = 80
    const val FRAMES = 400

    private val window = DoubleArray(N_FFT) { 0.5 - 0.5 * cos(2 * PI * it / N_FFT) }
    private val cosT = DoubleArray(BINS * N_FFT)
    private val sinT = DoubleArray(BINS * N_FFT)
    private val filters: Array<DoubleArray>

    init {
        for (k in 0 until BINS) for (n in 0 until N_FFT) {
            val a = 2 * PI * ((k.toLong() * n) % N_FFT) / N_FFT
            cosT[k * N_FFT + n] = cos(a); sinT[k * N_FFT + n] = sin(a)
        }
        fun hzToMel(f: Double) = if (f >= 1000.0) 15.0 + ln(f / 1000.0) / (ln(6.4) / 27.0) else 3.0 * f / 200.0
        fun melToHz(m: Double) = if (m >= 15.0) 1000.0 * exp(ln(6.4) / 27.0 * (m - 15.0)) else 200.0 * m / 3.0
        val top = hzToMel(8000.0)
        val hz = DoubleArray(MELS + 2) { melToHz(top * it / (MELS + 1)) }
        filters = Array(MELS) { m ->
            val lo = hz[m]; val c = hz[m + 1]; val hi = hz[m + 2]
            DoubleArray(BINS) { k ->
                val f = 8000.0 * k / (BINS - 1)
                max(0.0, min((f - lo) / (c - lo), (hi - f) / (hi - c))) * (2.0 / (hi - lo))
            }
        }
    }

    fun features(audio: FloatArray): FloatArray {
        val buf = DoubleArray(SAMPLES)
        val n = min(SAMPLES, audio.size)
        for (i in 0 until n) buf[i] = audio[i].toDouble()
        // reflect padding by N_FFT/2 on both sides
        val pad = N_FFT / 2
        val p = DoubleArray(SAMPLES + 2 * pad)
        for (i in 0 until SAMPLES) p[i + pad] = buf[i]
        for (i in 1..pad) { p[pad - i] = buf[i]; p[pad + SAMPLES - 1 + i] = buf[SAMPLES - 1 - i] }
        // frames that can contain audio; the rest of the (zero-padded) window has zero power
        val busy = min(FRAMES, (n + pad) / HOP + 2)
        val power = Array(FRAMES) { DoubleArray(BINS) }
        val seg = DoubleArray(N_FFT)
        for (t in 0 until busy) {
            val off = t * HOP
            for (i in 0 until N_FFT) seg[i] = p[off + i] * window[i]
            val row = power[t]
            for (k in 0 until BINS) {
                var re = 0.0; var im = 0.0
                val base = k * N_FFT
                for (i in 0 until N_FFT) { re += seg[i] * cosT[base + i]; im -= seg[i] * sinT[base + i] }
                row[k] = re * re + im * im
            }
        }
        val out = FloatArray(MELS * FRAMES)
        val logs = DoubleArray(MELS * FRAMES)
        var top = Double.NEGATIVE_INFINITY
        for (m in 0 until MELS) {
            val fb = filters[m]
            for (t in 0 until FRAMES) {
                val row = power[t]
                var s = 0.0
                if (t < busy) for (k in 0 until BINS) s += fb[k] * row[k]
                val l = log10(max(s, 1e-10))
                logs[m * FRAMES + t] = l
                if (l > top) top = l
            }
        }
        val floor = top - 8.0
        for (i in logs.indices) out[i] = ((max(logs[i], floor) + 4.0) / 4.0).toFloat()
        return out
    }
}

/**
 * Detects which of the 11 languages is being spoken (altslate/indic-spoken-lid-small: 13 Indian languages +
 * English, 4 s of audio) and keeps a "current" language that only changes when the model is confident, so one
 * unclear sentence does not flip the recogniser to another language.
 */
class LidEngine(private val context: Context) {
    private var handle = 0L
    private val lock = Any()
    val loadError = MutableStateFlow<String?>(null)

    /** Language of the last decision (shown on the talk screen). */
    val current = MutableStateFlow<Lang?>(null)
    /** Probability of the last detection, for the benchmark / debugging. */
    @Volatile var lastScores: List<Pair<Lang, Float>> = emptyList()
        private set

    fun load() = synchronized(lock) {
        if (handle != 0L) return@synchronized
        try {
            val bytes = context.assets.open(MODEL).use { it.readBytes() }
            handle = LidNative.nativeInit(bytes, 2)
            if (handle == 0L) loadError.value = "Language detection failed to load: ${LidNative.nativeLastError()}"
        } catch (t: Throwable) {
            loadError.value = "Language detection failed to load: ${t.message}"
            Log.e(TAG, "load", t)
        }
    }

    val ready: Boolean get() = handle != 0L

    /** Probabilities for our 11 languages (renormalised), highest first. Null when the model is not loaded. */
    fun scores(audio: FloatArray): List<Pair<Lang, Float>>? = synchronized(lock) {
        if (handle == 0L) return@synchronized null
        val x = if (audio.size > WhisperMel.SAMPLES) audio.copyOf(WhisperMel.SAMPLES) else audio
        val feats = WhisperMel.features(x)
        val frames = min(200, max(1, x.size / 320)).toLong()
        val logits = LidNative.nativeRun(handle, feats, frames) ?: return@synchronized null
        val mx = logits.max()
        val e = logits.map { exp((it - mx).toDouble()) }
        val ours = LABELS.indices.mapNotNull { i -> Lang.fromCode(LABELS[i])?.let { it to e[i] } }
        val sum = ours.sumOf { it.second }
        ours.map { (l, v) -> l to (v / sum).toFloat() }.sortedByDescending { it.second }
    }

    /**
     * Picks the language for one spoken sentence. [home] is the user's own language (the starting point and the
     * tie-breaker between Hindi and Urdu, which sound almost the same and which the model often confuses).
     */
    fun decide(audio: FloatArray, home: Lang): Lang {
        val cur = current.value ?: home
        if (audio.size < MIN_SAMPLES) return cur.also { current.value = it }
        val s = scores(audio) ?: return cur.also { current.value = it }
        lastScores = s
        // Hindi and Urdu are scored as one group.
        val hu = s.filter { it.first == Lang.HI || it.first == Lang.UR }.sumOf { it.second.toDouble() }.toFloat()
        val grouped = s.filter { it.first != Lang.HI && it.first != Lang.UR } + (Lang.HI to hu)
        val (topLang, topP) = grouped.maxBy { it.second }
        val candidate = if (topLang == Lang.HI) when {
            cur == Lang.HI || cur == Lang.UR -> cur
            home == Lang.UR -> Lang.UR
            else -> Lang.HI
        } else topLang
        val sameGroup = candidate == cur || (candidate in HU && cur in HU)
        val need = if (audio.size >= 2 * SAMPLE_RATE) SWITCH_P else SWITCH_P_SHORT
        val decided = if (sameGroup) cur else if (topP >= need) candidate else cur
        Log.i(TAG, "lid top=${s.take(3)} -> $decided (was $cur)")
        current.value = decided
        return decided
    }

    fun reset(home: Lang) { current.value = home }

    companion object {
        private const val TAG = "Lid"
        private const val MODEL = "lid/model-int8.onnx"
        private const val SAMPLE_RATE = 16_000
        private const val MIN_SAMPLES = 16_000 * 6 / 5       // under 1.2 s: keep the current language
        private const val SWITCH_P = 0.55f
        private const val SWITCH_P_SHORT = 0.75f
        private val HU = setOf(Lang.HI, Lang.UR)
        private val LABELS = listOf("hi", "bn", "mr", "ta", "te", "kn", "gu", "ml", "pa", "or", "as", "ur", "ne", "en")
    }
}
