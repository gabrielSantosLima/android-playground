# VoiceInputLab

Android sample app for **live voice input transcription in English**, prioritizing the **best possible on-device accuracy** on a modern phone.

- **Stack:** Kotlin, Jetpack Compose, Material 3, minSdk 26, target/compileSdk 36.
- **Hybrid mode (planned):** live partials with Zipformer streaming EN and high-accuracy final text with Parakeet TDT 0.6B v2 int8 via [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx), with optional lightweight models (Moonshine Base, Whisper Base.en).
- **Phase 1:** fully local. Remote transcription (Groq Whisper, etc.) is deferred to a future phase.

## Requirements

- Android SDK with platform 36 and build-tools 36 (path stored in `local.properties`, not versioned).
- **JDK 17+** (JDK 21 recommended). On this machine `java` on PATH is 1.8, so point `JAVA_HOME` before running Gradle:

```bash
export JAVA_HOME="$HOME/.gradle/jdks/eclipse_adoptium-21-amd64-windows.2"
```

- Android Emulator with an API 35 x86_64 AVD (e.g. `voicelab_api35`) for instrumented tests.

## Test AVD

The dedicated test AVD `voicelab_api35` uses the already-installed image `system-images;android-35;google_apis;x86_64` (Pixel 6 profile) with GPU enabled, 6 GB RAM, 8 cores and an 8 GB data partition.

Recreate it if needed:

```bash
avdmanager create avd -n voicelab_api35 -k "system-images;android-35;google_apis;x86_64" -d pixel_6
# Then adjust ~/.android/avd/voicelab_api35.avd/config.ini:
#   hw.ramSize=6144  hw.gpu.enabled=yes  hw.gpu.mode=auto  hw.cpu.ncore=8
#   disk.dataPartition.size=8G  hw.keyboard=yes  hw.audioInput=yes
```

Start it with `scripts/start-emulator.sh` (or `HEADLESS=1 scripts/start-emulator.sh` for automation).

## Build and install

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.example.voiceinputlab/.MainActivity
```

The APK ships native libraries for `arm64-v8a` (real devices) and `x86_64` (emulator) only; 32-bit ABIs are filtered out to keep the debug APK around 90 MB instead of ~150 MB.

## On-device models

Models are **not bundled** in the APK. `ModelManager` downloads them on demand from HuggingFace (or GitHub releases for Silero VAD) into the app's private storage, resuming partial downloads with HTTP Range requests and verifying size + SHA-256 before use. The catalog is pinned in `core/models/ModelSpec.kt`:

| Id | Role | Size | Notes |
|---|---|---|---|
| `zipformer-en-streaming-int8` | Live partials | ~73 MB | Zipformer streaming EN, Apache-2.0 |
| `parakeet-tdt-0.6b-v2-int8` | Final transcript | ~632 MB | NVIDIA Parakeet TDT 0.6B v2, CC-BY-4.0, best accuracy, recommended |
| `moonshine-base-en-int8` | Final transcript | ~274 MB | Moonshine Base, MIT, fast; good for the emulator |
| `whisper-base-en-int8` | Final transcript | ~153 MB | Whisper Base.en, MIT |
| `silero-vad` | VAD / segmentation | ~0.6 MB | Silero VAD, MIT |

## Audio fixtures (testdata)

Instrumented tests read WAV files packaged into the androidTest APK from `voice-input-lab/testdata/` (gitignored). Download them with:

```bash
bash scripts/fetch-testdata.sh
```

The script verifies pinned SHA-256 checksums and writes `testdata/manifest.json` (source, license, reference transcript). Currently includes `jfk.wav` (11 s, 16 kHz mono, public domain).

## Tests

```bash
# JVM tests: WAV codec, WER utilities
./gradlew testDebugUnitTest

# Instrumented tests on a running emulator (requires testdata + network for model downloads)
./gradlew connectedDebugAndroidTest
```

`OfflineRecognitionTest` exercises model download/checksum/deletion and transcribes `jfk.wav` with Moonshine Base, Whisper Base.en and Parakeet v2, asserting Word Error Rate thresholds and logging latency/RTF to logcat (`adb logcat -s VoiceInputLabTest`). Models are cached in the app's `filesDir`, so repeated runs skip already-downloaded files while the app stays installed. `AudioRecorderTest` checks microphone capture to WAV on the emulator.

## Package overview

- `core/audio/WavCodec.kt` — WAV encode/decode (PCM 8/16/24/32, float 32/64), mono downmix, linear resampling to 16 kHz.
- `core/audio/AudioRecorder.kt` — 16 kHz mono PCM16 capture via `AudioRecord`, emits float chunks + RMS level, can save WAV.
- `core/models/ModelSpec.kt` — pinned model catalog (`ModelCatalog`).
- `core/models/ModelManager.kt` — resumable download, SHA-256 verification, install/delete, storage accounting.
- `core/text/Wer.kt` — text normalization and Word Error Rate.
- `speech/TranscriptionEngine.kt` — backend-agnostic interface (local now, remote later).
- `speech/OfflineSpeechEngine.kt` — sherpa-onnx offline recognizer for Parakeet / Moonshine / Whisper.

## Status

- [x] M0 — Project scaffold, build and "Hello" screen.
- [x] M1 — Audio core and offline transcription (capture, WAV codec/resampling, sherpa-onnx, model manager, offline engines, instrumented tests on emulator).
- [ ] M2 — Live streaming (partials).
- [ ] M3 — Hybrid transcription (high-accuracy final text).
- [ ] M4 — Full UI (Dictate / Benchmark / Settings).
- [ ] M5 — Corpus, benchmark and instrumented tests.
- [ ] M6 — Final validation and documentation.
