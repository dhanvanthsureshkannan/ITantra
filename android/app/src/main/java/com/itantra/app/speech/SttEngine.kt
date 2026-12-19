package com.itantra.app.speech

import android.content.Context
import android.util.Log
import com.itantra.app.core.Lang
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Offline speech-to-text with Shruti-ONNX (Moonshine-style, sherpa-onnx), one language at a time: only the
 * user's own language is loaded (~300-390 MB peak). Models are read straight from the APK assets.
 */
class SttEngine(private val context: Context) {
    private var recognizer: OfflineRecognizer? = null
    private var loadedLang: Lang? = null
    private val _ready = MutableStateFlow<Lang?>(null)
    val readyLang: StateFlow<Lang?> = _ready
    val loadError = MutableStateFlow<String?>(null)
    private val lock = Any()

    /** The language of the loaded model (never English: English is understood by every model). */
    val modelLang: Lang? get() = loadedLang

    /**
     * Makes sure speech in [lang] can be recognised. English needs no switch when any model is loaded (each Shruti
     * model also understands English); otherwise the language's own model is loaded. Blocking.
     */
    fun ensureFor(lang: Lang) {
        if (lang == Lang.EN && recognizer != null) return
        load(lang)
    }

    /** Loads [lang]'s model (blocking; call off the main thread). Releases the previous language first. */
    fun load(lang: Lang): Unit = synchronized(lock) {
        val model = Lang.fromCode(lang.sttCode) ?: Lang.HI
        if (loadedLang == model && recognizer != null) return
        recognizer?.release(); recognizer = null; loadedLang = null; _ready.value = null
        try {
            val dir = "stt/${model.code}"
            val config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    moonshine = OfflineMoonshineModelConfig(
                        preprocessor = "$dir/preprocess.onnx",
                        encoder = "$dir/encode.onnx",
                        uncachedDecoder = "$dir/uncached_decode.onnx",
                        cachedDecoder = "$dir/cached_decode.onnx",
                    ),
                    tokens = "$dir/tokens.txt",
                    numThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
                    debug = false,
                    provider = "cpu",
                ),
                decodingMethod = "greedy_search",
            )
            recognizer = OfflineRecognizer(context.assets, config)
            loadedLang = model
            _ready.value = model
            loadError.value = null
        } catch (t: Throwable) {
            loadError.value = "Speech model for ${lang.english} failed to load: ${t.message}"
            Log.e(TAG, "STT load failed", t)
        }
    }

    /** Transcribes one speech segment (16 kHz mono float). Blocking. */
    fun transcribe(samples: FloatArray): String = synchronized(lock) {
        val r = recognizer ?: return@synchronized ""
        val stream = r.createStream()
        try {
            stream.acceptWaveform(normalise(samples), SAMPLE_RATE)
            r.decode(stream)
            cleanup(r.getResult(stream).text)
        } finally {
            stream.release()
        }
    }

    fun newVad(): Vad = Vad(
        context.assets,
        VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = "vad/silero_vad.onnx",
                threshold = 0.5f,
                minSilenceDuration = 0.7f,    // a pause this long ends a sentence (shorter pauses keep context)
                minSpeechDuration = 0.25f,
                windowSize = VAD_WINDOW,
                maxSpeechDuration = 14.0f,     // long talk is cut into pieces of at most 14 s
            ),
            sampleRate = SAMPLE_RATE,
            numThreads = 1,
        ),
    )

    /** Quiet phones: lift the level so the loudest peak reaches ~0.5 (at most 8x); loud audio is left as it is. */
    private fun normalise(x: FloatArray): FloatArray {
        var peak = 0f
        for (v in x) { val a = kotlin.math.abs(v); if (a > peak) peak = a }
        if (peak <= 1e-4f || peak >= 0.25f) return x
        val g = minOf(8f, 0.5f / peak)
        return FloatArray(x.size) { x[it] * g }
    }

    private fun cleanup(t: String): String {
        val s = t.replace(Regex("\\s+"), " ").trim()
        // Drop results that are only punctuation / filler.
        return if (s.none { it.isLetter() }) "" else s
    }

    companion object {
        private const val TAG = "SttEngine"
        const val SAMPLE_RATE = 16000
        const val VAD_WINDOW = 512
    }
}
