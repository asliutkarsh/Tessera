#!/usr/bin/env bash
# open.sh <version of Android> <apk> <folder for pictures> <what to open>
# Opens an app on many new phones, right after they have started, and records what goes on when the screen stays black.
set -uo pipefail
android=$1 apk=$2 pictures=$3 what=$4
app=dev.tessera.app start=dev.tessera.app/.ui.MainActivity
if [ "$what" = settings ]; then app=com.android.settings start=com.android.settings/.Settings; fi
image="system-images;android-$android;google_apis;x86_64"
tools=$ANDROID_HOME/cmdline-tools/latest/bin
export PATH=$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH
export ANDROID_AVD_HOME=$HOME/.android/avd
command -v convert > /dev/null || sudo apt-get install -y -qq imagemagick > /dev/null
mkdir -p "$pictures" "$ANDROID_AVD_HOME"
[ -w /dev/kvm ] || sudo chmod 666 /dev/kvm
(yes 2> /dev/null || true) | "$tools/sdkmanager" --install "$image" emulator platform-tools > /dev/null
echo no | "$tools/avdmanager" create avd --force --name scroll --package "$image" --device pixel_6 > /dev/null
black() { adb exec-out screencap -p > "$pictures/$1.png"; [ "$(convert "$pictures/$1.png" -gravity center -crop 60%x60%+0+0 -colorspace gray -format '%[fx:mean<0.03?1:0]' info: 2> /dev/null)" = 1 ]; }
begin=$(date +%s)
for round in $(seq 14); do
  if [ $(($(date +%s) - begin)) -gt 1080 ]; then break; fi
  emulator -avd scroll -wipe-data -no-window -no-audio -no-boot-anim -no-snapshot -gpu swangle_indirect -memory 4096 > "$pictures/emulator.txt" 2>&1 &
  emulator=$!
  SECONDS=0
  until [ "$(adb shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ] || [ "$SECONDS" -gt 200 ]; do sleep 1; done
  booted=$SECONDS
  adb shell settings put global hide_error_dialogs 1
  if [ "$what" != settings ]; then adb install "$apk" > /dev/null 2>&1; fi
  line=$(adb shell am start -W -n "$start" | grep -E 'State|TotalTime' | tr '\r\n' '  ')
  from=$SECONDS caught=no result="BLACK until the end"
  sleep 3
  while [ $((SECONDS - from)) -lt 70 ]; do
    if ! black "r$round"; then result="there after $((SECONDS - from)) s"; break; fi
    if [ "$caught" = no ] && [ $((SECONDS - from)) -gt 9 ]; then
      caught=yes
      pid=$(adb shell pidof "$app" | tr -d '\r')
      echo "CAUGHT in round $round, process $pid"
      adb shell "dumpsys window | grep -E 'mCurrentFocus|mFocusedApp|mFocusedWindow|mObscuring|mTopFullscreen'"
      adb shell "dumpsys window windows" | grep -A45 "Window{.*$app" | cut -c1-220 | head -70
      adb shell "dumpsys activity activities | grep -E 'Hist|state=|mVisible|reportedDrawn|visible=|firstWindowDrawn' | head -20"
      adb shell "top -b -n 1 | head -16"
      adb logcat -d | grep -E "$app|ActivityTaskManager|WindowManager|TransitionController|HWUI|BLAST|Choreographer|ANR|SurfaceFlinger|gralloc|EGL|AndroidRuntime" | grep -v PackageManager | cut -c1-260 | tail -110
      adb root > /dev/null 2>&1; sleep 3; timeout 20 adb wait-for-device
      adb shell "kill -3 $pid; sleep 4"
      adb shell 'cat /data/anr/$(ls -t /data/anr | head -1)' | grep -A32 '"main" prio\|"RenderThread"' | cut -c1-200 | head -90
      adb shell "debuggerd -b $pid" | grep -A24 'RenderThread' | cut -c1-200 | head -40
    fi
    sleep 2
  done
  echo "ROUND $round $what: started within $booted s, $line, $result"
  if [ "$caught" = no ]; then rm -f "$pictures/r$round.png"; fi
  adb emu kill > /dev/null 2>&1
  for _ in $(seq 15); do if ! kill -0 "$emulator" 2> /dev/null; then break; fi; sleep 1; done
  kill -9 "$emulator" 2> /dev/null
  wait "$emulator" 2> /dev/null
done
exit 0
