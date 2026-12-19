package com.itantra.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itantra.app.ui.SectionCard
import com.itantra.app.ui.VSpace
import com.itantra.app.ui.theme.C

/** Source code link shown here and on the download page (required by the GPL-3.0 of eSpeak NG). */
const val SOURCE_URL = "https://github.com/dhanvanthsureshkannan/ITantra"

private val ITEMS = listOf(
    "iTantra" to "© the iTantra team. Licensed under the GNU General Public License v3.0 (because it ships eSpeak NG). " +
        "Source code: $SOURCE_URL",
    "Shruti-ONNX speech-to-text (Udgam Labs)" to "Apache License 2.0. This product is a modified version of Cactus Whistle " +
        "(https://huggingface.co/Cactus-Compute/whistle), copyright Cactus Compute, licensed under the Apache License 2.0. " +
        "Training data credits: AI4Bharat IndicVoices, Shrutilipi, NPTEL, Kathbath, Rural_Women_ASR_v2 (CC-BY-4.0); " +
        "ARTPARK-IISc Vaani (CC-BY-4.0); Mozilla Common Voice 17 (CC0-1.0); LibriSpeech (CC-BY-4.0); Google FLEURS (CC-BY-4.0); " +
        "MUCS 2021 Hindi-English.",
    "Tiny Voca Indic 30M text-to-speech (RL10x)" to "Model weights: CC BY 4.0. Code: Apache License 2.0 (tiny-voca, " +
        "copyright Muhammed Nazeem). Trained on the AI4Bharat Rasa dataset (CC BY 4.0): Srinivasa Varadhan et al., " +
        "\"Rasa: Building Expressive Speech Synthesis Systems for Indian Languages in Low-resource Settings\", Interspeech 2024. " +
        "Marathi rules ported from Epitran (MIT).",
    "indic-spoken-lid-small language detection (AltSlate Labs)" to "Apache License 2.0. " +
        "https://huggingface.co/altslate/indic-spoken-lid-small. Built on the openai/whisper-base encoder (MIT, (c) OpenAI). " +
        "Training data: AI4Bharat IndicVoices (CC BY 4.0), LibriSpeech (CC BY 4.0, Panayotov et al.), MUSAN (CC BY 4.0, " +
        "Snyder, Chen and Povey).",
    "eSpeak NG 1.52.0" to "GNU General Public License v3.0. Used to turn text into phonemes for Bengali, Tamil, Telugu, " +
        "Kannada, Malayalam, Odia, Urdu and English. Source: https://github.com/espeak-ng/espeak-ng",
    "ggml v0.29.0" to "MIT License. https://github.com/ggml-org/ggml",
    "sherpa-onnx" to "Apache License 2.0. https://github.com/k2-fsa/sherpa-onnx",
    "ONNX Runtime" to "MIT License. https://github.com/microsoft/onnxruntime",
    "Silero VAD" to "MIT License, copyright (c) 2020-present Silero Team. https://github.com/snakers4/silero-vad",
    "AndroidX / Jetpack Compose / Kotlin" to "Apache License 2.0.",
)

@Composable
fun LicencesScreen(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TopBar("Licences & credits", onBack)
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("Everything in iTantra is open source and runs on your phone. No cloud services, no proprietary SDKs.",
                color = C.Text2)
            VSpace(12.dp)
            ITEMS.forEach { (title, body) ->
                SectionCard {
                    Column {
                        Text(title, color = C.Text, fontWeight = FontWeight.SemiBold)
                        VSpace(4.dp)
                        Text(body, color = C.Text2, fontSize = 13.sp)
                    }
                }
                VSpace(10.dp)
            }
            VSpace(20.dp)
        }
    }
}
