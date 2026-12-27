#!/usr/bin/env bash
# Download the English audio corpus used by instrumented tests and the in-app benchmark,
# then build testdata/manifest.json with testdata/corpus/*.wav subsets.
#
# Everything lands in voice-input-lab/testdata/ (gitignored):
#   jfk.wav                     11 s, 16 kHz mono PCM16, public domain (whisper.cpp)
#   corpus/librispeech-*.wav    up to LIBRI_CLIPS (default 10) clips from LibriSpeech test-clean, CC BY 4.0
#   corpus/fleurs-*.wav         up to FLEURS_CLIPS (default 10) clips from FLEURS en_us test, CC BY 4.0
#   manifest.json               name, asset, reference, duration, sha256, source, license
#   .cache/                     downloaded archives and extracted trees (safe to delete; speeds up re-runs)
#
# Requires: bash, curl, tar, sha256sum and python3 (override with PYTHON=...).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/testdata"
CACHE="$DEST/.cache"
PYTHON="${PYTHON:-python}"
mkdir -p "$DEST" "$CACHE"

JFK_SHA="59dfb9a4acb36fe2a2affc14bacbee2920ff435cb13cc314a08c13f66ba7860e"
LIBRI_SHA="39fde525e59672dc6d1551919b1478f724438a95aa55f874b576be21967e6c23"
FLEURS_TSV_SHA="74c046239374deeb60fa63f258f907388093a32bcaa3140965f70ef05c79f7ca"
FLEURS_TAR_SHA="d9c2e37b41aacd41bc283554a0a82b5476b36887049774ecb2819dcaaa55a356"

LIBRI_URL="https://www.openslr.org/resources/12/test-clean.tar.gz"
FLEURS_TSV_URL="https://huggingface.co/datasets/google/fleurs/resolve/main/data/en_us/test.tsv"
FLEURS_TAR_URL="https://huggingface.co/datasets/google/fleurs/resolve/main/data/en_us/audio/test.tar.gz"

fetch() {
  local name="$1" url="$2" sha="$3"
  local out="$CACHE/$name"
  if [ -f "$out" ] && echo "$sha  $out" | sha256sum -c --status - 2>/dev/null; then
    echo "ok       $name (cached)"
    return
  fi
  echo "download $name"
  curl -fL --retry 3 -o "$out.part" "$url"
  echo "$sha  $out.part" | sha256sum -c --status - || { echo "checksum mismatch: $name" >&2; rm -f "$out.part"; exit 1; }
  mv "$out.part" "$out"
  echo "ok       $name"
}

fetch_flat() {
  local name="$1" url="$2" sha="$3"
  local out="$DEST/$name"
  if [ -f "$out" ] && echo "$sha  $out" | sha256sum -c --status - 2>/dev/null; then
    echo "ok       $name (cached)"
    return
  fi
  echo "download $name"
  curl -fL --retry 3 -o "$out.part" "$url"
  echo "$sha  $out.part" | sha256sum -c --status - || { echo "checksum mismatch: $name" >&2; rm -f "$out.part"; exit 1; }
  mv "$out.part" "$out"
  echo "ok       $name"
}

fetch_flat "jfk.wav" \
  "https://github.com/ggml-org/whisper.cpp/raw/master/samples/jfk.wav" \
  "$JFK_SHA"

fetch "test-clean.tar.gz" "$LIBRI_URL" "$LIBRI_SHA"
if [ ! -d "$CACHE/librispeech-extracted/LibriSpeech/test-clean" ]; then
  echo "extract  LibriSpeech test-clean"
  rm -rf "$CACHE/librispeech-extracted"
  mkdir -p "$CACHE/librispeech-extracted"
  tar -xzf "$CACHE/test-clean.tar.gz" -C "$CACHE/librispeech-extracted"
fi

fetch "fleurs-test.tsv" "$FLEURS_TSV_URL" "$FLEURS_TSV_SHA"
fetch "fleurs-test.tar.gz" "$FLEURS_TAR_URL" "$FLEURS_TAR_SHA"
if [ ! -d "$CACHE/fleurs-extracted/test" ]; then
  echo "extract  FLEURS en_us test"
  rm -rf "$CACHE/fleurs-extracted"
  mkdir -p "$CACHE/fleurs-extracted"
  tar -xzf "$CACHE/fleurs-test.tar.gz" -C "$CACHE/fleurs-extracted"
fi

"$PYTHON" "$ROOT/scripts/build_testdata.py"
echo "testdata ready in $DEST (manifest: $DEST/manifest.json)"
