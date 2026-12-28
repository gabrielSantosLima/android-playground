#!/usr/bin/env python3
"""Select a small English test corpus from the downloaded archives and write the manifest.

Inputs (under testdata/.cache, fetched by scripts/fetch-testdata.sh):
  - test-clean.tar.gz + .extracted (LibriSpeech test-clean, CC BY 4.0)
  - fleurs-test.tar.gz + .extracted, fleurs-test.tsv (FLEURS en_us, CC BY 4.0)

Outputs:
  - testdata/jfk.wav (already fetched by the shell script)
  - testdata/corpus/librispeech-<id>.wav  (up to LIBRI_CLIPS, default 10)
  - testdata/corpus/fleurs-<id>.wav        (up to FLEURS_CLIPS, default 10)
  - testdata/manifest.json                 (name, asset, reference, duration, sha256, source, license)
"""
from __future__ import annotations

import hashlib
import json
import os
import shutil
import struct
import subprocess
import sys
import wave
from array import array
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DEST = ROOT / "testdata"
CACHE = DEST / ".cache"
CORPUS_DIR = DEST / "corpus"
LONG_DIR = DEST / "long"
SAMPLE_RATE = 16_000
JFK_SHA256 = "59dfb9a4acb36fe2a2affc14bacbee2920ff435cb13cc314a08c13f66ba7860e"
JFK_SOURCE = "https://github.com/ggml-org/whisper.cpp/raw/master/samples/jfk.wav"
JFK_REFERENCE = (
    "And so my fellow Americans ask not what your country can do for you "
    "ask what you can do for your country."
)
MIN_SECONDS = 2.0
MAX_SECONDS = 8.0


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def wav_info(path: Path) -> tuple[int, float, int]:
    with wave.open(str(path), "rb") as handle:
        return handle.getframerate(), handle.getnframes() / float(handle.getframerate()), handle.getnchannels()


def flac_info(path: Path) -> tuple[int, float, int]:
    """Reads sample rate, duration and channels from a FLAC STREAMINFO block."""
    with path.open("rb") as handle:
        header = handle.read(42)
    if header[:4] != b"fLaC":
        raise ValueError(f"Not a FLAC file: {path}")
    body = header[8:42]  # STREAMINFO payload (34 bytes), first metadata block
    packed = int.from_bytes(body[10:18], "big")
    sample_rate = (packed >> 44) & 0xFFFFF
    channels = ((packed >> 41) & 0x7) + 1
    total_samples = packed & ((1 << 36) - 1)
    return sample_rate, total_samples / float(sample_rate), channels


def ffmpeg_to_wav(source: Path, target: Path) -> None:
    command = [
        os.environ.get("FFMPEG", "ffmpeg"),
        "-v", "error", "-y",
        "-i", str(source),
        "-ar", "16000", "-ac", "1", "-c:a", "pcm_s16le",
        str(target),
    ]
    result = subprocess.run(command, capture_output=True, text=True)
    if result.returncode != 0:
        raise RuntimeError(
            "ffmpeg is required to convert LibriSpeech FLAC clips to 16 kHz mono WAV. "
            f"Command failed: {' '.join(command)}\n{result.stderr}"
        )


def entry(name: str, asset: str, reference: str, duration: float, path: Path,
          source: str, license_: str, corpus: str, suite: str = "core") -> dict:
    return {
        "name": name,
        "asset": asset,
        "reference": reference,
        "durationSeconds": round(duration, 2),
        "sha256": sha256(path),
        "source": source,
        "license": license_,
        "corpus": corpus,
        "suite": suite,
    }


