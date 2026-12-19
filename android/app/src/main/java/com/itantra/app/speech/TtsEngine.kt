package com.itantra.app.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.ToneGenerator
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.itantra.app.core.Lang
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Offline text-to-speech with Tiny Voca Indic 30M, plus a playback queue.
 * Distress alerts (priority = true) jump the queue, stop normal playback, play on the ALARM stream at maximum
 * volume with exclusive audio focus, and cannot be interrupted by normal messages.
 */
class TtsEngine(private val context: Context, private val scope: CoroutineScope) {
    private var handle = 0L
    private var sampleRate = 24000
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready
    val loadError = MutableStateFlow<String?>(null)
    var hasEspeak = false
        private set

    /** Id of the job being spoken right now (null when silent). */
    val speakingId = MutableStateFlow<Long?>(null)
    val isPlaying: Boolean get() = speakingId.value != null

    class Job(
        val id: Long,
        val text: String,
        val lang: Lang,
        val priority: Boolean,
        val speed: Float = 1f,
        val onDone: (ok: Boolean) -> Unit = {},
    )

    private val normal = ArrayDeque<Job>()
    private val urgent = ArrayDeque<Job>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var currentTrack: AudioTrack? = null
    @Volatile private var currentPriority = false
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    /** Loads the model (blocking; call off the main thread). */
    fun load() {
        if (handle != 0L) return
        try {
            val dir = AssetInstaller.ensureTtsFiles(context)
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            val h = TinyVocaNative.nativeInit(
                "${dir.absolutePath}/model.gguf", "libespeak-ng.so", "${dir.absolutePath}/espeak-ng-data", threads)
            if (h == 0L) {
                loadError.value = TinyVocaNative.nativeLastError()
                return
            }
            handle = h
            sampleRate = TinyVocaNative.nativeSampleRate(h)
            hasEspeak = TinyVocaNative.nativeHasEspeak(h)
            _ready.value = true
            startWorker()
        } catch (t: Throwable) {
            loadError.value = t.message ?: t.toString()
            Log.e(TAG, "TTS load failed", t)
        }
    }

    /** Synthesises without playing (for the benchmark). Returns PCM at [sampleRate()] or null. */
    fun synthesize(text: String, lang: Lang, speed: Float = 1f): FloatArray? {
        if (handle == 0L) return null
        return TinyVocaNative.nativeSynthesize(handle, prepare(text, lang), lang.code, lang.ttsVoice, "neutral", speed, 0L)
    }

    fun sampleRate() = sampleRate

    fun enqueue(job: Job) {
        synchronized(this) {
            if (job.priority) {
                urgent.addLast(job)
                // Pre-empt normal speech immediately.
                if (!currentPriority) currentTrack?.let { try { it.pause(); it.flush(); it.stop() } catch (_: Exception) {} }
            } else normal.addLast(job)
        }
        wake.trySend(Unit)
    }

    fun stopAll() {
        synchronized(this) { normal.clear(); urgent.clear() }
        currentTrack?.let { try { it.pause(); it.flush(); it.stop() } catch (_: Exception) {} }
    }

    private fun next(): Job? = synchronized(this) { urgent.removeFirstOrNull() ?: normal.removeFirstOrNull() }

    private fun startWorker() {
        scope.launch(Dispatchers.Default) {
            while (isActive) {
                val job = next()
                if (job == null) { wake.receive(); continue }
                val ok = try { play(job) } catch (t: Throwable) { Log.e(TAG, "speak failed", t); false }
                job.onDone(ok)
            }
        }
    }

    private suspend fun play(job: Job): Boolean {
        val pcm = withContext(Dispatchers.Default) {
            TinyVocaNative.nativeSynthesize(handle, prepare(job.text, job.lang), job.lang.code, job.lang.ttsVoice, "neutral", job.speed, job.id)
        }
        if (pcm == null || pcm.isEmpty()) {
            Log.w(TAG, "nothing to say: ${TinyVocaNative.nativeLastError()}")
            return false
        }
        return if (job.priority) playAlarm(job, pcm) else playNormal(job, pcm)
    }

    private suspend fun playNormal(job: Job, pcm: FloatArray): Boolean {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val focus = requestFocus(attrs, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        try {
            return playPcm(job.id, pcm, attrs, priority = false)
        } finally {
            abandonFocus(focus)
        }
    }

    private suspend fun playAlarm(job: Job, pcm: FloatArray): Boolean {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val stream = AudioManager.STREAM_ALARM
        val oldVolume = audio.getStreamVolume(stream)
        try { audio.setStreamVolume(stream, audio.getStreamMaxVolume(stream), 0) } catch (_: Exception) {}
        val focus = requestFocus(attrs, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        currentPriority = true
        try {
            // Siren-like attention tone, then the message, twice.
            repeat(2) {
                try {
                    val tg = ToneGenerator(stream, ToneGenerator.MAX_VOLUME)
                    tg.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 1500)
                    delay(1600)
                    tg.release()
                } catch (_: Exception) {}
                playPcm(job.id, pcm, attrs, priority = true)
                delay(400)
            }
            return true
        } finally {
            currentPriority = false
            abandonFocus(focus)
            try { audio.setStreamVolume(stream, oldVolume, 0) } catch (_: Exception) {}
        }
    }

    private suspend fun playPcm(id: Long, pcm: FloatArray, attrs: AudioAttributes, priority: Boolean): Boolean {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val track = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(pcm.size * 4)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        currentTrack = track
        speakingId.value = id
        try {
            track.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
            track.play()
            val durationMs = pcm.size * 1000L / sampleRate
            val start = SystemClock.elapsedRealtime()
            while (SystemClock.elapsedRealtime() - start < durationMs + 150) {
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) break
                if (!priority && urgent.isNotEmpty()) { track.stop(); return false }
                delay(40)
            }
            return true
        } finally {
            try { track.stop() } catch (_: Exception) {}
            track.release()
            currentTrack = null
            speakingId.value = null
        }
    }

    private fun requestFocus(attrs: AudioAttributes, gain: Int): Any? = if (Build.VERSION.SDK_INT >= 26) {
        val req = AudioFocusRequest.Builder(gain).setAudioAttributes(attrs).build()
        audio.requestAudioFocus(req); req
    } else null

    private fun abandonFocus(req: Any?) {
        if (Build.VERSION.SDK_INT >= 26 && req is AudioFocusRequest) audio.abandonAudioFocusRequest(req)
    }

    /** Tiny Voca does not normalise text: drop characters it cannot read (digits in Hindi-rules languages). */
    private fun prepare(text: String, lang: Lang): String {
        var t = text.trim()
        if (!lang.ttsReadsDigits) t = t.replace(Regex("[0-9०-९૦-૯]+"), " ")
        return t.replace(Regex("\\s+"), " ")
    }

    companion object { private const val TAG = "TtsEngine" }
}
