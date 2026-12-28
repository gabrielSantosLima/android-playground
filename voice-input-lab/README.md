# VoiceInputLab

Android sample app for **live voice input transcription in English**, prioritizing the **best possible on-device accuracy** on a modern phone.

- **Stack:** Kotlin, Jetpack Compose, Material 3, minSdk 26, target/compileSdk 36.
- **Hybrid (two-pass) pipeline:** live partials from Zipformer streaming EN; at each segment endpoint (or when you press Stop) the segment audio is re-transcribed by an offline model (Parakeet TDT 0.6B v2 int8 by default, or Moonshine Base / Whisper Base.en) and the partial is replaced by the final text.
- **Phase 1:** fully local. Remote transcription stays out of scope for now: the Groq free tier was evaluated with `curl` calls (Whisper large-v3-turbo/large-v3) and its limits (~10 requests/min, 100 requests per window, 1,800 audio-seconds/hour, 25 MB files, no streaming) were judged too restrictive to build on. The UI shows a disabled placeholder and `TranscriptionEngine` is ready if a remote provider is revisited.

## Requirements

- Android SDK with platform 36 and build-tools 36 (path stored in `local.properties`, not versioned).
- **JDK 17+** (JDK 21 recommended). On this machine `java` on PATH is 1.8, so point `JAVA_HOME` before running Gradle:

```bash
export JAVA_HOME="$HOME/.gradle/jdks/eclipse_adoptium-21-amd64-windows.2"
```

- Android Emulator with an API 35 x86_64 AVD (e.g. `voicelab_api35`) for instrumented tests.
- For the corpus download script: `bash`, `curl`, `tar`, `sha256sum`, `python3` (or `PYTHON=...`) and `ffmpeg` on PATH (LibriSpeech FLAC clips are converted to 16 kHz mono WAV fixtures).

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

The APK ships native libraries for `arm64-v8a` (real devices) and `x86_64` (emulator) only; 32-bit ABIs are filtered out to keep the debug APK around 100–106 MB (105.9 MB with the current fixtures and the debug-only ML Kit test dependency) instead of ~150 MB. Debug builds also embed the audio fixtures from `testdata/` (~9 MB) for the in-app Benchmark tab and ML Kit GenAI Speech Recognition (used only by the opt-in comparison test); release builds include neither.

## Using the app

- **Dictate tab:** choose the final-text model in Settings first, download the streaming model and one offline model, then tap the microphone. The mic button asks for `RECORD_AUDIO` at first use. Partial text appears in italics with a "live partial" chip; after ~1.4 s of silence (or when you tap Stop) the offline model replaces it with final text. Metrics show first-partial position, last finalization time, segment count and finalized audio duration. Copy, Share and Clear are available; finished sessions are saved to a local history (JSON in app storage).
- **Benchmark tab:** lists the clips packaged from `testdata/manifest.json` and runs each through Streaming, Offline and Hybrid pipelines with the selected offline model, showing WER, total latency, RTF, first-partial position, finalization latency and segment count. Audio is fed in 100 ms chunks as fast as possible (compute-only latency).
- **Settings tab:** download/delete models with progress, pick the final-text model, and see storage usage. Remote providers are listed as a phase-2 placeholder.

## On-device models

Models are **not bundled** in the APK. `ModelManager` downloads them on demand from HuggingFace (or GitHub releases for Silero VAD) into the app's private storage, resuming partial downloads with HTTP Range requests and verifying size + SHA-256 before use. The catalog is pinned in `core/models/ModelSpec.kt`:

| Id | Role | Size | Notes |
|---|---|---|---|
| `zipformer-en-streaming-int8` | Live partials | ~73 MB | Zipformer streaming EN (2023-06-26, chunk-16 left-128), Apache-2.0 |
| `parakeet-tdt-0.6b-v2-int8` | Final transcript | ~632 MB | NVIDIA Parakeet TDT 0.6B v2, CC-BY-4.0, best accuracy, recommended |
| `moonshine-base-en-int8` | Final transcript | ~274 MB | Moonshine Base, MIT, fast; good for the emulator |
| `whisper-base-en-int8` | Final transcript | ~153 MB | Whisper Base.en, MIT |
| `silero-vad` | VAD / segmentation | ~0.6 MB | Silero VAD, MIT |

## Audio corpus (testdata)

The English benchmark/test corpus lives in `voice-input-lab/testdata/` (gitignored) and is fetched by:

```bash
bash scripts/fetch-testdata.sh
```