def read_mono_wav(path: Path) -> list[float]:
    """Reads a 16 kHz mono WAV (PCM16 or float32) into normalized float samples."""
    raw = path.read_bytes()
    if raw[:4] != b"RIFF" or raw[8:12] != b"WAVE":
        raise ValueError(f"Not a RIFF/WAVE file: {path}")
    offset = 12
    fmt = None
    audio = None
    while offset + 8 <= len(raw):
        chunk_id = raw[offset:offset + 4]
        size = struct.unpack("<I", raw[offset + 4:offset + 8])[0]
        body = offset + 8
        if chunk_id == b"fmt ":
            fmt = struct.unpack("<HHIIHH", raw[body:body + 16])
        elif chunk_id == b"data":
            audio = raw[body:body + min(size, len(raw) - body)]
            break
        offset = body + size + (size & 1)
    if fmt is None or audio is None:
        raise ValueError(f"Missing fmt/data chunk: {path}")
    tag, channels, rate, _byte_rate, _align, bits = fmt
    if channels != 1 or rate != SAMPLE_RATE:
        raise ValueError(f"Expected 16 kHz mono audio: {path} (channels={channels}, rate={rate})")
    if tag == 3 and bits == 32:
        count = len(audio) // 4
        return list(struct.unpack(f"<{count}f", audio[:count * 4]))
    if tag == 1 and bits == 16:
        count = len(audio) // 2
        return [value / 32768.0 for value in struct.unpack(f"<{count}h", audio[:count * 2])]
    raise ValueError(f"Unsupported WAV format tag={tag} bits={bits}: {path}")


def write_pcm16_wav(path: Path, samples: list[float]) -> None:
    pcm = array("h", (max(-32768, min(32767, int(round(sample * 32767.0)))) for sample in samples))
    if sys.byteorder != "little":
        pcm.byteswap()
    with wave.open(str(path), "wb") as handle:
        handle.setnchannels(1)
        handle.setsampwidth(2)
        handle.setframerate(SAMPLE_RATE)
        handle.writeframes(pcm.tobytes())


def normalize_peak(samples: list[float], target: float = 0.9) -> list[float]:
    peak = max((abs(sample) for sample in samples), default=0.0)
    if peak <= 1e-4 or peak >= target:
        return list(samples)
    gain = target / peak
    return [max(-1.0, min(1.0, sample * gain)) for sample in samples]


def trim_silence(samples: list[float], threshold: float = 0.01, pad_samples: int = 160) -> list[float]:
    first = next((i for i, sample in enumerate(samples) if abs(sample) > threshold), 0)
    last = next((i for i in range(len(samples) - 1, -1, -1) if abs(samples[i]) > threshold), len(samples) - 1)
    start = max(0, first - pad_samples)
    end = min(len(samples), last + 1 + pad_samples)
    return samples[start:end]


def make_long_fixture(name: str, parts: list[str], gap_seconds: float, trim: bool, note: str,
                      core_by_name: dict[str, dict]) -> dict:
    samples: list[float] = []
    references: list[str] = []
    gaps = int(SAMPLE_RATE * gap_seconds) if gap_seconds > 0 else 0
    for index, part_name in enumerate(parts):
        item = core_by_name.get(part_name)
        if item is None:
            raise ValueError(f"Long fixture {name} references missing core clip {part_name}")
        part = read_mono_wav(DEST / item["asset"])
        part = normalize_peak(part)
        if trim:
            part = trim_silence(part)
        if index > 0:
            samples.extend([0.0] * gaps)
        samples.extend(part)
        references.append(item["reference"].strip())
    target = LONG_DIR / f"{name}.wav"
    write_pcm16_wav(target, samples)
    _rate, duration, _channels = wav_info(target)
    return entry(
        name=name,
        asset=f"long/{name}.wav",
        reference=" ".join(references),
        duration=duration,
        path=target,
        source=f"Derived fixture ({note}): " + " + ".join(parts),
        license_="Same as source clips (public domain / CC BY 4.0)",
        corpus="long",
        suite="long",
    )


