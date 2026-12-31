#!/usr/bin/env bash
# Runs WatchFileTest on the connected device
set -euo pipefail

APP=org.proninyaroslav.libretorrent.debug
RUNNER=$APP.test/androidx.test.runner.AndroidJUnitRunner
CLASS=org.proninyaroslav.libretorrent.ui.detailtorrent.WatchFileTest

adb install -r -g app/build/outputs/apk/base/debug/*x86_64*.apk
adb install -r app/build/outputs/apk/androidTest/base/debug/*.apk
# Otherwise the app asks for it on the first start
adb shell appops set --uid $APP MANAGE_EXTERNAL_STORAGE allow
adb logcat -c

set +e +o pipefail
for k in 1 2 3 4 5 6 7 8; do
  echo "=== repeat $k"
  (adb shell am instrument -w -e class $CLASS $RUNNER ; echo "adb=$?") | tr -d '\r' > result.txt; head -c 2500 result.txt
  grep -q "^OK (1 test)" result.txt || { echo "--- crash buffer"; adb logcat -d -b crash | tail -60; adb logcat -d | grep -E "AndroidRuntime|libc  |DEBUG|ActivityManager.*libretorrent|WatchFileTest" | tail -60; }
done