The script downloads pinned archives into `testdata/.cache` (LibriSpeech `test-clean`, 337 MB; FLEURS `en_us` test audio, 290 MB), verifies SHA-256 checksums, extracts them, selects clips of 2–8 s, converts LibriSpeech FLAC to 16 kHz mono PCM16 WAV with ffmpeg, and writes `testdata/manifest.json` (name, asset, reference, duration, sha256, source, license):

- `jfk.wav` — 11 s, public domain (whisper.cpp sample)
- `corpus/librispeech-*.wav` — up to 10 clips from LibriSpeech `test-clean` (CC BY 4.0), 2 per chapter across 5 chapters
- `corpus/fleurs-*.wav` — up to 10 clips from FLEURS `en_us` test (CC BY 4.0), 16 kHz mono float WAVs

Totals: **21 core clips / 126.3 s / 5.6 MB** in the `core` suite, plus **3 derived long-form fixtures / 107.9 s / 3.4 MB** in the `long` suite (generated by the same script from core clips, peak-normalized to 0.9, 16 kHz mono PCM16):

- `long/long-session-1.wav` — 37.48 s: 4 utterances separated by 1.8 s of silence (expects 4 hybrid segments).
- `long/long-session-2.wav` — 42.02 s: 6 utterances separated by 1.6 s of silence (expects 6 hybrid segments).
- `long/long-continuous-1.wav` — 28.36 s: trimmed utterances joined with 20 ms gaps, no pause > 1.4 s, to exercise the 20 s max-segment endpoint.

Total manifest: 24 clips / 234.1 s. Environment variables `LIBRI_CLIPS` and `FLEURS_CLIPS` adjust the core subset sizes. `CorpusLoader.load(assets)` returns the `core` suite (used by the Benchmark tab); `CorpusLoader.load(assets, CorpusLoader.SUITE_LONG)` returns the long fixtures. The Gradle `debug` and `androidTest` source sets package `testdata/` as assets (~9.3 MB); release builds do not include it.

## Tests

```bash
# JVM tests: WAV codec, WER utilities
./gradlew testDebugUnitTest

# Instrumented tests on a connected device or emulator (requires testdata + network for model downloads)
./gradlew connectedDebugAndroidTest
```

The full instrumented suite was validated on a physical **Samsung Galaxy S25 running Android 17 (API 37)**: `OK (26 tests)` in ~99 s (the 3 opt-in tests are skipped; they were run separately and also passed). Android 17 required AndroidX Test 1.7.0 / Espresso 3.7.0 — with the previous Espresso 3.6.1 the Compose UI tests failed on the phone (`NoSuchMethodException: android.hardware.input.InputManager.getInstance`), which does not happen on the API 35 emulator.

Instrumented tests:

- `OfflineRecognitionTest` — model download/checksum/deletion; transcribes `jfk.wav` with Moonshine Base, Whisper Base.en and Parakeet v2, asserting WER thresholds and logging latency/RTF.
- `StreamingRecognitionTest` — Zipformer live partials (accelerated and real-time paced feeds) and Silero VAD segmentation incl. a silence-only check.
- `HybridTranscriptionTest` — two-pass partial replacement per segment, Moonshine and Parakeet accuracy, multi-segment session, propagation of a missing offline model error.
- `AudioRecorderTest` — microphone capture to WAV on the device's real microphone.
- `DictationUiTest` — end-to-end Dictate tab smoke test: grants `RECORD_AUDIO`, downloads models if needed, taps the mic button, waits for "Listening", records for 1.5 s, taps Stop and asserts the UI returns to idle without errors.
- `PersistenceTest` — history JSON and settings round trips (including nullable metrics and unknown model ids).
- `MainActivityTest` — Compose UI: default tab, pipeline card, tab switching, scrolling to the phase-2 placeholder.
- `BenchmarkRunnerTest` — `CorpusLoader` (core + long suites), Streaming/Offline/Hybrid results for `jfk.wav`, gain normalization on a quiet FLEURS clip, and error reporting for missing models.
- `LongFormTranscriptionTest` — long-form segments with only the best setup (Zipformer + Parakeet v2): 4- and 6-utterance sessions must split into the expected number of segments, the 28 s continuous clip must hit the 20 s max-segment endpoint, with WER thresholds and per-segment finalization logs.
- `ParakeetPerformanceTest` — opt-in (`-e runPerf true`) performance run with only Zipformer + Parakeet v2: cold/warm offline whole-clip, warm-up + 3 warm hybrid sessions, per-segment finalization latency, RTF, WER and PSS/native memory. Results on the emulator in [docs/performance.md](docs/performance.md) and on the Galaxy S25 in [docs/performance-device.md](docs/performance-device.md).
- `MlKitBasicBenchmarkTest` — opt-in (`-e runMlkit true`) comparison harness for **ML Kit GenAI Speech Recognition in Basic mode only** on the core corpus (file input, same WAV preprocessing/WER metrics). On the Galaxy S25 Basic mode was `AVAILABLE` and ran all 21 clips (mean WER 16.19%, mean 575 ms/clip — see [docs/mlkit-basic.md](docs/mlkit-basic.md) for outputs and caveats); on the `voicelab_api35` emulator it reports `FeatureStatus.UNAVAILABLE` and is skipped there. The ML Kit dependency is `debugImplementation` only.
- `CorpusBenchmarkReportTest` — opt-in full-corpus run used to produce [docs/benchmark.md](docs/benchmark.md) (emulator) and [docs/benchmark-device.md](docs/benchmark-device.md) (Galaxy S25); skipped unless `-e runBenchmark true` is passed.

