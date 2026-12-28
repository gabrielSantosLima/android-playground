# VoiceInputLab — Long-form and performance results on the emulator (Zipformer streaming + Parakeet TDT 0.6B v2 int8)

Only the best-scoring combination from [benchmark.md](benchmark.md) was measured here: **Zipformer streaming EN (int8)** for live partials/endpoints plus **NVIDIA Parakeet TDT 0.6B v2 (int8)** for final text.

> **Real device:** the same tests were later run on a physical **Samsung Galaxy S25 (SM-S931B, Android 17, arm64-v8a)** — see [performance-device.md](performance-device.md) for those results (warm offline RTF 0.065, hybrid RTF 0.145, per-segment finalize median 560 ms, same memory footprint). This file keeps the original x86_64 emulator measurements for comparison.

## Environment

- Emulator AVD `voicelab_api35`: `sdk_gphone64_x86_64`, ABI `x86_64` (host `arm64-v8a`), API 35, 6 vCPUs exposed, software GPU, 6 GB RAM.
- sherpa-onnx v2.0.4 from JitPack, greedy search; streaming model uses 2 threads, offline Parakeet up to 4 threads.
- Fixtures from the `long` suite in `testdata/manifest.json`, derived by `scripts/build_testdata.py` from core clips (peak-normalized to 0.9, 16 kHz mono PCM16):
  - `long-session-1` — 37.48 s: 4 utterances (`jfk.wav`, LibriSpeech `1089-134686-0002`, FLEURS `10335587906469246566`, LibriSpeech `121-127105-0002`) separated by 1.8 s of silence.
  - `long-session-2` — 42.02 s: 6 utterances (LibriSpeech `1089-134686-0001`, FLEURS `15618717836108767541`, LibriSpeech `121-121726-0001`, FLEURS `621925716775998155`, FLEURS `10492135991603561867`, LibriSpeech `1188-133604-0010`) separated by 1.6 s of silence.
  - `long-continuous-1` — 28.36 s: 5 utterances trimmed and joined with 20 ms gaps (no pause > 1.4 s), exercising the 20 s max-segment endpoint.
- Hybrid settings: endpoint after 1.4 s trailing silence, 20 s max utterance, 100 ms feed chunks. Audio is fed as fast as the pipeline accepts it, so wall times are compute-only (no real-time pacing).

## A. Long-form segmentation (`LongFormTranscriptionTest`, regular suite)

| Fixture | Audio | Finalized segments | Segment audio (ms) | Parakeet finalize per segment (ms) | WER | First partial (audio position) | Total compute wall | RTF |
|---|---:|---:|---|---|---:|---:|---:|---:|
| `long-session-1` | 37.48 s | **4** (expected 4) | 12,700 / 8,300 / 8,600 / 7,880 | 3,407* / 661 / 677 / 624 | **0.00%** | 1,200 ms | 8,818 ms | 0.235 |
| `long-session-2` | 42.02 s | **6** (expected 6) | 5,000 / 8,300 / 8,300 / 7,400 / 6,400 / 6,615 | 428 / 660 / 632 / 599 / 510 / 561 | **6.49%** | 1,200 ms | 7,145 ms | 0.170 |
| `long-continuous-1` | 28.36 s | **3** (20 s rule fires) | 20,400 / 5,700 / 2,255 | 3,975* / 472 / 219 | **6.67%** | 800 ms | 7,403 ms | 0.261 |

\* First finalization includes the one-off Parakeet model load (~2.4–3.4 s).

Observations:

- The hybrid splitter found **every** utterance boundary in the 4- and 6-utterance sessions (each 1.6–1.8 s gap became an endpoint), and every finalized segment came from Parakeet.
- `long-continuous-1` shows the 20 s cap working: the first segment was closed at **20.4 s** even without silence; the remaining 7.95 s was split again at a natural pause into 5.7 s + 2.26 s.
- Accuracy on long form matches the core corpus: 0.00% on session 1, 6.49% on session 2 and 6.67% on the continuous fixture (the same hardest proper nouns and joined seams; e.g. "Chandra Shekhar Solanki" → "Chandra Shiar Solonki").
- Per-segment Parakeet finalization after model load is **~0.4–0.7 s** for 5–13 s segments on this emulator (vs ~0.65 s for the 3.4 s first-load latency above).