def build_long_fixtures(core_entries: list[dict]) -> list[dict]:
    """Long-form fixtures derived from core clips to exercise multi-segment and max-length paths."""
    LONG_DIR.mkdir(parents=True, exist_ok=True)
    for old in LONG_DIR.glob("*.wav"):
        old.unlink()
    core_by_name = {item["name"]: item for item in core_entries}
    specs = [
        (
            "long-session-1",
            [
                "jfk.wav",
                "librispeech-1089-134686-0002",
                "fleurs-10335587906469246566",
                "librispeech-121-127105-0002",
            ],
            1.8,
            False,
            "4 utterances separated by 1.8 s silence; expected 4 hybrid segments",
        ),
        (
            "long-session-2",
            [
                "librispeech-1089-134686-0001",
                "fleurs-15618717836108767541",
                "librispeech-121-121726-0001",
                "fleurs-621925716775998155",
                "fleurs-10492135991603561867",
                "librispeech-1188-133604-0010",
            ],
            1.6,
            False,
            "6 utterances separated by 1.6 s silence; expected 6 hybrid segments",
        ),
        (
            "long-continuous-1",
            [
                "librispeech-1089-134686-0002",
                "fleurs-621925716775998155",
                "fleurs-2652155470394119415",
                "librispeech-1089-134691-0001",
                "librispeech-121-121726-0001",
            ],
            0.02,
            True,
            "continuous speech without pauses > 1.4 s; exercises the 20 s max-segment endpoint",
        ),
    ]
    return [make_long_fixture(name, parts, gap, trim, note, core_by_name) for name, parts, gap, trim, note in specs]


def select_librispeech(limit: int) -> list[dict]:
    base = CACHE / "librispeech-extracted" / "LibriSpeech" / "test-clean"
    if not base.is_dir():
        print(f"ERROR: missing {base}", file=sys.stderr)
        return []
    entries: list[dict] = []
    # Layout: test-clean/<speaker>/<chapter>/<id>.wav + <speaker>-<chapter>.trans.txt
    speakers = sorted([p for p in base.iterdir() if p.is_dir()])
    per_chapter = 2
    for speaker in speakers:
        if len(entries) >= limit:
            break
        chapters = sorted([p for p in speaker.iterdir() if p.is_dir()])
        for chapter in chapters:
            if len(entries) >= limit:
                break
            chapter_entries: list[dict] = []
            for trans in sorted(chapter.glob("*.trans.txt")):
                for line in trans.read_text(encoding="utf-8").splitlines():
                    if len(chapter_entries) >= per_chapter or len(entries) + len(chapter_entries) >= limit:
                        break
                    parts = line.split(" ", 1)
                    if len(parts) != 2:
                        continue
                    clip_id, text = parts
                    source = chapter / f"{clip_id}.flac"
                    if not source.is_file():
                        wav_source = chapter / f"{clip_id}.wav"
                        if not wav_source.is_file():
                            continue
                        rate, duration, channels = wav_info(wav_source)
                        is_flac = False
                        source = wav_source
                    else:
                        rate, duration, channels = flac_info(source)
                        is_flac = True
                    if rate != 16000 or channels != 1 or not (MIN_SECONDS <= duration <= MAX_SECONDS):
                        continue
                    target = CORPUS_DIR / f"librispeech-{clip_id}.wav"
                    if is_flac:
                        # The app's WavCodec only decodes WAV; normalize the fixture to 16 kHz mono PCM16.
                        ffmpeg_to_wav(source, target)
                    else:
                        shutil.copyfile(source, target)
                    rate, duration, channels = wav_info(target)
                    chapter_entries.append(
                        entry(
                            name=f"librispeech-{clip_id}",
                            asset=f"corpus/{target.name}",
                            reference=text.strip().lower(),
                            duration=duration,
                            path=target,
                            source=f"LibriSpeech test-clean ({speaker.name}-{chapter.name}), https://www.openslr.org/12",
                            license_="CC BY 4.0",
                            corpus="librispeech",
                        )
                    )
            entries.extend(chapter_entries)
    return entries


