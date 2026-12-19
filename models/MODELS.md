# iTantra — offline models

All models run fully on the phone. None of them need the internet after the app is installed.

| Role | Model | Folder | Size | Licence |
|---|---|---|---|---|
| Speech-to-text | Shruti-ONNX, sherpa-onnx build (Moonshine-style, 55M params) | `stt/shruti/<lang>/sherpa-onnx/` | ~53 MB per language | Apache-2.0 (modified Cactus Whistle, Apache-2.0) |
| Text-to-speech | Tiny Voca Indic 30M, Q8_0 GGUF + C++ engine | `tts/tiny-voca/` | 39.3 MB model | Weights CC BY 4.0, code Apache-2.0 |
| Voice activity detection | Silero VAD | `vad/silero_vad.onnx` | 0.6 MB | MIT |

Languages: Hindi (hi), Bengali (bn), Marathi (mr), Telugu (te), Tamil (ta), Gujarati (gu), Urdu (ur), Kannada (kn), Odia (or), Malayalam (ml).

## Sources
- STT: https://huggingface.co/udgamlabs/Shruti-ONNX. Each language folder has `preprocess.onnx`, `encode.onnx`, `uncached_decode.onnx`, `cached_decode.onnx` and `tokens.txt`. Load them with sherpa-onnx `OfflineRecognizer` using the Moonshine model config. Input is 16 kHz mono. Audio must be cut into segments by VAD first (≤ 30 s each).
- TTS: https://huggingface.co/RL10x/tiny-voca-indic-30m. The model is `models/tts_indic_30m_q8_0.gguf` and the settings are in `models/config.json`. Output is 24 kHz. There is one female voice per language and 8 styles. The engine is in `cpp/src` (ggml v0.29.0).
- VAD: https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models (`silero_vad.onnx`).

## TTS front end per language (from `config.json`)
| Language | Phoneme backend | Needs eSpeak NG |
|---|---|---|
| hi | built-in Hindi rules | no |
| gu | built-in (Hindi offset) | no |
| mr | built-in Epitran mar-Deva rules | no |
| bn, ta, te, kn, ml, or, ur | eSpeak NG voice of the same code | **yes** |

The engine was checked against eSpeak NG **1.52.0**. The Android build must use that version so the phonemes match the training data.

## Obligations when the APK is published
- Ship the Shruti `LICENSE` and `NOTICE` (it is a modified version of Cactus Whistle, copyright Cactus Compute; training data is credited in NOTICE).
- Credit Tiny Voca Indic 30M (RL10x) and the AI4Bharat **Rasa** dataset (CC BY 4.0). Cite: Srinivasa Varadhan et al., "Rasa: Building Expressive Speech Synthesis Systems for Indian Languages in Low-resource Settings", Interspeech 2024.
- eSpeak NG is **GPL-3.0**. Because `libespeak-ng.so` and `espeak-ng-data` ship in the APK, the app source is published under GPL-3.0 with a link on the download page.
- Include the MIT notices for Silero VAD and ggml, and the Apache-2.0 notices for sherpa-onnx and ONNX Runtime (MIT).
- All of these go into the in-app **Licences** screen.

## Known limits (from the model cards)
- Shruti WER on its own test sets ranges from about 15% to 40% for Hindi and 33% to 62% for Tamil. On a Galaxy F62 it runs at RTF 0.25–0.48 with a peak of 300–390 MB.
- Tiny Voca does not normalise text: numbers must be converted to words first (see `indic_text/`).