## B. Performance (`ParakeetPerformanceTest`, opt-in with `-e runPerf true`)

### Offline whole-clip on `long-continuous-1` (28.36 s, one pass)

| Run | Latency | RTF |
|---|---:|---:|
| Cold (model load + inference) | 4,726 ms | 0.167 |
| Warm #1 | 2,315 ms | 0.082 |
| Warm #2 | 2,286 ms | 0.081 |
| Warm #3 | 2,278 ms | 0.080 |
| **Warm median** | **2,286 ms** | **0.081** |

WER 1.33% (two-word error "Harang" for "harangue"); output is full punctuated text. Process memory right after the offline pass: **PSS ≈ 1,424 MB**, native heap ≈ 1,734 MB.

### Hybrid on `long-session-1` (37.48 s, 4 segments), models kept loaded

Warm-up session (first Parakeet load included): wall 8,787 ms, segment finalize 3,376 / 681 / 677 / 655 ms.

| Measured run | Total wall | RTF | Segment finalize (ms) | WER |
|---|---:|---:|---|---:|
| #1 | 6,269 ms | 0.167 | 982 / 658 / 675 / 658 | 0.00% |
| #2 | 6,244 ms | 0.167 | 976 / 661 / 669 / 621 | 0.00% |
| #3 | 6,249 ms | 0.167 | 980 / 644 / 673 / 625 | 0.00% |
| **Median / range** | **6,249 ms** (6,244–6,269) | **0.167** | median **669 ms** (621–982) | **0.00%** |

- First partial appears at **1,200 ms** of audio; partials are shown while Parakeet finalizes the previous segment in the background.
- Finalize-only RTF ≈ **0.071** (median 669 ms for segments averaging ~9.4 s).
- Hybrid steady-state memory with both models loaded: **PSS ≈ 1,198 MB**, native heap ≈ 1,043 MB, stable across runs. After closing the engines, memory returns near baseline (PSS 251 MB, native 12 MB; baseline before loading anything: PSS 158 MB, native 5.6 MB).
- User-perceived delay to replace a partial with final text after you stop speaking ≈ endpoint wait (up to 1.4 s of silence) + finalize (≈0.6–1.0 s warm) ≈ **~2 s** on this emulator.

## Interpretation

- **Accuracy holds on long and multi-segment audio**: hybrid + Parakeet kept WER at 0–6.7% across 28–42 s sessions with 3–6 finalized segments and no boundary or duplication errors observed.
- **Throughput is comfortable**: warm RTF is 0.08 for whole-clip offline and 0.17 for the full hybrid pipeline (streaming + offline re-decoding) on the software-emulated x86_64 CPU; a modern arm64 phone is expected to be at least as fast, but only a physical-device run will confirm.
- **Cost is memory and first-use latency, not sustained CPU**: Parakeet v2 int8 holds ~1.0–1.4 GB of process memory when loaded (native heap dominates) and needs ~2.4–3.4 s for the first load. On an 8 GB+ phone this is acceptable, but it is the main argument for a lighter alternative on constrained devices.
- **Alternative to evaluate if memory/latency matters more than the last ~1 WER point**: Zipformer streaming + Moonshine Base EN int8. In the core benchmark it scored 5.59% hybrid WER (vs 4.32% for Parakeet), uses a ~274 MB model (vs ~632 MB) and warm finalization ~56–178 ms on short clips. A long-form/performance run with Moonshine can be produced by pointing the same tests at that model, if desired.

## Reproduce

```bash
# 1. Rebuild fixtures (core 21 clips + 3 long fixtures) and rebuild/install the APKs
bash scripts/fetch-testdata.sh
./gradlew assembleDebug assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

# 2. Long-form segmentation tests (regular suite, also run by connectedDebugAndroidTest)
adb logcat -c
adb shell am instrument -w -e class com.example.voiceinputlab.LongFormTranscriptionTest \
  com.example.voiceinputlab.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s VoiceInputLabPerf:I | grep 'PERF|'

# 3. Performance test (opt-in)
adb logcat -c
adb shell am instrument -w -e class \
  com.example.voiceinputlab.ParakeetPerformanceTest#parakeetLongFormPerformance \
  -e runPerf true \
  com.example.voiceinputlab.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s VoiceInputLabPerf:I | grep 'PERF|'
```