def select_fleurs(limit: int) -> list[dict]:
    tsv = CACHE / "fleurs-test.tsv"
    audio_dir = CACHE / "fleurs-extracted" / "test"
    if not tsv.is_file() or not audio_dir.is_dir():
        print(f"ERROR: missing FLEURS inputs ({tsv}, {audio_dir})", file=sys.stderr)
        return []
    entries: list[dict] = []
    for line in tsv.read_text(encoding="utf-8").splitlines():
        if len(entries) >= limit:
            break
        cols = line.split("\t")
        if len(cols) < 6:
            continue
        filename, raw_transcription = cols[1], cols[2]
        # Column 0 is a speaker id shared by several utterances; the filename stem is unique.
        clip_id = Path(filename).stem
        try:
            num_samples = int(cols[5])
        except ValueError:
            continue
        duration = num_samples / 16000.0
        wav = audio_dir / filename
        if not wav.is_file() or not (MIN_SECONDS <= duration <= MAX_SECONDS):
            continue
        # FLEURS en_us clips are 16 kHz mono 32-bit float WAVs; Python's wave module cannot
        # read float format, so rely on the sample count from the TSV for duration.
        target = CORPUS_DIR / f"fleurs-{clip_id}.wav"
        shutil.copyfile(wav, target)
        entries.append(
            entry(
                name=f"fleurs-{clip_id}",
                asset=f"corpus/{target.name}",
                reference=raw_transcription.strip(),
                duration=duration,
                path=target,
                source="FLEURS en_us test (google/fleurs), https://huggingface.co/datasets/google/fleurs",
                license_="CC BY 4.0",
                corpus="fleurs",
            )
        )
    return entries


def main() -> int:
    CORPUS_DIR.mkdir(parents=True, exist_ok=True)
    for old in CORPUS_DIR.glob("*.wav"):
        old.unlink()

    libri_limit = int(os.environ.get("LIBRI_CLIPS", "10"))
    fleurs_limit = int(os.environ.get("FLEURS_CLIPS", "10"))

    jfk = DEST / "jfk.wav"
    if not jfk.is_file() or sha256(jfk) != JFK_SHA256:
        print("ERROR: jfk.wav missing or checksum mismatch; run scripts/fetch-testdata.sh", file=sys.stderr)
        return 1
    rate, duration, _ = wav_info(jfk)
    entries = [
        entry(
            name="jfk.wav",
            asset="jfk.wav",
            reference=JFK_REFERENCE,
            duration=duration,
            path=jfk,
            source=JFK_SOURCE,
            license_="Public domain (JFK inaugural address excerpt shipped by whisper.cpp)",
            corpus="jfk",
        )
    ]
    entries.extend(select_librispeech(libri_limit))
    entries.extend(select_fleurs(fleurs_limit))
    long_entries = build_long_fixtures(entries)
    all_entries = entries + long_entries

    manifest = {
        "description": "English test corpus for VoiceInputLab instrumented tests and in-app benchmark. 'core' clips are real utterances; 'long' clips are derived multi-utterance/continuous fixtures generated by scripts/build_testdata.py. Audio is gitignored.",
        "generatedBy": "scripts/fetch-testdata.sh + scripts/build_testdata.py",
        "files": all_entries,
    }
    (DEST / "manifest.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    counts: dict[str, int] = {}
    for item in all_entries:
        counts[item["corpus"]] = counts.get(item["corpus"], 0) + 1
    total_seconds = sum(float(item["durationSeconds"]) for item in all_entries)
    print(f"manifest: {len(all_entries)} clips ({counts}), {total_seconds:.1f} s total")
    for item in all_entries:
        marker = "*" if item["suite"] == "long" else " "
        print(f" {marker}{item['name']:<28} {item['durationSeconds']:5.2f} s  {item['reference'][:70]}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
