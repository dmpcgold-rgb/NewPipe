# Gold automatic speech fallback (1044)
 
When a video has no usable German or English timed subtitles, use Audio →
"Prepare German from audio". The selected seekable YouTube audio stream is the
only audio input. The normal YouTube CDN is used to retrieve the bytes, and the
app decodes and transcribes the audio on the device. It never uses an input
device and never sends the PCM or recognized words to a remote service. On the
first use of German translation for a language, the existing ML Kit downloader
may require Wi-Fi to get a model; translation and the device German TTS voice
work locally afterward. A German audio track supplied by YouTube still hides
the local fallback; where supported, existing timed subtitles remain preferred.

The small bundled Whisper model can misrecognize dialogue, especially against
music or multiple simultaneous speakers. This does not claim diarization.
Current recognition input is limited to on-demand seekable progressive YouTube
media (not livestreams or HLS/OTF-only streams), ARM64 and x86_64, and the
existing one-hour narration limit. Unsupported formats fall back to original
audio. Original playback is unchanged until a narration segment is prepared.
During narration the subtitle is exactly the same translated sentence that
goes to the German speech synthesizer; complete sentences may extend in time.

Build with the Android NDK and CMake versions in app/build.gradle.kts and
`-PgoldOfflineAsr`. `.github/scripts/gold-offline-asr-assets.sh` obtains the
hash-verified speech and VAD weights. The native source is pinned to Whisper.cpp
v1.8.3, copyright The ggml authors (MIT); weights Whisper tiny (OpenAI, MIT)
and Silero VAD (Silero Team, MIT). See the packaged licenses.
