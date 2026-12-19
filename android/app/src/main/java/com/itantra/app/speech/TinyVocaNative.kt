package com.itantra.app.speech

/** JNI bridge to the Tiny Voca Indic 30M engine (app/src/main/cpp/tinyvoca_jni.cpp). */
object TinyVocaNative {
    init {
        // eSpeak NG is dlopen()ed by the engine; loading it first puts it in the app's linker namespace.
        try { System.loadLibrary("espeak-ng") } catch (_: Throwable) {}
        System.loadLibrary("tinyvoca_jni")
    }

    @JvmStatic external fun nativeInit(modelPath: String, espeakLib: String, espeakData: String, threads: Int): Long
    @JvmStatic external fun nativeRelease(handle: Long)
    @JvmStatic external fun nativeSampleRate(handle: Long): Int
    @JvmStatic external fun nativeHasEspeak(handle: Long): Boolean
    @JvmStatic external fun nativeLastError(): String
    @JvmStatic external fun nativeSynthesize(handle: Long, text: String, lang: String, voice: String, style: String, speed: Float, seed: Long): FloatArray?
}
