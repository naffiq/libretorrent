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
adb logcat -d -s WatchFileTest:I TorrentStreamServer:V TorrentEngine:V TorrentSessionImpl:V TorrentDownload:V | tail -80
grep -q "^OK (1 test)" result.txt || true

echo "=== real VLC"
adb install -r -g vlc.apk
adb shell "run-as $APP sh -c 'mkdir -p files && cat > files/movie.mp4'" < movie.mp4
adb logcat -c
adb shell am instrument -w -e class $CLASS -e media /data/data/$APP/files/movie.mp4 -e rate 1000000 -e playSeconds 75 $RUNNER > result2.txt &
for i in $(seq 40); do
  sleep 3
  echo "[$((i*3))s] $(adb shell dumpsys activity activities | grep -m1 -i 'ResumedActivity' | tr -d '\r' | cut -c1-140)"
  adb shell dumpsys media_session | tr -d '\r' | grep -iE "org.videolan|state=PlaybackState|description=" | head -4
  if [ $i = 13 ]; then
    U=$(adb logcat -d -s WatchFileTest:I | grep -oE 'http://127[^ ]+' | tail -1 | tr -d '\r'); echo "SEEK to 110 s: $U"
    adb shell "am start -a android.intent.action.VIEW -t 'video/*' -d '$U' --el position 110000 --ez from_start false -p org.videolan.vlc" || true
  fi
  if [ $i = 8 ]; then adb exec-out screencap -p > s.png; python3 -c "
import subprocess
subprocess.run(['ffmpeg','-v','error','-y','-i','s.png','-vf','scale=54:-2','-f','rawvideo','-pix_fmt','gray','s.raw'])
d=open('s.raw','rb').read(); w=54
for r in range(0,len(d)//w,2): print(''.join(' .:-=+*#%@'[b*9//255] for b in d[r*w:r*w+w]))
"; fi
  jobs -r | grep -q instrument || break
done
wait || true
cat result2.txt
adb logcat -d -s WatchFileTest:I | tail -45
