#!/usr/bin/env bash
# Launch the dedicated test AVD.
# Usage:
#   scripts/start-emulator.sh            # opens the emulator window
#   HEADLESS=1 scripts/start-emulator.sh # no window (useful for automation)
set -euo pipefail

AVD="${1:-voicelab_api35}"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$LOCALAPPDATA/Android/Sdk}}"
EMULATOR="$SDK/emulator/emulator.exe"
[ -x "$EMULATOR" ] || EMULATOR="$SDK/emulator/emulator"

ARGS=(-avd "$AVD" -no-snapshot -no-boot-anim -gpu auto)
if [ "${HEADLESS:-0}" = "1" ]; then
  ARGS+=(-no-window -no-audio -gpu swiftshader_indirect)
fi

exec "$EMULATOR" "${ARGS[@]}"
