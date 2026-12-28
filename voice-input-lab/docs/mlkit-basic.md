# ML Kit GenAI Speech Recognition — Basic mode comparison

Goal: run the same 21-clip core corpus through **ML Kit GenAI Speech Recognition in `MODE_BASIC` only** (`com.google.mlkit:genai-speech-recognition:1.0.0-beta1`) and compare WER/latency with the local sherpa-onnx pipelines in [benchmark-device.md](benchmark-device.md).

**Result (Samsung Galaxy S25, Android 17, arm64):** ML Kit Basic was `AVAILABLE` (no download needed) and transcribed all 21 clips. It is **much faster than the local hybrid pipeline** on short clips (mean 575 ms / RTF 0.101 vs Parakeet hybrid RTF 0.626 including model load) but **less accurate: 16.19% mean WER vs 4.91% for Parakeet v2 hybrid** on the same device and clips. On the x86_64 emulator Basic mode was `UNAVAILABLE` (see the end of this file).

## Harness

- `app/src/androidTest/java/com/example/voiceinputlab/MlKitBasicBenchmarkTest.kt` (opt-in, `-e runMlkit true`).
- Dependency `com.google.mlkit:genai-speech-recognition:1.0.0-beta1` is declared as `debugImplementation` so ML Kit's auto-init `ContentProvider` merges into the debug app manifest (with `androidTestImplementation` only, initialization failed with `MlKitContext has not been initialized` / NPE). **Release builds do not include ML Kit**; debug APK grows from 103.0 MB to 105.9 MB.
- Per clip: decode asset → peak-normalize to 0.9 → write 16 kHz mono PCM16 WAV to app cache (identical preprocessing to `BenchmarkRunner`) → `SpeechRecognizerOptions(locale = Locale.US, preferredMode = MODE_BASIC)` → `checkStatus()`; if `DOWNLOADABLE`, collect `download()`; if `AVAILABLE`, `AudioSource.fromFile(wav)` with `speechRecognizerRequest { audioSource = ... }`.
- Metrics: final text = `FinalTextResponse.text` values joined; elapsed wall time from starting `startRecognition` collection until `CompletedResponse`; WER via `Wer.wordErrorRate(reference, text)`; RTF = elapsed / audio duration. One unmeasured warm-up on `jfk.wav`, then all 21 core clips.

## Device run — Samsung Galaxy S25 (SM-S931B), Android 17 (API 37), Snapdragon 8 Elite, 12 GB RAM

```text
MLKIT|status|mode=BASIC|initial=3|available=3|downloadable=1|downloading=2|unavailable=0|androidSdk=37
MLKIT|warmup|clip=jfk.wav|elapsedMs=1392|finals=2|partials=10|error=-|text=Ask not.  What's your country can do for you?
MLKIT|result|done|clips=21|ok=21
```

- `checkStatus()` = **3 = `FeatureStatus.AVAILABLE`** (no model download needed). Device `com.google.android.tts` = `googletts.google-speech-apk_20261123.02_p0.1028560934` (versionCode 210704080); AICore is installed but Basic does not use it — the log shows `SodaSpeechRecognizer: Initialize Soda [locale: en-US], [applicationDomain: AMBIENT_ONESHOT], [aicore streaming: false]`. So Basic mode runs Google's SODA one-shot recognizer from Speech Services.
- Every clip returned final text with no errors (`ok=21`), 0–28 partial responses and 1–2 final responses per clip. Punctuation and casing are produced. A `FinalTextResponse` can contain multiple segments; they are simply concatenated in order.

### Accuracy vs the local pipelines on the same device and clips (mean WER over 21 clips)

