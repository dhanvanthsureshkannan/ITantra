package com.itantra.app.speech

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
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
 * Microphone -> Silero VAD (sentence boundaries) -> Shruti STT, one sentence at a time.
 * Each finished sentence is handed to [onSentence] as soon as it is recognised, so text is streamed while
 * the person is still talking. Echo cancellation and noise suppression are switched on where available
 * (needed for full-duplex mode, where both phones listen while the other one speaks).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MicPipeline(
    private val stt: SttEngine,
    private val scope: CoroutineScope,
    /** Returns true while incoming speech is playing on the loudspeaker (mic is gated to avoid echo). */
    private val isSpeakerBusy: () -> Boolean,
) {
    val level = MutableStateFlow(0f)          // 0..1, for the waveform animation
    val active = MutableStateFlow(false)
    val processing = MutableStateFlow(0)       // sentences waiting for / in recognition

    private var job: Job? = null
    private val sttDispatcher = Dispatchers.Default.limitedParallelism(1)

    /** Starts listening. [onSentence] runs for each recognised sentence; [onEnd] after [stop] once all are done. */
    @SuppressLint("MissingPermission")
    fun start(gateOnPlayback: Boolean, onSentence: suspend (String, Long) -> Unit, onEnd: suspend () -> Unit = {}) {
        if (job?.isActive == true) return
        active.value = true
        job = scope.launch(Dispatchers.IO) {
            val sr = SttEngine.SAMPLE_RATE
            val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = try {
                AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, sr, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, sr))
            } catch (e: Exception) { Log.e(TAG, "mic", e); active.value = false; return@launch }
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); active.value = false; return@launch }
            val aec = if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } else null
            val ns = if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } else null
            val vad = stt.newVad()
            val buf = ShortArray(SttEngine.VAD_WINDOW)
            val f = FloatArray(SttEngine.VAD_WINDOW)
            val pending = mutableListOf<Job>()

            fun drain() {
                while (!vad.empty()) {
                    val seg = vad.front().samples
                    vad.pop()
                    if (seg.size < sr / 5) continue
                    val captured = System.currentTimeMillis()
                    processing.value += 1
                    pending += scope.launch(sttDispatcher) {
                        try {
                            val text = stt.transcribe(seg)
                            if (text.isNotBlank()) onSentence(text, captured)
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
                    if (gateOnPlayback && isSpeakerBusy()) continue   // don't transcribe the other person's voice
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
