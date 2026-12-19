package com.itantra.app

import android.app.Application
import com.itantra.app.core.Prefs
import com.itantra.app.session.SessionManager
import com.itantra.app.speech.SttEngine
import com.itantra.app.speech.TtsEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class ITantraApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var prefs: Prefs
        private set
    lateinit var stt: SttEngine
        private set
    lateinit var tts: TtsEngine
        private set
    lateinit var session: SessionManager
        private set

    /** True once both speech models are loaded. */
    val modelsReady = MutableStateFlow(false)

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        stt = SttEngine(this)
        tts = TtsEngine(this, scope)
        session = SessionManager(this, prefs, stt, tts, scope)
        warmUp()
    }

    /** Loads the TTS model and the user's STT language in the background (so the talk screen opens instantly). */
    fun warmUp() {
        scope.launch(Dispatchers.Default) {
            tts.load()
            stt.load(prefs.current.lang)
            modelsReady.value = tts.ready.value && stt.readyLang.value != null
        }
    }

    fun changeLanguage(lang: com.itantra.app.core.Lang) {
        prefs.update { it.copy(lang = lang) }
        session.publishRecord()
        modelsReady.value = false
        scope.launch(Dispatchers.Default) {
            stt.load(lang)
            modelsReady.value = tts.ready.value && stt.readyLang.value != null
        }
    }
}
