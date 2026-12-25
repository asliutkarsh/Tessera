#!/usr/bin/env bash
# scroll.sh <version of Android> <apk> <folder for pictures>
# Installs a finished app in an emulator, scrolls through it, puts a widget on the home screen and taps on it. Fails if the app closes.
# The other tests run on the code before it is shrunk for a release, so they cannot see what breaks after that.
set -euo pipefail
android=$1 apk=$2 pictures=$3
app=dev.tessera.app
image="system-images;android-$android;google_apis;x86_64"
tools=$ANDROID_HOME/cmdline-tools/latest/bin
export PATH=$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH
# Without it, the two tools for emulators look in different folders on the machines of GitHub.
export ANDROID_AVD_HOME=$HOME/.android/avd
command -v convert > /dev/null || sudo apt-get install -y -qq imagemagick > /dev/null
mkdir -p "$pictures" "$ANDROID_AVD_HOME"

[ -w /dev/kvm ] || sudo chmod 666 /dev/kvm
(yes 2> /dev/null || true) | "$tools/sdkmanager" --install "$image" emulator platform-tools > /dev/null
echo no | "$tools/avdmanager" create avd --force --name scroll --package "$image" --device pixel_6 > /dev/null
# There is no graphics chip here. Of the ways to do without one, "swiftshader_indirect" crashes in many runs with Android 16.
emulator -avd scroll -no-window -no-audio -no-boot-anim -no-snapshot -gpu swangle_indirect -memory 4096 > "$pictures/emulator.txt" 2>&1 &
emulator=$!
finish() {
  local code=$? attempt=${ATTEMPT:-1}
  # That says nothing about the app: the emulator is a program that can crash, too. It takes a while to end when it does.
  if [ "$code" != 0 ]; then
    for _ in $(seq 20); do if ! kill -0 "$emulator" 2> /dev/null; then break; fi; sleep 1; done
  fi
  if [ "$code" != 0 ] && [ "$attempt" -lt 3 ] && ! kill -0 "$emulator" 2> /dev/null; then
    echo "::warning::The emulator with Android $android crashed, so this begins again"
    tail -30 "$pictures/emulator.txt"
    ATTEMPT=$((attempt + 1)) exec "$0" "$android" "$apk" "$pictures"
  fi
  adb emu kill > /dev/null 2>&1 || true
  wait
}
trap finish EXIT

