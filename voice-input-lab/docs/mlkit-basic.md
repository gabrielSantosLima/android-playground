# ML Kit GenAI Speech Recognition — Basic mode (comparison attempt, 2026-12-28)

Goal: run the same 21-clip core corpus through **ML Kit GenAI Speech Recognition in `MODE_BASIC` only** (`com.google.mlkit:genai-speech-recognition:1.0.0-beta1`) and compare WER/latency with the local sherpa-onnx pipelines in [benchmark.md](benchmark.md).

Result: **blocked on the emulator** — ML Kit reports `FeatureStatus.UNAVAILABLE` (0) for `MODE_BASIC`, so no accuracy or latency numbers could be measured there. The harness is implemented and ready to run on a physical device.

## Harness

- `app/src/androidTest/java/com/example/voiceinputlab/MlKitBasicBenchmarkTest.kt` (opt-in, `-e runMlkit true`).
- Dependency `com.google.mlkit:genai-speech-recognition:1.0.0-beta1` is declared as `debugImplementation` so ML Kit's auto-init `ContentProvider` merges into the debug app manifest (with `androidTestImplementation` only, initialization failed with `MlKitContext has not been initialized` / NPE). **Release builds do not include ML Kit**; the debug APK grows from 103.0 MB to 105.9 MB.
- Flow per clip: decode asset → peak-normalize to 0.9 → write 16 kHz mono PCM16 WAV to app cache (identical preprocessing to `BenchmarkRunner`) → `SpeechRecognizerOptions(locale = Locale.US, preferredMode = MODE_BASIC)` → `checkStatus()`; if `DOWNLOADABLE`, collect `download()`; if `AVAILABLE`, run `AudioSource.fromFile(wav)` with `speechRecognizerRequest { audioSource = ... }`.
- Metrics: final text = `FinalTextResponse.text` values joined; elapsed wall time from starting `startRecognition` collection until `CompletedResponse`; WER via `Wer.wordErrorRate(reference, text)`; RTF = elapsed / audio duration. One unmeasured warm-up on `jfk.wav`, then all 21 core clips.
- The test skips (JUnit assumption) when Basic mode is unavailable, after logging the status.

## What happened on the emulator

Environment: AVD `voicelab_api35`, `sdk_gphone64_x86_64`, API 35, `google_apis` image (x86_64), no AICore package installed.

```text
MLKIT|status|mode=BASIC|initial=0|available=3|downloadable=1|downloading=2|unavailable=0|androidSdk=35
MLKIT|result|unavailableOnThisDevice|status=0
```

- `checkStatus()` returned **0 = `FeatureStatus.UNAVAILABLE`**; since the feature is not offered as `DOWNLOADABLE`, there was no model to download and `startRecognition` was never reached.
- Cause: Basic mode is backed by the standard on-device speech models from **Speech Services by Google** (`com.google.android.tts`), which must be up to date and have the `en-US` language pack installed. The AVD ships an old build:

  | Package | Version on AVD | Notes |
  |---|---|---|
  | `com.google.android.tts` | `googletts.google-speech-apk_20240319.00_p0.617183227` (versionCode **210476567**, March 2024) | publicly reported minimum for ML Kit speech Basic is around **210665810**; updating via Play is not possible on this `google_apis` image |
  | `com.google.android.as` | `V.0.playstore.pixel6.644985585` | Android System Intelligence; provides a separate `RecognitionService` |
  | `com.google.android.aicore` | not installed | only needed for `MODE_ADVANCED` (Gemini Nano), which was not tested |
  | `com.android.vending` | 1.8 (stub) | not a usable Play Store on this image |

- Community reports in late 2026 similarly note that emulator images generally report ML Kit speech as `UNAVAILABLE` because the Google on-device speech service/model is missing or outdated. `MlKit.initialize` could not be used as a workaround; the status comes from the on-device feature/model state, not from SDK initialization.
- For reference, the platform probe on the same AVD reported `SpeechRecognizer.isRecognitionAvailable = true` and `isOnDeviceRecognitionAvailable = true`, with default service `com.google.android.tts/GoogleTTSRecognitionService` — the legacy recognizer entry point exists, but ML Kit's version check still rejects the feature.

## How to get real numbers (physical device)

Requirements: Android 12+ (API 31+) device with Google services, **Speech Services by Google updated via Play Store** (recent 2026 build), English (US) on-device language pack available, locked bootloader is fine for Basic mode.

```bash
# From the repo, with the debug APK and androidTest APK installed on the device:
adb install -r voice-input-lab/app/build/outputs/apk/debug/app-debug.apk
adb install -r voice-input-lab/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w -e class \
  com.example.voiceinputlab.MlKitBasicBenchmarkTest#mlKitBasic_corpusBenchmark \
  -e runMlkit true \
  com.example.voiceinputlab.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s VoiceInputLabMlKit:I | grep 'MLKIT|'
```

Expected log lines when the model is available:

```text
MLKIT|status|mode=BASIC|initial=3|...            # AVAILABLE (or 1 = DOWNLOADABLE followed by MLKIT|download|...)
MLKIT|warmup|clip=jfk.wav|elapsedMs=...|...
MLKIT|clip|<name>|wer=0.xxxx|elapsedMs=...|rtf=...|finals=...|partials=...|error=-|text=...
MLKIT|result|done|clips=21|ok=21
```

Then build the comparison table against the existing Parakeet/Moonshine/Whisper numbers (same 21 clips, same WER function, same normalized WAVs). Nothing can be concluded about ML Kit Basic accuracy from the emulator run; the only verified facts are that the integration compiles, the status API behaves as documented, and the unavailable path degrades to a skipped test with an explicit reason.
