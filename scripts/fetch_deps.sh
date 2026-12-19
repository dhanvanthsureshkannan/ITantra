#!/usr/bin/env bash
# Downloads the models and third-party sources that are too large for git.
# Run from the repository root:  bash scripts/fetch_deps.sh
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
A="$ROOT/android/app/src/main/assets"
T="$ROOT/third_party"
HF=https://huggingface.co
get() { mkdir -p "$(dirname "$2")"; [ -s "$2" ] || curl -fL --retry 5 -C - -o "$2" "$1"; }

# Speech-to-text: Shruti-ONNX (Apache-2.0), sherpa-onnx build, 10 languages
for l in hi bn mr te ta gu ur kn or ml; do
  for f in preprocess.onnx encode.onnx uncached_decode.onnx cached_decode.onnx tokens.txt; do
    get "$HF/udgamlabs/Shruti-ONNX/resolve/main/$l/sherpa-onnx/$f" "$A/stt/$l/$f"
  done
done

# Text-to-speech: Tiny Voca Indic 30M q8 (CC BY 4.0)
get "$HF/RL10x/tiny-voca-indic-30m/resolve/main/models/tts_indic_30m_q8_0.gguf" "$A/tts/model.gguf"

# Spoken language identification: altslate/indic-spoken-lid-small int8 (Apache-2.0)
get "$HF/altslate/indic-spoken-lid-small/resolve/main/model-int8.onnx" "$A/lid/model-int8.onnx"

# Voice activity detection: Silero VAD (MIT)
get https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx "$A/vad/silero_vad.onnx"

# Native libraries
get https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar "$T/sherpa-onnx-2.0.4.aar"
[ -d "$T/ggml" ] || git clone --depth 1 --branch v0.29.0 https://github.com/ggml-org/ggml "$T/ggml"
[ -d "$T/espeak-ng" ] || git clone --depth 1 --branch 1.52.0 https://github.com/espeak-ng/espeak-ng "$T/espeak-ng"
echo "Done. Now: cd android && ./gradlew assembleRelease"
