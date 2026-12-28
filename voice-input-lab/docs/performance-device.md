# VoiceInputLab — Real-device long-form and performance results (Samsung Galaxy S25)

Same tests as [performance.md](performance.md) (emulator), now on a physical **Samsung Galaxy S25 (SM-S931B)**: Android 17 (API 37), Snapdragon 8 Elite (SM8750), arm64-v8a, 12 GB RAM, 8 cores visible, debug APK. Only the best-scoring combination was measured: **Zipformer streaming EN (int8) + NVIDIA Parakeet TDT 0.6B v2 (int8)**.

Fixtures: `long-session-1` (37.48 s, 4 utterances, 1.8 s gaps), `long-session-2` (42.02 s, 6 utterances, 1.6 s gaps), `long-continuous-1` (28.36 s continuous, 20 s max-segment rule). Audio is fed as fast as the pipeline accepts it (compute-only wall times). Hybrid endpoint: 1.4 s trailing silence / 20 s max.

## A. Long-form segmentation (`LongFormTranscriptionTest`)

| Fixture | Audio | Finalized segments | Segment audio (ms) | Parakeet finalize per segment (ms) | WER | First partial | Compute wall | RTF |
|---|---:|---:|---|---|---:|---:|---:|---:|
| `long-session-1` | 37.48 s | **4** (expected 4) | 12,700 / 8,300 / 8,600 / 7,880 | 3,221* / 414 / 439 / 397 | **0.00%** | 1,200 ms | 6,696 ms | 0.179 |
| `long-session-2` | 42.02 s | **6** (expected 6) | 5,000 / 8,300 / 8,300 / 7,400 / 6,400 / 6,615 | 264 / 421 / 400 / 373 / 322 / 336 | **6.49%** | 1,200 ms | 4,637 ms | 0.110 |
| `long-continuous-1` | 28.36 s | **3** (20 s rule) | 20,400 / 5,700 / 2,255 | 4,411* / 384 / 181 | **5.33%** | 800 ms | 7,066 ms | 0.249 |

\* First finalization in each test run includes the one-off Parakeet model load (~2.5–3.5 s on the phone).

- Same segmentation behaviour as the emulator: all utterance boundaries found (4 and 6 segments), the continuous clip is force-closed at 20.4 s and then split at a natural pause into 5.7 s + 2.26 s.
- Warm per-segment finalization is **~0.18–0.44 s** for 5–13 s segments (vs 0.43–0.68 s on the emulator). `long-continuous-1` scored slightly better than on the emulator (5.33% vs 6.67%).

## B. Performance (`ParakeetPerformanceTest`, opt-in `-e runPerf true`)

### Offline whole-clip on `long-continuous-1` (28.36 s, one pass)

| Run | Latency | RTF |
|---|---:|---:|
| Cold (model load + inference) | 5,187 ms | 0.183 |
| Warm #1 / #2 / #3 | 1,877 / 1,836 / 1,822 ms | 0.066 / 0.065 / 0.064 |
| **Warm median** | **1,836 ms** | **0.065** |

WER 1.33% (the same two-word error as on the emulator). PSS after the offline pass: **1,420 MB**, native heap ≈ 1,735 MB.

### Hybrid on `long-session-1` (37.48 s, 4 segments), models kept loaded

Warm-up (first Parakeet load): wall 8,742 ms; segment finalize 4,107 / 562 / 583 / 544 ms.

| Measured run | Total wall | RTF | Segment finalize (ms) | WER | Steady PSS |
|---|---:|---:|---|---:|---:|
| #1 | 5,431 ms | 0.145 | 860 / 550 / 582 / 551 | 0.00% | 1,209 MB |
| #2 | 5,392 ms | 0.144 | 847 / 556 / 567 / 549 | 0.00% | 1,209 MB |
| #3 | 5,513 ms | 0.147 | 850 / 557 / 560 / 539 | 0.00% | 1,209 MB |
| **Median / range** | **5,431 ms** (5,392–5,513) | **0.145** | median **560 ms** (539–860) | **0.00%** | native ≈ 1,045 MB |

