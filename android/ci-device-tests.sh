#!/usr/bin/env bash
set -euo pipefail
mkdir -p device-results
adb install -r device-apks/app/*.apk
adb install -r device-apks/tests/*.apk
offline_class=com.dbas.soundflow.ui.OfflineNetworkDeviceTest
adb shell am instrument -w -r -e notClass "$offline_class" com.dbas.soundflow.test/androidx.test.runner.AndroidJUnitRunner | tee device-results/instrumentation.txt
# 仅操作 CI 模拟器，断网测试单独执行，避免影响正常网络用例。
trap 'adb shell svc wifi enable; adb shell svc data enable' EXIT
adb shell svc wifi disable
adb shell svc data disable
adb shell am instrument -w -r -e class "$offline_class" com.dbas.soundflow.test/androidx.test.runner.AndroidJUnitRunner | tee device-results/offline-instrumentation.txt
adb exec-out run-as com.dbas.soundflow tar -C files -cf - parity-screenshots > device-results/screenshots.tar || true
adb logcat -d -s AndroidRuntime:E > device-results/crashes.txt
python3 - <<'PY'
from pathlib import Path
for name in ('instrumentation.txt', 'offline-instrumentation.txt'):
    text = Path('device-results', name).read_text()
    assert 'FAILURES' not in text and 'INSTRUMENTATION_FAILED' not in text and 'OK (' in text, text
PY
