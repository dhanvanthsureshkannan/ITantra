package com.itantra.app.speech

import android.content.Context
import com.itantra.app.BuildConfig
import java.io.File

/**
 * The TTS engine reads its GGUF model and eSpeak NG data from files, so they are copied out of the APK once
 * (per app version). The STT and VAD models are read straight from the APK assets by sherpa-onnx.
 */
object AssetInstaller {
    fun ttsDir(context: Context) = File(context.filesDir, "tts")

    fun ensureTtsFiles(context: Context): File {
        val dir = ttsDir(context)
        val marker = File(dir, ".version")
        val want = BuildConfig.VERSION_CODE.toString()
        if (marker.exists() && marker.readText() == want && File(dir, "model.gguf").exists()) return dir
        dir.deleteRecursively()
        dir.mkdirs()
        copyTree(context, "tts", dir)
        marker.writeText(want)
        return dir
    }

    private fun copyTree(context: Context, assetPath: String, target: File) {
        val children = context.assets.list(assetPath) ?: emptyArray()
        if (children.isEmpty()) {
            target.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input -> target.outputStream().use { input.copyTo(it, 1 shl 16) } }
            return
        }
        target.mkdirs()
        for (c in children) copyTree(context, "$assetPath/$c", File(target, c))
    }
}
