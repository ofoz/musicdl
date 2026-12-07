#!/usr/bin/env bash
set -euo pipefail

IOS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUTPUT_DIR="${SOUNDFLOW_IOS_OUTPUT_DIR:-/data/soundflow-ios/build}"

cd "$IOS_DIR"
xtool dev build --configuration release --ipa
python3 "$IOS_DIR/package_ipa.py" \
  "$IOS_DIR/xtool/SoundFlow.ipa" \
  "$OUTPUT_DIR/SoundFlow-unsigned.ipa"