SECONDS=0
until [ "$(adb shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ]; do
  if ! kill -0 "$emulator" 2> /dev/null || [ "$SECONDS" -gt 420 ]; then
    echo "::error::The emulator with Android $android did not start"
    tail -40 "$pictures/emulator.txt"
    kill "$emulator" 2> /dev/null || true
    exit 1
  fi
  sleep 2
done
echo "Android $android started within $SECONDS seconds"
# A slow emulator makes other apps stop answering, and their messages would cover this one.
adb shell settings put global hide_error_dialogs 1
adb install "$apk"

fail() {
  echo "::error::Android $android: $1"
  adb logcat -d -b crash
  # Why Android ended an app that did not crash, such as when it did not answer for too long.
  adb logcat -d -b events | grep -E 'am_(anr|kill|proc_died).*tessera' || true
  adb exec-out screencap -p > "$pictures/$android-failed.png" || true
  exit 1
}
# Reads to the end. "grep -q" stops at the first find, and the command before it would then count as failed.
has() { [ "$(grep -c "$1")" -gt 0 ]; }
process() { adb shell pidof "$app" | tr -d '\r' || true; }
# Where the first thing on the screen is that says this: in what belongs to Tessera, in what belongs to "others", or in "all".
# That is its middle, or so many percent of its width and height into it.
place() {
  # Without the old one, or that is read again when this fails.
  adb shell "rm -f /sdcard/screen.xml; uiautomator dump /sdcard/screen.xml" > /dev/null 2>&1 || true
  adb exec-out cat /sdcard/screen.xml 2> /dev/null | python3 -c '
import re, sys
import xml.etree.ElementTree as tree
try:
    screen = tree.fromstring(sys.stdin.read())
except tree.ParseError:
    sys.exit()
for node in screen.iter("node"):
    if sys.argv[2] != "all" and (node.get("package") == sys.argv[3]) == (sys.argv[2] == "others"):
        continue
    if any(re.search(sys.argv[1], node.get(key) or "", re.I) for key in ("text", "content-desc")):
        left, top, right, bottom = map(int, re.findall(r"-?[0-9]+", node.get("bounds")))
        print(left + (right - left) * int(sys.argv[4]) // 100, top + (bottom - top) * int(sys.argv[5]) // 100)
        break
' "$1" "${2:-app}" "$app" "${3:-50}" "${4:-50}"
}
press() {
  local at
  for _ in $(seq 12); do
    at=$(place "$@")
    # shellcheck disable=SC2086 # These are two numbers.
    if [ -n "$at" ]; then adb shell input tap $at; return; fi
    sleep 2
  done
  echo "What is on the screen:"
  adb exec-out cat /sdcard/screen.xml 2> /dev/null | grep -o '<node [^>]*' | sed -E 's/.* text="([^"]*)".* class="([^"]*)" package="([^"]*)" content-desc="([^"]*)".* bounds="([^"]*)".*/\3 \2 "\1" "\4" \5/' || true
  echo "What the phone knows of the widgets:"
  adb shell dumpsys appwidget | grep -A60 '^Widgets' || true
  fail "There is no \"$1\" on the screen"
}
# In the empty margin beside the widgets. When the emulator is slower than the swipe, the finger is only down at the start and up at the
# end, with nothing between. That is a tap, and elsewhere it would open a widget.
scroll() { for _ in $(seq "$3"); do adb shell input swipe 30 "$1" 30 "$2" 400; done; }
check() {
  if [ "$android" = 26 ]; then echo "KEYBOARD $2: $(adb shell dumpsys input_method | tr -d '\r' | grep -E -o 'mInputShown=[a-z]*|mCurMethodId=[^ ]*' | sort -u | tr '\n' ' ') $(adb shell ime list -s | tr '\r\n' '  ')"; fi
  sleep 2
  [ "$(process)" = "$started" ] || fail "The app closed while $1"
  adb shell dumpsys window | grep -E 'mCurrentFocus|mFocusedApp' | has "$app" || fail "The app is not in front any more after $1"
  adb exec-out screencap -p > "$pictures/$android-$2.png"
}


# Opens the app for the first time, several times over, and records what it is doing while the screen stays black.
black() { adb exec-out screencap -p > "$pictures/$1.png"; [ "$(convert "$pictures/$1.png" -gravity center -crop 60%x60%+0+0 -colorspace gray -format '%[fx:mean<0.03?1:0]' info:)" = 1 ]; }
for round in 1 2 3 4 5; do
  adb shell am start -W -n "$app/.ui.MainActivity" | grep -E 'State|TotalTime' | tr '\n' ' '
  start=$SECONDS
  seen=no
  for _ in $(seq 25); do
    if black "r$round"; then
      if [ "$seen" = no ] && [ $((SECONDS - start)) -gt 6 ]; then
        seen=yes
        adb root > /dev/null 2>&1; sleep 2; adb wait-for-device
        pid=$(process)
        echo "BLACK after $((SECONDS - start)) s, process $pid"
        adb shell "dumpsys window | grep -E 'mCurrentFocus|mFocusedApp|mFocusedWindow'" || true
        adb shell "dumpsys SurfaceFlinger | grep -i -A3 'tessera' | head -60" || true
        adb shell "top -H -b -n 1 -p $pid | head -25" || true
        adb shell "top -b -n 1 | head -16" || true
        adb shell "kill -3 $pid; sleep 4; ls -t /data/anr | head -1" || true
        adb shell 'cat /data/anr/$(ls -t /data/anr | head -1)' | grep -A45 '"main" prio\|"RenderThread"\|DefaultDispatcher-worker-1"\|"hwuiTask' | cut -c1-200 | head -150 || true
        adb shell "debuggerd -b $pid" | grep -A28 'RenderThread\|hwuiTask' | cut -c1-200 | head -90 || true
      fi
    else
      echo "ROUND $round: there after $((SECONDS - start)) s"
      break
    fi
    sleep 1
  done
  if [ "$seen" = yes ]; then adb logcat -d | grep -E "tessera|Tessera|ActivityTaskManager|WindowManager|HWUI|OpenGLRenderer|BLAST|gralloc|goldfish|EGL|Vulkan|vulkan" | cut -c1-230 | head -120; fi
  adb shell pm clear "$app" > /dev/null || true
  adb reboot; sleep 8
  SECONDS=0
  until [ "$(adb shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ]; do
    if [ "$SECONDS" -gt 200 ]; then echo "NOT BACK after a restart"; exit 0; fi
    sleep 1
  done
  adb shell settings put global hide_error_dialogs 1
done