- Finalize-only RTF ≈ **0.060**; first partial at 1,200 ms of audio; memory returns near baseline after closing the engines (PSS 252 MB, native 13.7 MB; baseline 168 MB / 7.1 MB).
- Perceived finalization delay after the user stops speaking ≈ endpoint wait (up to 1.4 s of silence) + 0.4–0.9 s warm Parakeet ≈ **~2 s** on the phone as well.

## Real device vs x86_64 emulator

| Metric (Zipformer + Parakeet v2) | Emulator (x86_64, software GPU) | Galaxy S25 (arm64) | Difference |
|---|---:|---:|---|
| Offline warm median, 28.4 s clip | 2,286 ms (RTF 0.081) | 1,836 ms (RTF 0.065) | phone ~20% faster |
| Hybrid warm median, 37.5 s / 4 segments | 6,249 ms (RTF 0.167) | 5,431 ms (RTF 0.145) | phone ~13% faster |
| Warm per-segment finalize (median) | 669 ms (621–982) | 560 ms (539–860) | phone ~16% faster |
| Finalize-only RTF (median) | 0.071 | 0.060 | phone ~15% faster |
| Corpus streaming RTF | 0.104 | 0.066 | phone ~1.6× faster |
| Corpus mean WER, Parakeet Hybrid | 4.32% | 4.91% | equivalent |
| Steady hybrid memory (PSS / native) | 1,198 / 1,043 MB | 1,209 / 1,045 MB | same |
| Offline pass peak (PSS / native) | 1,424 / 1,734 MB | 1,420 / 1,735 MB | same |

## Interpretation

- On a current flagship (Snapdragon 8 Elite, 12 GB RAM, Android 17) the local hybrid pipeline with Parakeet is **comfortable in throughput** (RTF 0.065 offline / 0.145 hybrid, ~0.2–0.4 s warm per-segment finalization after ~1.4 s endpoint silence) and **identical in accuracy** to the emulator (4.91% vs 4.32% mean WER on the 21-clip corpus; 0–6.5% on long-form).
- The dominant costs are **memory** (≈1.2 GB PSS steady with both models, ≈1.4 GB peak during a whole-clip offline pass; native heap ≈1.0–1.7 GB) and the **first-load latency** (~2.5–4 s for Parakeet). These are essentially architecture-independent: the phone is only modestly faster than the emulator for Parakeet int8 compute, and memory is the same.
- If memory or first-load latency matters on the target fleet, **Moonshine Base** (core WER 5.59% vs 4.91% for Parakeet on the same device; model 274 MB vs 632 MB) remains the natural efficient alternative; a dedicated Moonshine long-form/performance run can be produced with the same tests.

## Reproduce on a physical device

```bash
adb -s <SERIAL> install -r voice-input-lab/app/build/outputs/apk/debug/app-debug.apk
adb -s <SERIAL> install -r voice-input-lab/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

adb -s <SERIAL> logcat -c
adb -s <SERIAL> shell am instrument -w -e class com.example.voiceinputlab.LongFormTranscriptionTest \
  com.example.voiceinputlab.test/androidx.test.runner.AndroidJUnitRunner
adb -s <SERIAL> logcat -d -s VoiceInputLabPerf:I | grep 'PERF|'

adb -s <SERIAL> logcat -c
adb -s <SERIAL> shell am instrument -w -e class \
  com.example.voiceinputlab.ParakeetPerformanceTest#parakeetLongFormPerformance \
  -e runPerf true \
  com.example.voiceinputlab.test/androidx.test.runner.AndroidJUnitRunner
adb -s <SERIAL> logcat -d -s VoiceInputLabPerf:I | grep 'PERF|'
```
