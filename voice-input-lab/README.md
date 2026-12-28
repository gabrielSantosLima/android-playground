# VoiceInputLab

Android sample app for live English voice input that runs entirely on the device. It shows partial text while you speak and replaces it with a more accurate final transcript when you pause or tap Stop.

Kotlin, Jetpack Compose (Material 3), minSdk 26, compile/target SDK 36. Speech recognition is done with [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx); the APK does not bundle any models.

## How it works

A Zipformer streaming model (English, int8) produces live partials and detects segment endpoints: 1.4 s of trailing silence, or 20 s of continuous speech. The audio of each segment is buffered and, once the segment closes, re-transcribed by an offline model. The offline model's text replaces the partial. Parakeet TDT 0.6B v2 int8 is the default; Moonshine Base and Whisper Base.en can be selected in Settings.

The first finalization of a session includes the one-off model load, which takes a few seconds for Parakeet. Missing models and decoding failures are shown in the UI; there is no automatic fallback between models.

The app has three tabs:

- **Dictate** — microphone button, live partial text in italics, final text, session metrics (first partial, last finalization, segment count, audio duration), copy/share/clear and a local history.
- **Benchmark** — runs the clips packaged in `testdata/manifest.json` through the Streaming, Offline and Hybrid pipelines with the selected offline model and reports WER, latency, RTF, first-partial position and finalization time.
- **Settings** — download or delete models (with progress), choose the model used for final text and see storage usage. Remote providers are not implemented; the entry there is a placeholder.

## Build and run

Requirements: Android SDK platform 36 and build-tools 36, JDK 17 or newer (`JAVA_HOME`), and a device or emulator running Android 8.0+ (API 26+). Native libraries are shipped for `arm64-v8a` and `x86_64` only.

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.example.voiceinputlab/.MainActivity
```

The debug APK is about 106 MB. It includes the audio fixtures used by the Benchmark tab and, for the ML Kit comparison test only, ML Kit GenAI Speech Recognition. Release builds contain neither and are about 88 MB.

On first launch, open Settings and download the streaming model plus one offline model. After that, transcription works offline. The microphone permission is requested the first time you tap the mic button.

## Models

Models are downloaded on demand into the app's private storage, with resumable HTTP downloads and SHA-256 verification against the pinned catalog in `core/models/ModelSpec.kt`.

| Id | Role | Size | Model |
|---|---|---:|---|
| `zipformer-en-streaming-int8` | Live partials and endpointing | ~73 MB | Zipformer streaming EN (2023-06-26), Apache-2.0 |
| `parakeet-tdt-0.6b-v2-int8` | Final text | ~632 MB | NVIDIA Parakeet TDT 0.6B v2, CC-BY-4.0 |
| `moonshine-base-en-int8` | Final text | ~274 MB | Moonshine Base, MIT |
| `whisper-base-en-int8` | Final text | ~153 MB | Whisper Base.en, MIT |
| `silero-vad` | Voice activity detection | ~0.6 MB | Silero VAD, MIT |

## Test data

```bash
bash scripts/fetch-testdata.sh
```

The script needs `bash`, `curl`, `tar`, `sha256sum`, `python3` and `ffmpeg`. It downloads pinned archives of LibriSpeech `test-clean` and FLEURS `en_us` test, verifies checksums, picks clips of 2–8 s and writes `testdata/manifest.json` with the reference transcript of each clip. Everything under `testdata/` is gitignored.

- `jfk.wav` — 11 s, public domain
- `corpus/librispeech-*.wav` — 10 clips
- `corpus/fleurs-*.wav` — 10 clips

The script also builds three longer fixtures from those clips: two multi-utterance sessions (37.5 s with 4 utterances and 1.8 s gaps; 42.0 s with 6 utterances and 1.6 s gaps) and a 28.4 s continuous clip with no pause longer than 1.4 s, used to exercise the 20 s segment limit.

## Tests

```bash
./gradlew testDebugUnitTest            # WAV codec, audio preprocessing, WER utilities
./gradlew connectedDebugAndroidTest    # instrumented suite on a device or emulator
```

The instrumented suite covers model download and verification, offline transcription with all three models, streaming partials and Silero VAD, the hybrid segment logic (including missing-model errors), microphone capture to WAV, the Dictate UI flow, history and settings persistence, the benchmark runner and the long-form segmentation. The full suite was run on a Galaxy S25 with 26 tests (0 failures; the opt-in tests below are skipped by the default run) and also on an API 35 x86_64 emulator. On Android 17 the UI tests need AndroidX Test 1.7.0 and Espresso 3.7.0; older Espresso versions fail there.

Opt-in tests are started directly and log to logcat:

```bash
adb logcat -c
adb shell am instrument -w -e class \
  com.example.voiceinputlab.CorpusBenchmarkReportTest#runsAllModelsOnCorpus \
  -e runBenchmark true \
  com.example.voiceinputlab.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s VoiceInputLabReport:I | grep 'BENCH|'
