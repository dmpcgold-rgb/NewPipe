#!/usr/bin/env bash
set -euo pipefail

models=app/build/gold-asr-assets/gold-asr
mkdir -p "$models"
curl --retry 4 -fsSL "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny-q5_1.bin" \
  -o "$models/ggml-tiny-q5_1.bin"
curl --retry 4 -fsSL "https://huggingface.co/ggml-org/whisper-vad/resolve/main/ggml-silero-v6.2.0.bin" \
  -o "$models/ggml-silero-v6.2.0.bin"
(
  cd "$models"
  printf '%s\n' \
   '818710568da3ca15689e31a743197b520007872ff9576237bda97bd1b469c3d7  ggml-tiny-q5_1.bin' \
   '2aa269b785eeb53a82983a20501ddf7c1d9c48e33ab63a41391ac6c9f7fb6987  ggml-silero-v6.2.0.bin' \
   | sha256sum -c -
)
