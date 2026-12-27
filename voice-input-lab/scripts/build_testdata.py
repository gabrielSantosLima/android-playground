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
import subprocess
import sys
import wave
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DEST = ROOT / "testdata"
CACHE = DEST / ".cache"
CORPUS_DIR = DEST / "corpus"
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
          source: str, license_: str, corpus: str) -> dict:
    return {
        "name": name,
        "asset": asset,
        "reference": reference,
        "durationSeconds": round(duration, 2),
        "sha256": sha256(path),
        "source": source,
        "license": license_,
        "corpus": corpus,
    }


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

    manifest = {
        "description": "English test corpus for VoiceInputLab instrumented tests and in-app benchmark. Generated by scripts/build_testdata.py; audio is gitignored.",
        "generatedBy": "scripts/fetch-testdata.sh + scripts/build_testdata.py",
        "files": entries,
    }
    (DEST / "manifest.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    counts: dict[str, int] = {}
    for item in entries:
        counts[item["corpus"]] = counts.get(item["corpus"], 0) + 1
    total_seconds = sum(float(item["durationSeconds"]) for item in entries)
    print(f"manifest: {len(entries)} clips ({counts}), {total_seconds:.1f} s total")
    for item in entries:
        print(f"  {item['name']:<26} {item['durationSeconds']:5.2f} s  {item['reference'][:70]}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
