#!/usr/bin/env bash
# Run on a dedicated, empty ARM64 test device with USB debugging and no external displays.
# The caller selects day/night and font size on the device. No phone settings are changed.
set -euo pipefail
cd "$(dirname "$0")/.."
case "${1:-}" in
  day|night) theme="$1" ;;
  *) echo "Usage: tools/capture.sh day|night" >&2; exit 2 ;;
esac
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
result=$(adb shell am instrument -w com.unrealvision.test/com.unrealvision.preview.ScreenCapture)
printf '%s\n' "$result"
grep -Fq 'capture=complete' <<<"$result"
mkdir -p "captures/$theme"
for name in Main Settings MultiDisplay AccessSetup Controller; do
  adb exec-out run-as com.unrealvision cat "files/ui-check/$name.png" > "captures/$theme/$name.png"
  test -s "captures/$theme/$name.png"
done
