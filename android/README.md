# iTantra — Android app

Offline multilingual walkie-talkie (SHORE Hackathon 2026, CH-78). Speech → text on the phone → tiny encrypted
text packets over Wi-Fi Direct / Bluetooth → the other phone speaks it aloud. No internet, no cloud, no
proprietary SDKs.

## Build
Requirements: Android SDK (platform 36, build-tools 35.0.0), NDK 27.1.12297006, CMake 3.22.1, JDK 17+.

```
cd android
./gradlew :app:assembleRelease        # -> app/build/outputs/apk/release/app-release.apk
```
The release build is signed with the debug key so it installs directly for testing. **Create a real
keystore before publishing.**

Sources the build expects next to this folder:
- `../third_party/sherpa-onnx-2.0.4.aar`: https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4
- `../third_party/ggml`: ggml v0.29.0 (`git clone --depth 1 --branch v0.29.0 https://github.com/ggml-org/ggml`)
- `../third_party/espeak-ng`: eSpeak NG 1.52.0 (`git clone --depth 1 --branch 1.52.0 https://github.com/espeak-ng/espeak-ng`)
- Model assets in `app/src/main/assets/`. See `../models/MODELS.md` for where each file comes from.

## Layout
| Path | What |
|---|---|
| `app/src/main/cpp/` | Tiny Voca Indic 30M engine (ggml) + eSpeak NG + JNI bridge (`tinyvoca_jni.cpp`) |
| `core/` | languages, settings, `TextPack` (1 byte per Indic letter + DEFLATE) |
| `speech/` | `SttEngine` (Shruti via sherpa-onnx), `MicPipeline` (mic → Silero VAD → STT per sentence), `TtsEngine` (queue, SOS priority) |
| `net/` | `Packet` (envelope + CRC32), `Crypto` (ECDH P-256 + AES-GCM), `Link`, `WifiDirect` (DNS-SD record carries name, language, SOS), `BluetoothLink` |
| `session/SessionManager.kt` | consent handshake, push-to-talk floor lock, ACK/retry/dedupe, full duplex, SOS, reconnection |
| `ui/` | Compose screens: onboarding, discovery radar, talk, SOS overlay, settings, licences, benchmark |

## Licence
GPL-3.0 (the app ships eSpeak NG). See the in-app *Licences & credits* screen.
