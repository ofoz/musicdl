#!/usr/bin/env bash
set -euo pipefail
mkdir -p device-results
adb install -r device-apks/app/*.apk
adb install -r device-apks/tests/*.apk
adb shell am instrument -w -r com.dbas.soundflow.test/androidx.test.runner.AndroidJUnitRunner | tee device-results/instrumentation.txt
adb exec-out run-as com.dbas.soundflow tar -C files -cf - parity-screenshots > device-results/screenshots.tar || true
adb logcat -d -s AndroidRuntime:E > device-results/crashes.txt
python3 - <<'PY'
from pathlib import Path
text = Path('device-results/instrumentation.txt').read_text()
assert 'FAILURES' not in text and 'INSTRUMENTATION_FAILED' not in text and 'OK (' in text, text
PY
