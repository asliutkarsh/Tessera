#!/usr/bin/env bash
# add.sh <version of Android> <apk> <folder for pictures> <which way to start with>
# Adds a widget to the home screen of many new phones, and records what is there when Android cannot say what is in the widget.
set -uo pipefail
android=$1 apk=$2 pictures=$3 first=$4
app=dev.tessera.app launcher=com.google.android.apps.nexuslauncher
image="system-images;android-$android;google_apis;x86_64"
tools=$ANDROID_HOME/cmdline-tools/latest/bin
export PATH=$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH
export ANDROID_AVD_HOME=$HOME/.android/avd
mkdir -p "$pictures" "$ANDROID_AVD_HOME"
[ -w /dev/kvm ] || sudo chmod 666 /dev/kvm
(yes 2> /dev/null || true) | "$tools/sdkmanager" --install "$image" emulator platform-tools > /dev/null
echo no | "$tools/avdmanager" create avd --force --name scroll --package "$image" --device pixel_6 > /dev/null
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
picture() { adb exec-out screencap -p > "$pictures/$1.png"; }
count() { adb shell dumpsys activity "$launcher" | grep -c 'LauncherAppWidgetHostView{'; }
known() { adb shell dumpsys appwidget | grep -c 'provider=.*dev.tessera.app'; }
begin=$(date +%s)
for round in $(seq 12); do
  if [ $(($(date +%s) - begin)) -gt 800 ]; then break; fi
  emulator -avd scroll -wipe-data -no-window -no-audio -no-boot-anim -no-snapshot -gpu swangle_indirect -memory 4096 > "$pictures/emulator.txt" 2>&1 &
  emulator=$!
  SECONDS=0
  until [ "$(adb shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ] || [ "$SECONDS" -gt 200 ]; do sleep 1; done
  adb shell settings put global hide_error_dialogs 1
  adb install "$apk" > /dev/null 2>&1
  mode=$first
  for time in 1 2 3; do
    before=$(adb shell pidof "$launcher" | tr -d "\r")
    adb shell am start -W -S -n "$app/.ui.MainActivity" --es trial "$mode" > /dev/null
    sleep 12
    how=read; at=
    for _ in 1 2 3 4; do at=$(place '^add( to home screen)?$' others); if [ -n "$at" ]; then break; fi; sleep 2; done
    if [ -z "$at" ]; then how=blind at="844 2253"; fi
    if [ "$round$time" = 11 ]; then picture asking; fi
    adb shell input tap $at
    sleep 5
    adb shell input keyevent KEYCODE_HOME
    sleep 6
    echo "PIN $android round $round, time $time, $mode, $how: Android counts $(known), the home screen shows $(count), launcher $before then $(adb shell pidof "$launcher" | tr -d "\r")"
  done
  picture "p$round"
  adb logcat -d -s PIN | tail -14 | cut -c1-120
  if [ "$round" -le 2 ]; then adb logcat -d | grep -iE "InstallQueue|AddWorkspaceItems|AddItemActivity|LauncherModel|LoaderTask|Launcher *:|START u0|wm_|configuration" | grep -v "FlexibleRule" | cut -c1-220 | tail -60; fi
  adb emu kill > /dev/null 2>&1
  for _ in $(seq 15); do if ! kill -0 "$emulator" 2> /dev/null; then break; fi; sleep 1; done
  kill -9 "$emulator" 2> /dev/null; wait "$emulator" 2> /dev/null
done
exit 0
