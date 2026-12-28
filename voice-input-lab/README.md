# VoiceInputLab

Android sample app for on-device English voice input. While you speak it shows partial text from a streaming model; when you pause, an offline model re-transcribes the segment.

Kotlin, Jetpack Compose, minSdk 26, compile/target SDK 36. Recognition runs through sherpa-onnx; models download on demand.

## How it works

- Zipformer streaming EN (int8) gives partials and closes a segment after 1.4 s of silence or 20 s of speech.
- Each closed segment is decoded again by an offline model: Parakeet TDT 0.6B v2 int8 by default, or Moonshine Base / Whisper Base.en selected in Settings.
- Missing models and decode failures are shown in the UI; there is no automatic fallback.

## Build and run

Need SDK 36, JDK 17+ and an API 26+ device (arm64-v8a) or emulator (x86_64).

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.example.voiceinputlab/.MainActivity
```

On first launch open Settings and download `Zipformer Streaming EN` (~73 MB) and one offline model: Parakeet (~632 MB), Moonshine Base (~274 MB) or Whisper Base.en (~153 MB). The debug APK is about 106 MB (it carries the test clips and, for the comparison test, ML Kit); release is about 88 MB.

## Test data and tests

`bash scripts/fetch-testdata.sh` (needs `bash`, `curl`, `tar`, `sha256sum`, `python3`, `ffmpeg`) writes the gitignored `testdata/`: `jfk.wav`, 10 LibriSpeech and 10 FLEURS clips (21 clips, 126 s) and three concatenated long fixtures of 37.5 s, 42.0 s and 28.4 s.

```bash
./gradlew testDebugUnitTest          # WAV codec, preprocessing, WER
./gradlew connectedDebugAndroidTest  # instrumented suite
```

On a Galaxy S25 (Android 17) 26 instrumented tests passed; the 12 JVM tests pass too. Four report tests are opt-in and skipped in the default run: `CorpusBenchmarkReportTest` (full corpus), `ParakeetPerformanceTest` (cold/warm timings and memory), `MlKitBasicBenchmarkTest` (ML Kit Basic on the same clips) and `RecordingsAnalysisTest` (re-runs saved dictation WAVs through every engine). They are started with `am instrument -e class ...`; the flags are in each class header.

## Results

21 clips on the Galaxy S25 (Android 17, Snapdragon 8 Elite, 12 GB RAM). WER is the mean per-clip word error rate after case and punctuation normalization.

| Pipeline | WER | Mean RTF | Mean time per clip |
|---|---:|---:|---:|
| Zipformer streaming only | 8.47% | 0.066 | ~0.4 s |
| Zipformer + Parakeet v2 | 4.91% | 0.626* | 3.36 s* |
| Zipformer + Moonshine Base | 5.59% | 0.391* | 2.14 s* |
| Zipformer + Whisper Base.en | 9.12% | 0.380* | 2.09 s* |
| ML Kit GenAI Speech, Basic mode | 16.19% | 0.101 | 0.58 s |

\* A new engine is created for each clip, so the time includes loading the offline model (~2–3 s for Parakeet). RTF is the mean of per-clip values.

Parakeet has the lowest WER here, and its hybrid WER matches whole-clip offline decoding (4.91%). On the long fixtures it produced 4 segments for the 4-utterance session (WER 0%), 6 for the 6-utterance session (6.49%) and 3 for the 28.4 s continuous clip, whose first segment was closed at 20.4 s (5.33%). Warm timings on the phone: 1.84 s for the 28.4 s clip offline (RTF 0.065), 5.43 s for the 37.5 s session hybrid (RTF 0.145), per-segment finalization median 560 ms. Steady memory in hybrid mode is about 1.2 GB PSS; a whole-clip offline pass peaks at 1.4 GB.

ML Kit Basic dropped phrases on two clips: `jfk.wav` came back as "Ask not. What's your country can do for you?" and one FLEURS clip as "Police officers.". The emulator gave the same order for the local models (Parakeet 4.32%, Moonshine 5.59%, streaming 8.25%, Whisper 9.12%); ML Kit was unavailable there.

Per-clip tables and methodology: [docs/benchmark-device.md](docs/benchmark-device.md) (phone), [docs/benchmark.md](docs/benchmark.md) (emulator), [docs/performance-device.md](docs/performance-device.md), [docs/performance.md](docs/performance.md), [docs/mlkit-basic.md](docs/mlkit-basic.md). Remote providers are not implemented; Groq's free tier was tried with curl (about 10 requests/min, 1,800 audio-seconds/hour, 100 requests per window) and is too limited for an in-app mode.

## Notes

- English only.
- Audio files can only be fed through the debug Benchmark tab and tests; the UI records from the microphone.
- Live microphone input is not gain-normalized; benchmark clips are peak-normalized to 0.9.
- On a 6 GB device, prefer Moonshine Base over Parakeet.