Run the opt-in report test and capture its logcat lines:

```bash
adb logcat -c
adb shell am instrument -w -e class \
  com.example.voiceinputlab.CorpusBenchmarkReportTest#runsAllModelsOnCorpus \
  -e runBenchmark true \
  com.example.voiceinputlab.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s VoiceInputLabReport:I | grep 'BENCH|'
```

Models are cached in the app's `filesDir`, so repeated instrumentation runs skip already-downloaded files while the app stays installed. Note that `./gradlew connectedDebugAndroidTest` reinstalls the APKs and can trigger fresh model downloads.

## Measured results — real device (Samsung Galaxy S25, SM-S931B)

Device: **Galaxy S25**, Android 17 (API 37), Snapdragon 8 Elite (SM8750), arm64-v8a, 12 GB RAM, debug APK. Corpus: 21 core clips (jfk.wav + 10 LibriSpeech + 10 FLEURS, 126.3 s), mean WER per clip after text normalization. Full tables including per-clip transcripts: [docs/benchmark-device.md](docs/benchmark-device.md).

| Engine / pipeline (same device, 21 clips) | Mean WER | jfk / LibriSpeech / FLEURS | Mean RTF | Mean total per clip |
|---|---:|---|---:|---:|
| Zipformer streaming only (partials) | 8.47% | 18.18% / 4.58% / 11.39% | 0.066 | 393–461 ms |
| **Zipformer + Parakeet v2 (hybrid)** | **4.91%** | 0.00% / 5.83% / 4.49% | 0.626* | 3,362 ms* |
| Zipformer + Moonshine Base (hybrid) | 5.59% | 0.00% / 4.50% / 7.23% | 0.391* | 2,136 ms* |
| Zipformer + Whisper Base.en (hybrid) | 9.12% | 0.00% / 7.00% / 12.16% | 0.380* | 2,093 ms* |
| **ML Kit GenAI Speech Basic (SODA, file input)** | **16.19%** | 63.64% / 7.09% / 20.55% | 0.101 | 575 ms |

\* The benchmark creates a fresh engine per clip, so per-clip RTF/total include the one-off model load (~2–3 s for Parakeet). Warm numbers are in the table below.

