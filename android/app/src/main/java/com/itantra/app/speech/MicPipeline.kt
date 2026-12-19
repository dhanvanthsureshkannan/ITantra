package com.itantra.app.speech

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import com.itantra.app.core.Lang
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/**
 * Microphone -> Silero VAD (sentence boundaries) -> language ID -> Shruti STT, one sentence at a time.
 * Each finished sentence is handed to [onSentence] with its language as soon as it is recognised, so text is
 * streamed while the person is still talking.
 *
 * Push-to-talk records with the VOICE_RECOGNITION source (tuned for speech recognisers: no call-style
 * processing). Full duplex uses VOICE_COMMUNICATION with echo cancellation and noise suppression, needed when
 * both phones listen while the other one speaks. Each sentence keeps 0.3 s of audio before the VAD fired and
 * 0.2 s after, so first and last sounds are not clipped.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MicPipeline(
    private val stt: SttEngine,
    private val lid: LidEngine,
    private val scope: CoroutineScope,
    /** Returns true while incoming speech is playing on the loudspeaker (mic is gated to avoid echo). */
    private val isSpeakerBusy: () -> Boolean,
    /** The user's own language, and whether to detect the spoken language automatically. */
    private val language: () -> Pair<Lang, Boolean>,
) {
    val level = MutableStateFlow(0f)          // 0..1, for the waveform animation
    val active = MutableStateFlow(false)
    val processing = MutableStateFlow(0)       // sentences waiting for / in recognition

    private var job: Job? = null
    private val sttDispatcher = Dispatchers.Default.limitedParallelism(1)

    /** Starts listening. [onSentence] runs for each recognised sentence; [onEnd] after [stop] once all are done. */
    @SuppressLint("MissingPermission")
    fun start(duplex: Boolean, onSentence: suspend (String, Lang, Long) -> Unit, onEnd: suspend () -> Unit = {}) {
        if (job?.isActive == true) return
        active.value = true
        job = scope.launch(Dispatchers.IO) {
            val sr = SttEngine.SAMPLE_RATE
            val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val source = if (duplex) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION
            val rec = try {
                AudioRecord(source, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, sr))
            } catch (e: Exception) { Log.e(TAG, "mic", e); active.value = false; return@launch }
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); active.value = false; return@launch }
            val aec = if (duplex && AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } else null
            val ns = if (duplex && NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } else null
            val vad = stt.newVad()
            val buf = ShortArray(SttEngine.VAD_WINDOW)
            val f = FloatArray(SttEngine.VAD_WINDOW)
            val pending = mutableListOf<Job>()
            // Everything fed to the VAD, kept for 30 s, so segments can be cut with a little extra audio around them.
            val ring = FloatArray(sr * 30)
            var fed = 0L

            fun cut(start: Long, len: Int): FloatArray {
                val from = maxOf(start - sr * 3 / 10, fed - ring.size + 1, 0L)
                val to = minOf(start + len + sr / 5, fed)
                if (to <= from) return FloatArray(0)
                return FloatArray((to - from).toInt()) { ring[((from + it) % ring.size).toInt()] }
            }

            fun drain() {
                while (!vad.empty()) {
                    val segment = vad.front()
                    vad.pop()
                    if (segment.samples.size < sr / 5) continue
                    val seg = cut(segment.start.toLong(), segment.samples.size).takeIf { it.isNotEmpty() } ?: segment.samples
                    val captured = System.currentTimeMillis()
                    processing.value += 1
                    pending += scope.launch(sttDispatcher) {
                        try {
                            val (home, auto) = language()
                            val lang = if (auto && lid.ready) lid.decide(seg, home) else home
                            stt.ensureFor(lang)
                            val text = stt.transcribe(seg)
                            val model = stt.modelLang ?: lang
                            if (text.isNotBlank()) onSentence(text, Lang.ofText(text, model), captured)
                        } catch (e: Exception) {
                            Log.e(TAG, "recognition failed", e)
                        } finally { processing.value -= 1 }
                    }
                }
            }

            try {
                rec.startRecording()
                while (isActive && active.value) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    var sum = 0.0
                    for (i in 0 until n) { val v = buf[i] / 32768f; f[i] = v; sum += v * v }
                    level.value = (sqrt(sum / n).toFloat() * 6f).coerceIn(0f, 1f)
                    if (duplex && isSpeakerBusy()) continue   // don't transcribe the other person's voice
                    for (i in 0 until n) ring[((fed + i) % ring.size).toInt()] = f[i]
                    fed += n
                    vad.acceptWaveform(if (n == f.size) f else f.copyOf(n))
                    drain()
                }
                vad.flush()
                drain()
            } catch (e: Exception) {
                Log.e(TAG, "capture failed", e)
            } finally {
                try { rec.stop() } catch (_: Exception) {}
                rec.release(); aec?.release(); ns?.release()
                vad.release()
                level.value = 0f
            }
            // Wait for the last sentences to be recognised and sent.
            for (p in pending) p.join()
            withContext(Dispatchers.Default) { onEnd() }
        }
    }

    fun stop() { active.value = false }

    companion object { private const val TAG = "MicPipeline" }
}
