#!/usr/bin/env bash
set -euo pipefail
mkdir -p device-results
adb install -r device-apks/app/*.apk
adb install -r device-apks/tests/*.apk
offline_class=com.dbas.soundflow.ui.OfflineNetworkDeviceTest
car_class=com.dbas.soundflow.ui.CarDisplayDeviceTest
download_classes=com.dbas.soundflow.data.DownloadDeviceTest,com.dbas.soundflow.ui.DownloadDesignDeviceTest
fixture_base="https://raw.githubusercontent.com/$GITHUB_REPOSITORY/$GITHUB_SHA/android/app/src/androidTest/assets/downloads"
# 下载独立验收并及时归档，后续模拟器异常也能保留已完成的下载截图。
adb shell am instrument -w -r -e downloadFixtureBase "$fixture_base" -e class "$download_classes" com.dbas.soundflow.test/androidx.test.runner.AndroidJUnitRunner | tee device-results/download-instrumentation.txt
adb exec-out run-as com.dbas.soundflow tar -C files -cf - parity-screenshots > device-results/screenshots.tar
adb shell am instrument -w -r -e notClass "$offline_class,$car_class,$download_classes" com.dbas.soundflow.test/androidx.test.runner.AndroidJUnitRunner | tee device-results/instrumentation.txt
# 车机采用实际模拟器窗口，分别覆盖竖屏、横屏和不同系统逻辑密度。
trap 'adb shell wm size reset; adb shell wm density reset; adb shell svc wifi enable; adb shell svc data enable' EXIT
for profile in portrait-160 portrait-240 landscape-160; do
    if [[ "$profile" == landscape-* ]]; then adb shell wm size 1920x1440; else adb shell wm size 1440x1920; fi
    adb shell wm density "${profile##*-}"
    adb shell am instrument -w -r -e class "$car_class" com.dbas.soundflow.test/androidx.test.runner.AndroidJUnitRunner | tee "device-results/car-$profile-instrumentation.txt"
done
adb shell wm size reset
adb shell wm density reset
# 仅操作 CI 模拟器，断网测试单独执行，避免影响正常网络用例。
adb shell svc wifi disable
adb shell svc data disable
adb shell am instrument -w -r -e class "$offline_class" com.dbas.soundflow.test/androidx.test.runner.AndroidJUnitRunner | tee device-results/offline-instrumentation.txt
adb exec-out run-as com.dbas.soundflow tar -C files -cf - parity-screenshots > device-results/screenshots.tar || true
adb logcat -d -s AndroidRuntime:E > device-results/crashes.txt
python3 - <<'PY'
from pathlib import Path
reports = list(Path('device-results').glob('*instrumentation.txt'))
assert len(reports) == 6, reports
for path in reports:
    text = path.read_text()
    assert 'FAILURES' not in text and 'INSTRUMENTATION_FAILED' not in text and 'OK (' in text, text
PY