- Accuracy on the phone is essentially the same as on the emulator (Parakeet hybrid 4.91% vs 4.32%; Moonshine 5.59% both; Whisper 9.12% both; streaming 8.47% vs 8.25%).
- **ML Kit Basic** (opt-in test, `MODE_BASIC` only): `FeatureStatus.AVAILABLE` on the phone (Speech Services by Google 20261123; runs Google's SODA one-shot recognizer, no AICore); fast (mean 575 ms per clip, RTF 0.101, punctuation/casing produced) but much less accurate: 16.19% mean WER vs 4.91% for Parakeet hybrid, and it dropped whole phrases on `jfk.wav` ("Ask not.  What's your country can do for you?", 63.64% WER) and one FLEURS clip ("Police officers.", 81.82%). Full per-clip outputs and caveats: [docs/mlkit-basic.md](docs/mlkit-basic.md).

### Long-form and performance — real device (only Zipformer + Parakeet v2)

Detailed tables in [docs/performance-device.md](docs/performance-device.md).

| Zipformer + Parakeet v2 | Emulator x86_64 | Galaxy S25 arm64 |
|---|---:|---:|
| `long-session-1` (37.5 s, 4 utterances): segments / WER | 4 / 0.00% | 4 / 0.00% |
| `long-session-2` (42.0 s, 6 utterances): segments / WER | 6 / 6.49% | 6 / 6.49% |
| `long-continuous-1` (28.4 s, no pauses): segments (20.4 s max rule) / WER | 3 / 6.67% | 3 / 5.33% |
| Offline warm median, 28.4 s clip (RTF) | 2,286 ms (0.081) | **1,836 ms (0.065)** |
| Hybrid warm median, 37.5 s / 4 segments (RTF) | 6,249 ms (0.167) | **5,431 ms (0.145)** |
| Warm per-segment finalize, median (range) | 669 ms (621–982) | **560 ms (539–860)** |
| Cold model load (offline cold minus warm / first segment finalize) | ~2.4 s / 3.4–4.0 s | ~3.4 s / 3.2–4.4 s |
| Steady memory with both models loaded (PSS / native heap) | 1,198 / 1,043 MB | 1,209 / 1,045 MB |
| Peak during whole-clip offline pass (PSS / native heap) | 1,424 / 1,734 MB | 1,420 / 1,735 MB |

- First partial at 0.8–1.2 s of audio; after the user stops, final text replaces the partial after the endpoint wait (up to 1.4 s of silence) + 0.4–0.9 s of warm Parakeet inference ≈ **~2 s**.
- **Takeaway:** on a current flagship the hybrid Parakeet pipeline is comfortable in throughput and accurate; the real costs are **memory** (~1.2 GB steady, ~1.4 GB peak in a whole-clip pass) and **first-load latency** (~3–4 s), essentially the same magnitude as on the emulator. Moonshine Base remains the efficient local alternative (5.59% vs 4.91% WER, 274 MB vs 632 MB model, faster finalization); ML Kit Basic trades accuracy for low latency and zero model management.

### Reference: x86_64 emulator results

Kept for comparison (AVD `voicelab_api35`; ML Kit Basic is `UNAVAILABLE` there because the image ships a March 2024 Speech Services build). Full tables: [docs/benchmark.md](docs/benchmark.md) and [docs/performance.md](docs/performance.md).

| Offline model (final text) | Offline (whole clip) WER | Hybrid WER | Mean RTF offline / hybrid |
|---|---:|---:|---:|
| **Parakeet TDT 0.6B v2 int8** | **4.32%** | **4.32%** | 0.56 / 0.65 |
| Moonshine Base EN int8 | 5.59% | 5.59% | 0.25 / 0.37 |
| Whisper Base.en int8 | 8.69% | 9.12% | 0.25 / 0.36 |
| Streaming partials only (Zipformer streaming EN) | — | 8.25% (partial text) | 0.10 |

- Hybrid matches the offline WER for Parakeet and Moonshine; streaming partials are less accurate (8.25–8.47%) but arrive early: first partial at ~1.2 s of audio (inherent to `chunk-16-left-128`).
- Endpoint: 1.4 s trailing silence (sherpa default) or 20 s max segment; shorter thresholds split natural mid-sentence pauses and degrade hybrid WER.
- Gain normalization matters: FLEURS `en_us` float WAVs peak around 0.005 (~-46 dBFS) and the streaming model produced no tokens until clips were peak-normalized (target 0.9) before inference.

## Running on a real device (arm64)

The debug APK already contains the `arm64-v8a` native libraries (and `x86_64` for the emulator), so the same APK installs on a modern phone:

```bash
adb devices                                   # confirm the phone is listed
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.example.voiceinputlab/.MainActivity
```

Checklist and expectations for physical hardware:

- **ABI:** arm64-v8a only (minSdk 26 / Android 8.0+); 32-bit devices are not supported.
- **First run needs network:** open Settings and download `Zipformer Streaming EN` (~73 MB) plus one offline model. Recommended: Parakeet TDT 0.6B v2 (~632 MB) for best accuracy; Moonshine Base (~274 MB) if storage is tight. All models together are ~1 GB. After downloading, transcription works fully offline (airplane mode is fine).
- **Mic permission:** the mic button requests `RECORD_AUDIO` on first use; denying it shows a clear message and no recording starts.
- **Measured on a Galaxy S25 (Android 17):** first streaming partials at 0.8–1.2 s of audio; warm Parakeet finalization 0.4–0.9 s per segment (5–13 s segments) plus up to 1.4 s endpoint silence ≈ ~2 s until final text replaces the partial; first Parakeet load 3.2–4.4 s (one-off); steady memory with Parakeet + Zipformer loaded ≈ 1.2 GB PSS, peak ≈ 1.4 GB during a whole-clip pass. With Moonshine Base instead of Parakeet the model is 274 MB and finalization is faster, at ~0.7 WER point cost on our corpus (5.59% vs 4.91%). Use the Benchmark tab on the device for real numbers.
- **Validated on device:** full instrumented suite (`am instrument`), full corpus benchmark, long-form segmentation, Parakeet performance test and the ML Kit Basic comparison were all run on the Galaxy S25; results are in `docs/benchmark-device.md`, `docs/performance-device.md` and `docs/mlkit-basic.md`.
- **What to try manually:** dictate a sentence and pause >1.4 s to see the partial replaced by punctuated final text; keep speaking >20 s to force a mid-speech segment; switch the final-text model in Settings; delete and re-download a model; rotate the screen mid-dictation.
- **Known limitations (phase 1):** English only; no remote provider yet (placeholder in Settings); no file import in the UI (the pipeline is exercised by the debug-only Benchmark tab and tests); quiet microphone input is not auto-gained during live dictation (gain normalization is applied to benchmark fixtures); no automatic fallback if a model is missing (the app shows the error); peak memory is not tracked; only debug builds include the test corpus.

## Package overview

- `core/audio/WavCodec.kt` — WAV encode/decode (PCM 8/16/24/32, float 32/64), mono downmix, linear resampling to 16 kHz.
- `core/audio/AudioRecorder.kt` — 16 kHz mono PCM16 capture via `AudioRecord`, emits float chunks + RMS level, can save WAV.
- `core/models/ModelSpec.kt` — pinned model catalog (`ModelCatalog`).
- `core/models/ModelManager.kt` — resumable download, SHA-256 verification, install/delete, storage accounting.
- `core/text/Wer.kt` — text normalization and Word Error Rate.
- `speech/TranscriptionEngine.kt` — backend-agnostic interface (local now, remote later).
- `speech/OfflineSpeechEngine.kt` — sherpa-onnx offline recognizer for Parakeet / Moonshine / Whisper.
- `speech/StreamingSpeechEngine.kt` — sherpa-onnx online Zipformer recognizer emitting live partials per segment (`StreamingSession`, `StreamingUpdate`, endpointing).
- `speech/HybridSpeechEngine.kt` — two-pass session: streams partials, buffers segment audio, runs the offline model at endpoints (`HybridSession`, `HybridUpdate`, `HybridSegment`); errors propagate with no fallback.
- `speech/VadSegmenter.kt` — Silero VAD wrapper returning completed speech segments and speech-detected state.
- `speech/StreamingSimulator.kt` — feeds WAV audio into streaming/hybrid sessions in 100 ms chunks (accelerated or real-time) and records timestamped events; used by tests and the benchmark.
- `benchmark/Benchmark.kt` — `CorpusLoader`, `BenchmarkRunner`, result models.
- `data/SettingsStore.kt`, `data/HistoryStore.kt` — preferences and local JSON history.
- `ui/AppViewModel.kt` — models, dictation session orchestration (capture → queued chunks → hybrid session → history), benchmark state.
- `ui/screens/*` — Compose screens for Dictate, Benchmark and Settings.

## Status

- [x] M0 — Project scaffold, build and "Hello" screen.
- [x] M1 — Audio core and offline transcription (capture, WAV codec/resampling, sherpa-onnx, model manager, offline engines, instrumented tests on emulator).
- [x] M2 — Live streaming (partials) with Zipformer streaming EN + Silero VAD segmentation and WAV-fed streaming simulator.
- [x] M3 — Hybrid transcription: streaming partials replaced by offline high-accuracy final text per segment; missing-model errors propagated.
- [x] M4 — Full Compose UI (Dictate / Benchmark / Settings), local history, model management.
- [x] M5 — Corpus (jfk + 10 LibriSpeech + 10 FLEURS), in-app benchmark, opt-in full-corpus report (`docs/benchmark.md`) and instrumented tests for audio, engines, hybrid, benchmark and persistence.
- [x] M6 — Final validation and documentation, including real-device validation on Samsung Galaxy S25 (Android 17): full suite green, corpus benchmark, long-form/performance, ML Kit Basic comparison ([docs/benchmark-device.md](docs/benchmark-device.md), [docs/performance-device.md](docs/performance-device.md), [docs/mlkit-basic.md](docs/mlkit-basic.md)).
