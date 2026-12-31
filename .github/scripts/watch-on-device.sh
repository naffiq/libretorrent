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

adb shell am instrument -w -e class $CLASS $RUNNER | tee result.txt
adb logcat -d -s WatchFileTest:I TorrentStreamServer:V
grep -q "^OK (1 test)" result.txt
