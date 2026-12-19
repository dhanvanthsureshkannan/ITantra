package com.itantra.app.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/** User settings. Stored locally only; no chat history is ever saved. */
data class Settings(
    val onboarded: Boolean = false,
    val name: String = "",
    val lang: Lang = Lang.HI,
    val deviceId: String = "",
    val sosText: String = "",
    val ttsSpeed: Float = 1.0f,
    val autoPlay: Boolean = true,
    /** Detect the spoken language for every sentence (else always use [lang]). */
    val autoDetect: Boolean = true,
    val lastPeerName: String = "",
    val lastPeerAddress: String = "",
)

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("itantra", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<Settings> = _settings.asStateFlow()
    val current: Settings get() = _settings.value

    private fun load(): Settings {
        var id = sp.getString("deviceId", null)
        if (id.isNullOrEmpty()) {
            id = UUID.randomUUID().toString().replace("-", "").take(12)
            sp.edit().putString("deviceId", id).apply()
        }
        return Settings(
            onboarded = sp.getBoolean("onboarded", false),
            name = sp.getString("name", "") ?: "",
            lang = Lang.fromCode(sp.getString("lang", "hi")) ?: Lang.HI,
            deviceId = id,
            sosText = sp.getString("sosText", "") ?: "",
            ttsSpeed = sp.getFloat("ttsSpeed", 1.0f),
            autoPlay = sp.getBoolean("autoPlay", true),
            autoDetect = sp.getBoolean("autoDetect", true),
            lastPeerName = sp.getString("lastPeerName", "") ?: "",
            lastPeerAddress = sp.getString("lastPeerAddress", "") ?: "",
        )
    }

    fun update(block: (Settings) -> Settings) {
        val s = block(_settings.value)
        sp.edit()
            .putBoolean("onboarded", s.onboarded)
            .putString("name", s.name)
            .putString("lang", s.lang.code)
            .putString("sosText", s.sosText)
            .putFloat("ttsSpeed", s.ttsSpeed)
            .putBoolean("autoPlay", s.autoPlay)
            .putBoolean("autoDetect", s.autoDetect)
            .putString("lastPeerName", s.lastPeerName)
            .putString("lastPeerAddress", s.lastPeerAddress)
            .apply()
        _settings.value = s
    }

    /** The SOS message in the user's language (custom text if set, else the preset). */
    fun sosMessage(): String = current.sosText.ifBlank { current.lang.sosText }
}
