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
for k in 1 2 3; do
  echo "=== repeat $k"; adb logcat -c
  adb shell am instrument -w -e class $CLASS $RUNNER | tr -d '\r' > result.txt; head -c 2500 result.txt
  grep -q "^OK (1 test)" result.txt || { echo "--- crash buffer"; adb logcat -d -b crash | tail -60; adb logcat -d | grep -E "AndroidRuntime|libc  |DEBUG|ActivityManager.*libretorrent|WatchFileTest" | tail -60; }
done
echo "=== real VLC"
adb install -r -g vlc.apk
adb shell "run-as $APP sh -c 'mkdir -p files && cat > files/movie.mp4'" < movie.mp4
adb logcat -c
adb shell am instrument -w -e class $CLASS -e media /data/data/$APP/files/movie.mp4 -e rate 1000000 -e playSeconds 90 $RUNNER > result2.txt &
for i in $(seq 40); do
  sleep 3
  echo "[$((i*3))s] $(adb shell dumpsys activity activities | grep -m1 -i 'ResumedActivity' | tr -d '\r' | cut -c1-140)"
  adb shell dumpsys media_session | tr -d '\r' | awk '/package=org.videolan/{f=1} f&&/state=PlaybackState|description=/{print substr($0,1,110)} /package=/&&!/videolan/{f=0}' | head -3
  if [ $i -ge 3 ] && [ $i -le 9 ]; then
    adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1 && adb pull /sdcard/u.xml u.xml >/dev/null 2>&1 && python3 -c "
import re
x=open('u.xml').read(); print('UI texts:',[t for t in re.findall(r' text=\"([^\"]+)\"',x)][:15])
for m in re.finditer(r'<node [^>]*>',x):
    n=m.group(0)
    if re.search(r'text=\"(?i:got it|ok|next|skip|close|dismiss)[^\"]*\"',n):
        a=list(map(int,re.findall(r'\d+',re.search(r'bounds=\"([^\"]+)\"',n).group(1)))); open('tap','w').write(f'{(a[0]+a[2])//2} {(a[1]+a[3])//2}'); break
" ; [ -f tap ] && { echo "TAP $(cat tap)"; adb shell input tap $(cat tap); rm tap; }
  fi
  if [ $i = 14 ] || [ $i = 19 ]; then
    echo "SWIPE to seek"; [ $i = 14 ] && adb shell input swipe 60 200 300 200 400 || adb shell input swipe 260 200 160 200 400
  fi
  if [ $i -ge 13 ]; then
    adb shell input tap 160 200; adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml u.xml >/dev/null 2>&1; python3 -c "
import re
x=open('u.xml').read(); print('PLAYER:',[t for t in re.findall(r'(?:text|content-desc)=\"([^\"]+)\"',x) if re.search(r'[0-9]:[0-9]|movie',t)][:8])" || true
  fi
  if [ $i = 12 ]; then adb exec-out screencap -p > s.png; python3 -c "
import subprocess
subprocess.run(['ffmpeg','-v','error','-y','-i','s.png','-vf','scale=90:-2','-f','rawvideo','-pix_fmt','gray','s.raw'])
d=open('s.raw','rb').read(); w=90
for r in range(0,len(d)//w,2): print(''.join(' .:-=+*#%@'[b*9//255] for b in d[r*w:r*w+w]))
"; fi
  jobs -r | grep -q instrument || break
done
wait || true
cat result2.txt
adb logcat -d -s WatchFileTest:I | grep -E "progress|DUMP Nano" | cut -c1-420 | tail -70
