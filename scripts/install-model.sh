#!/usr/bin/env bash
# Copies the Gemma 3 1B model file to the phone. Install the app and open it once first.
# Usage: scripts/install-model.sh path/to/gemma3-1b-it-int4.litertlm [adb-serial]
set -euo pipefail
export MSYS_NO_PATHCONV=1
dir=/sdcard/Android/data/com.bynapse.app/files
adb=(adb); [[ -n "${2:-}" ]] && adb+=(-s "$2")
"${adb[@]}" shell mkdir -p "$dir"
"${adb[@]}" push "$1" "$dir/gemma3-1b-it-int4.litertlm"
