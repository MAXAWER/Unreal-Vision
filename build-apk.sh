#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
test -s app/build/outputs/apk/debug/app-debug.apk
printf '%s\n' "$PWD/app/build/outputs/apk/debug/app-debug.apk"
