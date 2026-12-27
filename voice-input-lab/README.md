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

## Tests

```bash
# JVM tests
./gradlew testDebugUnitTest

# Instrumented tests on a running emulator
./gradlew connectedDebugAndroidTest
```

## Status

- [x] M0 — Project scaffold, build and "Hello" screen.
- [ ] M1 — Audio core and offline transcription.
- [ ] M2 — Live streaming (partials).
- [ ] M3 — Hybrid transcription (high-accuracy final text).
- [ ] M4 — Full UI (Dictate / Benchmark / Settings).
- [ ] M5 — Corpus, benchmark and instrumented tests.
- [ ] M6 — Final validation and documentation.
