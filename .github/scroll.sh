#!/usr/bin/env bash
# scroll.sh <version of Android> <apk> <folder for pictures>
# Installs a finished app in an emulator, scrolls through it, opens a few widgets, and fails if the app closes.
# The other tests run on the code before it is shrunk for a release, so they cannot see what breaks after that.
set -euo pipefail
android=$1 apk=$2 pictures=$3
app=dev.tessera.app
image="system-images;android-$android;google_apis;x86_64"
tools=$ANDROID_HOME/cmdline-tools/latest/bin
export PATH=$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH
mkdir -p "$pictures"

[ -w /dev/kvm ] || sudo chmod 666 /dev/kvm
(yes || true) | "$tools/sdkmanager" --install "$image" emulator platform-tools > /dev/null
echo no | "$tools/avdmanager" create avd --force --name scroll --package "$image" --device pixel_6 > /dev/null
emulator -avd scroll -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -memory 4096 > "$pictures/emulator.txt" 2>&1 &
trap 'adb emu kill > /dev/null 2>&1 || true; wait' EXIT

timeout 300 adb wait-for-device
timeout 300 bash -c 'until [ "$(adb shell getprop sys.boot_completed 2> /dev/null | tr -d "\r")" = 1 ]; do sleep 2; done'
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
swipe() { for _ in $(seq "$3"); do adb shell input swipe 540 "$1" 540 "$2" 150; done; }
check() {
  sleep 2
  [ "$(process)" = "$started" ] || fail "The app closed while $1"
  adb shell dumpsys window | grep -E 'mCurrentFocus|mFocusedApp' | grep -q "$app" || fail "The app is not in front any more after $1"
  adb exec-out screencap -p > "$pictures/$android-$2.png"
}

adb logcat -c
adb shell am start -W -n "$app/.ui.MainActivity"
sleep 8
started=$(process)
[ -n "$started" ] || fail "The app closed right after it was opened"
check "it was opening" 1-opened
swipe 1800 600 3
check "scrolling slowly" 2-first-widgets
swipe 1900 400 40
check "scrolling down" 3-far-down
for y in 900 1300; do
  adb shell input tap 300 $y
  check "opening a widget" "4-widget-at-$y"
  adb shell input keyevent KEYCODE_BACK
  sleep 1
done
# Going back from the first screen leaves the app, which is no crash.
adb shell am start -W -n "$app/.ui.MainActivity" > /dev/null
swipe 500 1900 45
check "scrolling up" 5-back-up
if adb logcat -d -b crash | grep -q "$app"; then fail "The app crashed somewhere on the way"; fi
echo "Android $android: scrolled through the app without a crash"