| Engine / pipeline | Mean WER | jfk.wav | LibriSpeech | FLEURS | Note |
|---|---:|---:|---:|---:|---|
| Zipformer streaming only (partials) | 8.47% | 18.18% | 4.58% | 11.39% | raw partial tokens |
| Whisper Base.en hybrid | 9.12% | 0.00% | 7.00% | 12.16% | 153 MB model |
| Moonshine Base hybrid | 5.59% | 0.00% | 4.50% | 7.23% | 274 MB model |
| **Parakeet TDT 0.6B v2 hybrid** | **4.91%** | **0.00%** | **5.83%** | **4.49%** | 632 MB model |
| **ML Kit GenAI Speech Basic** | **16.19%** | **63.64%** | **7.09%** | **20.55%** | SODA one-shot |

### Latency (ML Kit Basic)

- Mean elapsed **575 ms per clip** (range 364–1,149 ms), mean RTF **0.101** (LibriSpeech 0.113, FLEURS 0.089, jfk 0.104). The 11 s `jfk.wav` took 1,149 ms. By comparison, local **warm** Parakeet finalization is ~0.4–0.9 s per segment and the whole Parakeet hybrid pipeline on `jfk.wav` is ~2.0 s including model load; ML Kit Basic is a single-pass recognizer with no separate partial model, so its partials come from the same SODA decode (10–28 partials per clip, ~0.4–1.1 s total).
- Not tested here: microphone/streaming mode, word timing, Advanced mode (Gemini Nano), long-form multi-utterance fixtures, memory usage of ML Kit.

### Where ML Kit Basic differs from the local models

- **Strengths:** clean punctuation/casing ("After early nightfall, the yellow lamps would light up here and there. The squalid quarter of the brothels?"), strong on most LibriSpeech clips (7 of 10 at 0.0% WER), low latency/RTF, no per-language model management for the user.
- **Weaknesses observed:** dropped phrases/segments on some clips — `jfk.wav` returned only "Ask not.  What's your country can do for you?" (63.64% WER; the first and last phrases are missing) and `fleurs-13230261475791184258` returned only "Police officers." (81.82% WER, 15 of 17 words missing). Proper nouns suffered ("Chandra shikar salonkey", "Beach cake" for Bishkek, "Angora pain" for angor pain), and number formatting counts against WER because normalization only lowercases/strips punctuation ("20th" vs "twentieth", "100%" vs "one-hundred percent", "19" vs "nineteen").
- Some of those differences are WER-normalization artifacts, but the dropped content on jfk and the FLEURS governor clip is real lost text. The cause is unknown (SODA one-shot behavior, 8–11 s files, or file-input mode); it would be worth retesting with microphone/streaming input on a device before drawing broad conclusions about Basic quality.

### Per-clip ML Kit Basic output

