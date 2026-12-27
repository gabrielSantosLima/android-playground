#!/usr/bin/env bash
# Download the audio fixtures used by instrumented tests and benchmarks.
# Files land in voice-input-lab/testdata/ (gitignored) and are packaged into the
# androidTest APK by Gradle. Each file is verified against a pinned SHA-256.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/testdata"
mkdir -p "$DEST"

fetch() {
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

# whisper.cpp JFK sample: 11 s, 16 kHz mono PCM16, public domain.
fetch "jfk.wav" \
  "https://github.com/ggml-org/whisper.cpp/raw/master/samples/jfk.wav" \
  "59dfb9a4acb36fe2a2affc14bacbee2920ff435cb13cc314a08c13f66ba7860e"

cat > "$DEST/manifest.json" <<'EOF'
{
  "files": [
    {
      "name": "jfk.wav",
      "source": "https://github.com/ggml-org/whisper.cpp/raw/master/samples/jfk.wav",
      "license": "Public domain (JFK inaugural address excerpt shipped by whisper.cpp)",
      "sampleRate": 16000,
      "channels": 1,
      "durationSeconds": 11.0,
      "sha256": "59dfb9a4acb36fe2a2affc14bacbee2920ff435cb13cc314a08c13f66ba7860e",
      "reference": "And so my fellow Americans ask not what your country can do for you ask what you can do for your country."
    }
  ]
}
EOF

echo "testdata ready in $DEST"