```

- `CorpusBenchmarkReportTest` (`-e runBenchmark true`) — runs the 21 core clips through all three offline models and the streaming and hybrid pipelines; used for the corpus tables below.
- `ParakeetPerformanceTest` (`-e runPerf true`) — cold and warm offline runs, warm hybrid runs, per-segment finalization and memory with Zipformer + Parakeet v2 only.
- `MlKitBasicBenchmarkTest` (`-e runMlkit true`) — ML Kit GenAI Speech Recognition in Basic mode on the same clips.
- `RecordingsAnalysisTest` (`-e analyzeRecordings true -e phrase "..."`) — re-transcribes the WAV files saved by the app with every engine (used to look at the "start gym mode" recordings).

The opt-in tests use `testdata` and the models already downloaded on the device. Reinstalling the app data requires downloading the models again.

## Results

### Corpus — Samsung Galaxy S25 (Android 17, Snapdragon 8 Elite, 12 GB)

21 clips (jfk.wav, 10 LibriSpeech, 10 FLEURS), 126.3 s total. WER is the mean per-clip word error rate after normalizing case and punctuation. Full per-clip tables are in [docs/benchmark-device.md](docs/benchmark-device.md).

| Pipeline | Mean WER | jfk / LibriSpeech / FLEURS | Mean RTF | Mean time per clip |
|---|---:|---|---:|---:|
| Zipformer streaming only | 8.47% | 18.18% / 4.58% / 11.39% | 0.066 | ~0.4 s |
| Zipformer + Parakeet v2 | **4.91%** | 0.00% / 5.83% / 4.49% | 0.626* | 3.36 s* |
| Zipformer + Moonshine Base | 5.59% | 0.00% / 4.50% / 7.23% | 0.391* | 2.14 s* |
| Zipformer + Whisper Base.en | 9.12% | 0.00% / 7.00% / 12.16% | 0.380* | 2.09 s* |
| ML Kit GenAI Speech, Basic mode | 16.19% | 63.64% / 7.09% / 20.55% | 0.101 | 0.58 s |

\* The benchmark builds a fresh engine for every clip, so these times include loading the offline model (~2–3 s for Parakeet). Warm numbers are in the performance section.

Parakeet v2 is the most accurate of the local models, and the hybrid pipeline keeps its accuracy (it equals whole-clip offline decoding on this corpus). Streaming-only partials are less accurate but arrive while the user is still speaking. The same numbers came out of the emulator run (Parakeet 4.32%, Moonshine 5.59%, Whisper 9.12%, streaming 8.25%); per-clip tables are in [docs/benchmark.md](docs/benchmark.md).

ML Kit Basic was run on the same clips as a comparison (it uses Google's SODA one-shot recognizer through Speech Services by Google). It is fast and punctuates well, but it lost whole phrases on two clips: `jfk.wav` became "Ask not. What's your country can do for you?" and one FLEURS clip became "Police officers.". Details and per-clip output are in [docs/mlkit-basic.md](docs/mlkit-basic.md). On the emulator ML Kit reports `UNAVAILABLE` and the test is skipped.

### Long audio and performance — Zipformer + Parakeet v2

Measured with `LongFormTranscriptionTest` and `ParakeetPerformanceTest`; tables for the phone and the emulator are in [docs/performance-device.md](docs/performance-device.md) and [docs/performance.md](docs/performance.md).

| | Emulator (x86_64) | Galaxy S25 |
|---|---:|---:|
| 37.5 s session, 4 utterances: segments / WER | 4 / 0.00% | 4 / 0.00% |
| 42.0 s session, 6 utterances: segments / WER | 6 / 6.49% | 6 / 6.49% |
| 28.4 s continuous speech: segments / WER | 3 (first closed at 20.4 s) / 6.67% | 3 (first closed at 20.4 s) / 5.33% |
| Offline, 28.4 s clip, warm median (RTF) | 2,286 ms (0.081) | 1,836 ms (0.065) |
| Hybrid, 37.5 s session, warm median (RTF) | 6,249 ms (0.167) | 5,431 ms (0.145) |
| Per-segment finalization, warm median (range) | 669 ms (621–982) | 560 ms (539–860) |
| First model load | ~2.4 s offline / 3.4–4.0 s first segment | ~3.4 s offline / 3.2–4.4 s first segment |
| Memory with both models loaded, PSS / native heap | 1,198 / 1,043 MB | 1,209 / 1,045 MB |
| Peak during a whole-clip offline pass, PSS / native heap | 1,424 / 1,734 MB | 1,420 / 1,735 MB |

The first partial appears 0.8–1.2 s into speech. After the speaker stops, the final text replaces the partial after the endpoint wait (up to 1.4 s of silence) plus the offline decode, about 2 s in total when warm. Long sessions were split at every utterance boundary without lost or duplicated words.

Two things turned up during testing. The endpoint was originally 1.0 s of silence; the natural pauses in `jfk.wav` (about 1 s) then split the sentence mid-phrase and hybrid WER went up to 4.5–9.1%. With the sherpa-onnx default of 1.4 s the clip stays in one segment and WER is 0. Also, FLEURS `en_us` float WAVs peak around 0.005 and the streaming model produced no tokens on them until clips were peak-normalized to 0.9 before inference; `BenchmarkRunner` does that for all clips.

### Remote providers

Not integrated. Groq's free tier was tried directly with `curl` on the same recordings. The limits observed were 100 requests per window, 1,800 audio-seconds per hour, about 10 requests per minute and 25 MB per file, with no streaming. On five repeated calls per recording with `temperature=0`, every combination was deterministic and took 0.4–0.7 s per request (median 0.43–0.55 s). `whisper-large-v3-turbo` returned "Start Gym Mode" for the clearest take (and "Start Gene Mode" / "Start Jim Mode" for the other two); `whisper-large-v3` returned "Start Gem Mode" / "Start GIMP Mode". The full corpus run was not completed, and the free-tier limits were considered too tight for an in-app remote mode.

## Known limitations

- English only; the local models are English checkpoints.
- No file import in the UI. Audio files are only exercised by the debug Benchmark tab and the tests.
- Live microphone input is not gain-normalized; only the benchmark clips are.
- No automatic fallback if a model is missing or fails; the error is shown in the UI.
- Memory with Parakeet loaded is around 1.2 GB (PSS), so a device with 6 GB or less is a better fit for Moonshine Base.
- Only debug builds include the test corpus and ML Kit.

## Project layout

```
app/src/main/java/com/example/voiceinputlab/
  core/audio/      AudioRecorder (16 kHz PCM capture), WavCodec, AudioPreprocessor
  core/models/     ModelCatalog (pinned models), ModelManager (download, checksum, delete)
  core/text/       Wer (normalization and word error rate)
  speech/          StreamingSpeechEngine, OfflineSpeechEngine, HybridSpeechEngine,
                   VadSegmenter, StreamingSimulator, TranscriptionEngine
  benchmark/       CorpusLoader, BenchmarkRunner
  data/            SettingsStore, HistoryStore
  ui/              AppViewModel and the Dictate / Benchmark / Settings screens
app/src/test/      JVM tests (WAV codec, preprocessing, WER)
app/src/androidTest/  instrumented tests and opt-in report tests
scripts/           fetch-testdata.sh, build_testdata.py, render_benchmark_report.py, start-emulator.sh
docs/              benchmark, performance and ML Kit reports
```