| Clip | WER | ms | RTF | ML Kit Basic text |
|---|---:|---:|---:|---|
| jfk.wav | 63.6% | 1,149 | 0.104 | Ask not.  What's your country can do for you? |
| librispeech-1089-134686-0001 | 12.5% | 397 | 0.121 | Stuff it into you. His belly canceled him. |
| librispeech-1089-134686-0002 | 0.0% | 498 | 0.075 | After early nightfall, the yellow lamps would light up here and there. The squalid quarter of the brothels? |
| librispeech-1089-134691-0000 | 0.0% | 364 | 0.175 | He could wait no longer. |
| librispeech-1089-134691-0001 | 0.0% | 652 | 0.120 | For a full hour, he had paced up and down waiting, But he could wait no longer. |
| librispeech-1188-133604-0006 | 0.0% | 387 | 0.161 | Then he comes to the beak of it. |
| librispeech-1188-133604-0010 | 0.0% | 531 | 0.087 | But in this vignette copied from Turner, you have the two principles brought out perfectly. |
| librispeech-121-121726-0001 | 12.5% | 648 | 0.109 | Harang.  The tiresome product of a tireless tongue. |
| librispeech-121-121726-0002 | 20.0% | 428 | 0.097 | Angora pain painful to hear? |
| librispeech-121-127105-0001 | 0.0% | 479 | 0.095 | Someone else told a story not particularly effective, which I saw he was not following. |
| librispeech-121-127105-0002 | 25.9% | 673 | 0.090 | Cried. One of the women he took no notice of her.  Instead of me, he saw what he spoke of. |
| fleurs-9055240296608129734 | 17.6% | 649 | 0.082 | Unfortunately, studying traffic flow is difficult because driver Behavior cannot be predicted with 100% certainty. |
| fleurs-621925716775998155 | 6.2% | 583 | 0.099 | 20th century research has shown that there are two pools of genetic variation hidden and expressed. |
| fleurs-10335587906469246566 | 12.5% | 610 | 0.088 | 20th century research has shown that there are two pools of genetic variation hidden in expressed. |
| fleurs-15618717836108767541 | 21.4% | 646 | 0.090 | Police superintendent Chandra shikar salonkey said that accused appeared in court with covered faces. |
| fleurs-2652155470394119415 | 6.2% | 584 | 0.087 | The term bug is used by entomologist in a formal sense for this group of insects. |
| fleurs-14585898865749103727 | 18.8% | 549 | 0.085 | The turnbug is used by entomologist in a formal sense for this group of insects. |
| fleurs-16355757648693617724 | 19.2% | 731 | 0.092 | Beach cake was described as sinking into a state of Anarchy by one Observer as gangs of people roam the street and plended stores of consumer goods. |
| fleurs-13230261475791184258 | 81.8% | 483 | 0.106 | Police officers. |
| fleurs-12164368102080603077 | 9.1% | 528 | 0.073 | The governor's office said 19 of the injured were police officers. |
| fleurs-10492135991603561867 | 12.5% | 511 | 0.091 | In some areas, boiling water for a minute is enough, and other several minutes are needed. |

## Emulator run — unavailable (kept for the record)

On the AVD `voicelab_api35` (API 35, x86_64, `google_apis` image) the same test logged `checkStatus() = 0` (`FeatureStatus.UNAVAILABLE`): the image ships `com.google.android.tts` `googletts.google-speech-apk_20240319.00_p0.617183227` (versionCode 210476567, March 2024), an old build without the on-device language pack, and no usable Play Store to update it. Community reports put the required Speech Services version around ≥ 210665810 and note emulator images generally lack the Google on-device speech service. Because the status is `UNAVAILABLE` (not `DOWNLOADABLE`), there was nothing to download; the test logs the status and is reported as skipped.

## Reproduce on a physical device

Requirements: Android 12+ device with Google services, updated **Speech Services by Google** and the `en-US` on-device language pack (on the Galaxy S25: `googletts.google-speech-apk_20261123.02_p0.1028560934`), debug APK + androidTest APK installed.

```bash
adb -s <SERIAL> install -r voice-input-lab/app/build/outputs/apk/debug/app-debug.apk
adb -s <SERIAL> install -r voice-input-lab/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s <SERIAL> logcat -c
adb -s <SERIAL> shell am instrument -w -e class \
  com.example.voiceinputlab.MlKitBasicBenchmarkTest#mlKitBasic_corpusBenchmark \
  -e runMlkit true \
  com.example.voiceinputlab.test/androidx.test.runner.AndroidJUnitRunner
adb -s <SERIAL> logcat -d | grep 'VoiceInputLabMlKit' | sed -E 's/^.*VoiceInputLabMlKit: //' | grep 'MLKIT|'
```

## Bottom line

On the Galaxy S25, ML Kit Basic does **not** beat the local Parakeet v2 hybrid on accuracy (16.19% vs 4.91% mean WER; and it loses whole phrases on 2 of 21 clips) and it only supports the traditional single-pass recognizer (no separate high-accuracy final pass, no end-of-utterance control). Its advantages are low latency and zero model management. The local Zipformer + Parakeet pipeline remains the best choice for accuracy; Moonshine remains the efficient local alternative; ML Kit Basic would be interesting only as an optional low-latency fallback, and a microphone-input test (rather than file input) would be needed to judge whether the dropped-phrase behavior is an artifact of `AudioSource.fromFile`.
