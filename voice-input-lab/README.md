# VoiceInputLab

Android sample app for **live voice input transcription in English**, prioritizing the **best possible on-device accuracy** on a modern phone.

- **Stack:** Kotlin, Jetpack Compose, Material 3, minSdk 26, target/compileSdk 36.
- **Hybrid (two-pass) pipeline:** live partials from Zipformer streaming EN; at each segment endpoint (or when you press Stop) the segment audio is re-transcribed by an offline model (Parakeet TDT 0.6B v2 int8 by default, or Moonshine Base / Whisper Base.en) and the partial is replaced by the final text.
- **Phase 1:** fully local. Remote transcription (Groq Whisper, etc.) is deferred to a future phase; the UI shows a disabled placeholder and `TranscriptionEngine` is ready for it.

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

# Instrumented tests on a running emulator (requires testdata + network for model downloads)
./gradlew connectedDebugAndroidTest
```

Instrumented tests:

- `OfflineRecognitionTest` — model download/checksum/deletion; transcribes `jfk.wav` with Moonshine Base, Whisper Base.en and Parakeet v2, asserting WER thresholds and logging latency/RTF.
- `StreamingRecognitionTest` — Zipformer live partials (accelerated and real-time paced feeds) and Silero VAD segmentation incl. a silence-only check.
- `HybridTranscriptionTest` — two-pass partial replacement per segment, Moonshine and Parakeet accuracy, multi-segment session, propagation of a missing offline model error.
- `AudioRecorderTest` — microphone capture to WAV on the emulator.
- `DictationUiTest` — end-to-end Dictate tab smoke test: grants `RECORD_AUDIO`, downloads models if needed, taps the mic button, waits for "Listening", records emulator silence, taps Stop and asserts the UI returns to idle without errors.
- `PersistenceTest` — history JSON and settings round trips (including nullable metrics and unknown model ids).
- `MainActivityTest` — Compose UI: default tab, pipeline card, tab switching, scrolling to the phase-2 placeholder.
- `BenchmarkRunnerTest` — `CorpusLoader` (core + long suites), Streaming/Offline/Hybrid results for `jfk.wav`, gain normalization on a quiet FLEURS clip, and error reporting for missing models.
- `LongFormTranscriptionTest` — long-form segments with only the best setup (Zipformer + Parakeet v2): 4- and 6-utterance sessions must split into the expected number of segments, the 28 s continuous clip must hit the 20 s max-segment endpoint, with WER thresholds and per-segment finalization logs.
- `ParakeetPerformanceTest` — opt-in (`-e runPerf true`) performance run with only Zipformer + Parakeet v2: cold/warm offline whole-clip, warm-up + 3 warm hybrid sessions, per-segment finalization latency, RTF, WER and PSS/native memory. Results in [docs/performance.md](docs/performance.md).
- `MlKitBasicBenchmarkTest` — opt-in (`-e runMlkit true`) comparison harness for **ML Kit GenAI Speech Recognition in Basic mode only** on the core corpus (file input, same WAV preprocessing/WER metrics). On the `voicelab_api35` emulator Basic mode reports `FeatureStatus.UNAVAILABLE` (old Speech Services by Google build, no on-device language pack), so the test is skipped there; details and the physical-device instructions are in [docs/mlkit-basic.md](docs/mlkit-basic.md). The ML Kit dependency is `debugImplementation` only.
- `CorpusBenchmarkReportTest` — opt-in full-corpus run used to produce [docs/benchmark.md](docs/benchmark.md); skipped unless `-e runBenchmark true` is passed.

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

## Measured results (emulator `voicelab_api35`, x86_64)

Full 21-clip corpus (jfk.wav + 10 LibriSpeech + 10 FLEURS, ~126 s), mean WER per clip after text normalization; complete tables including per-clip transcripts and latencies are in [docs/benchmark.md](docs/benchmark.md).

| Offline model (final text) | Offline (whole clip) WER | Hybrid WER | Mean RTF offline / hybrid | Mean finalize (includes first-time model load) |
|---|---:|---:|---:|---:|
| **Parakeet TDT 0.6B v2 int8** | **4.32%** | **4.32%** | 0.56 / 0.65 | 2,899 ms |
| Moonshine Base EN int8 | 5.59% | 5.59% | 0.25 / 0.37 | 1,359 ms |
| Whisper Base.en int8 | 8.69% | 9.12% | 0.25 / 0.36 | 1,362 ms |
| Streaming partials only (Zipformer streaming EN, same for all) | — | 8.25% (partial text) | 0.10 | — |

- Hybrid matches the offline WER for Parakeet and Moonshine on this corpus; the streaming partial text is noticeably less accurate (8.25%) but arrives early: first partial at ~1.2 s of audio (mean 1.32 s), inherent to the `chunk-16-left-128` streaming model.
- Endpoint: 1.4 s trailing silence (sherpa default) or 20 s max segment; shorter thresholds split natural mid-sentence pauses and degrade hybrid WER.
- Corpus-level WER: Parakeet 0.00% on `jfk.wav`, 4.58% on LibriSpeech, 4.49% on FLEURS. On `jfk.wav` specifically, all three offline models score WER 0.000 and the streaming-only text scores 13.64% (18.18% before gain normalization).
- `jfk.wav` latency (single 11 s clip, warm): Moonshine Base 1.35 s (RTF 0.12), Whisper Base.en 1.87 s (RTF 0.17), Parakeet v2 3.33 s (RTF 0.30). Parakeet finalizes the first hybrid segment in ~2.7–3.5 s (model load included) and later segments in 154–476 ms.
- Quiet audio matters: FLEURS `en_us` float WAVs peak around 0.005 (~-46 dBFS) and the streaming model produced no tokens until clips were peak-normalized (target 0.9) before inference.
- Absolute latencies are from a software-GPU x86_64 emulator and are not representative of a modern arm64 phone (expected to be faster).

### Long-form and performance (only Zipformer + Parakeet v2)

Detailed tables in [docs/performance.md](docs/performance.md).

- **Long sessions:** `long-session-1` (37.5 s, 4 utterances) → 4 finalized segments, WER 0.00%; `long-session-2` (42.0 s, 6 utterances) → 6 segments, WER 6.49%; `long-continuous-1` (28.4 s without pauses) → first segment force-closed at 20.4 s (20 s rule), 3 segments total, WER 6.67%. First partial at 0.8–1.2 s.
- **Warm speed (emulator):** offline whole-clip on 28.4 s: median 2,286 ms, RTF 0.081 (cold 4,726 ms incl. load, RTF 0.167); hybrid on 37.5 s / 4 segments: median 6,249 ms wall, RTF 0.167, 3 runs within 25 ms. Per-segment Parakeet finalization warm: 0.43–0.98 s (median 669 ms, finalize-only RTF ≈ 0.071); the first segment pays the model load (~2.4–3.4 s).
- **Memory:** with both models loaded, steady PSS ≈ 1.2 GB (native heap ≈ 1.04 GB); whole-clip offline peaked at PSS ≈ 1.42 GB / native ≈ 1.73 GB. Memory returns near baseline (PSS 251 MB) after closing the engines.
- **Perceived finalization delay:** endpoint wait (up to 1.4 s of silence) + ~0.6–1.0 s of Parakeet inference ≈ ~2 s warm on the emulator.
- **Takeaway:** accuracy holds on long/multi-segment audio and throughput is comfortable; the heavy costs are memory (~1.0–1.4 GB) and first-load latency. Moonshine Base (5.59% WER, ~274 MB model, much faster finalization) is the natural fallback to evaluate if those matter more than the last ~1 WER point on constrained devices.

### ML Kit Basic (comparison attempt)

Harness implemented (`MlKitBasicBenchmarkTest`, opt-in, `MODE_BASIC` only); on the emulator `checkStatus()` returned `FeatureStatus.UNAVAILABLE` (0) because the AVD's Speech Services by Google is a March 2024 build and the on-device language pack is absent, so no WER/latency numbers could be collected there. See [docs/mlkit-basic.md](docs/mlkit-basic.md) for evidence, causes and the physical-device commands to obtain the numbers.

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
- **Expected latency:** the measured numbers in this README come from a software-GPU x86_64 emulator. A modern arm64 phone with 8 GB+ RAM should be faster, especially for Parakeet; expect first streaming partials around 0.6–1.2 s after speech starts, warm per-segment finalization well under a second for short segments, and a one-off model load (seconds) at the first finalization or first whole-clip decode. Use the Benchmark tab on the device for real numbers.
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
- [ ] M6 — Final validation and documentation (in progress).
