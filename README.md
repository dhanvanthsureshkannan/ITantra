# iTantra — offline voice walkie-talkie for 10 Indian languages and English

Speak in your language; iTantra turns speech into text on the phone, sends tiny text packets to a nearby phone over Wi-Fi Direct or Bluetooth, and that phone speaks it aloud. No internet or mobile network needed.

**Download the app (Android, arm64):** [iTantra.apk](https://github.com/dhanvanthsureshkannan/ITantra/releases/latest/download/iTantra.apk) (~610 MB, all languages included)

Languages: Hindi, Bengali, Marathi, Telugu, Tamil, Gujarati, Urdu, Kannada, Odia, Malayalam and English.
The spoken language is detected automatically for every sentence (it can also be fixed in Settings).

## Build from source
1. `bash scripts/fetch_deps.sh` (downloads models and native libraries, ~1 GB)
2. `cd android && ./gradlew assembleRelease` (needs Android SDK, NDK 27, CMake 3.22)

See `android/README.md` for details and `models/MODELS.md` for model sources and licences.

## Licence
App source: GPL-3.0 (see `LICENSE`). Models and libraries keep their own licences: Shruti-ONNX (Apache-2.0), indic-spoken-lid-small (Apache-2.0), Tiny Voca Indic 30M (CC BY 4.0), eSpeak NG (GPL-3.0), sherpa-onnx, ggml and Silero VAD (Apache-2.0 / MIT).
