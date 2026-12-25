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
mkdir -p "$pictures" "$ANDROID_AVD_HOME"

[ -w /dev/kvm ] || sudo chmod 666 /dev/kvm
(yes 2> /dev/null || true) | "$tools/sdkmanager" --install "$image" emulator platform-tools > /dev/null
echo no | "$tools/avdmanager" create avd --force --name scroll --package "$image" --device pixel_6 > /dev/null
emulator -avd scroll -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -memory 4096 > "$pictures/emulator.txt" 2>&1 &
emulator=$!
trap 'adb emu kill > /dev/null 2>&1 || true; wait' EXIT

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
  adb exec-out screencap -p > "$pictures/$android-failed.png" || true
  exit 1
}
process() { adb shell pidof "$app" | tr -d '\r' || true; }
# The middle of the first thing on the screen that says this.
place() {
  adb shell uiautomator dump /sdcard/screen.xml > /dev/null 2>&1 || true
  adb exec-out cat /sdcard/screen.xml 2> /dev/null | python3 -c '
import re, sys
import xml.etree.ElementTree as tree
try:
    screen = tree.fromstring(sys.stdin.read())
except tree.ParseError:
    sys.exit()
for node in screen.iter("node"):
    if any(re.search(sys.argv[1], node.get(key) or "", re.I) for key in ("text", "content-desc")):
        left, top, right, bottom = map(int, re.findall(r"-?[0-9]+", node.get("bounds")))
        print((left + right) // 2, (top + bottom) // 2)
        break
' "$1"
}
press() {
  local at
  for _ in $(seq 12); do
    at=$(place "$1")
    # shellcheck disable=SC2086 # These are two numbers.
    if [ -n "$at" ]; then adb shell input tap $at; return; fi
    sleep 2
  done
  fail "There is no \"$1\" on the screen"
}
swipe() { for _ in $(seq "$3"); do adb shell input swipe 540 "$1" 540 "$2" 150; done; }
check() {
  sleep 2
  [ "$(process)" = "$started" ] || fail "The app closed while $1"
  adb shell dumpsys window | grep -E 'mCurrentFocus|mFocusedApp' | grep -q "$app" || fail "The app is not in front any more after $1"
  adb exec-out screencap -p > "$pictures/$android-$2.png"
}


look() {
  sleep 2
  for how in "" --compressed; do
    adb shell rm -f /sdcard/screen.xml
    adb shell uiautomator dump $how /sdcard/screen.xml > /dev/null 2>&1 || true
    echo "PROBE $1 [${how:-all}]: $(adb exec-out cat /sdcard/screen.xml 2> /dev/null | grep -o '<node' | wc -l) nodes"
  done
  adb shell dumpsys activity top | tr -d '\r' | grep -A60 'View Hierarchy' | grep -v '^ *$' | head -45 | sed "s/^/PROBE-VIEWS $1: /" | cut -c1-190
}
open() { adb shell am start -W -n "$app/.ui.MainActivity" > /dev/null; sleep 6; }
open; look fresh
swipe 1800 600 2; look scrolled
adb shell input tap 300 900; sleep 5; look widget
adb shell input keyevent KEYCODE_BACK; look back
swipe 1900 400 15; look far
swipe 500 1900 20; look top
adb shell input tap 300 600; sleep 3; look keyboard
adb shell input keyevent KEYCODE_BACK; look keyboard-closed
adb shell am force-stop "$app"; open; look fresh-again
adb shell input tap 300 600; sleep 3; look only-keyboard
adb exec-out screencap -p > "$pictures/$android-6-end.png"
