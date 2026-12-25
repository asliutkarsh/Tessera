#!/usr/bin/env bash
# add.sh <version of Android> <apk> <folder for pictures> <"busy" to keep half of the computer busy>
# Adds a widget to the home screen of many new phones, and records what is there when Android cannot say what is in the widget.
set -uo pipefail
android=$1 apk=$2 pictures=$3 load=$4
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
try() { for _ in $(seq 8); do at=$(place "$@"); if [ -n "$at" ]; then adb shell input tap $at; return 0; fi; sleep 2; done; return 1; }
picture() { adb exec-out screencap -p > "$pictures/$1.png"; }
add() {
  adb shell am start -W -n "$app/.ui.MainActivity" > /dev/null; sleep 6
  for _ in 1 2 3; do try '^Search$'; sleep 3; if [ -n "$(place '^Search widgets$')" ]; then break; fi; done
  for _ in 1 2 3; do
    try '^Search widgets$'; sleep 2; adb shell input text Tenn; sleep 2
    if [ -n "$(place '^Tenn$')" ]; then break; fi
    adb shell input keyevent KEYCODE_MOVE_END; for _ in $(seq 8); do adb shell input keyevent KEYCODE_DEL; done
  done
  adb shell input keyevent KEYCODE_ENTER; sleep 3
  try '^Table Tennis$' || return 1; sleep 4
  try '^Add to home screen$' || return 1; sleep 8
  try '^add( to home screen)?$' others || adb shell input tap 844 2253
  sleep 5
}
begin=$(date +%s)
for round in $(seq 12); do
  if [ $(($(date +%s) - begin)) -gt 960 ]; then break; fi
  emulator -avd scroll -wipe-data -no-window -no-audio -no-boot-anim -no-snapshot -gpu swangle_indirect -memory 4096 > "$pictures/emulator.txt" 2>&1 &
  emulator=$!
  SECONDS=0
  until [ "$(adb shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ] || [ "$SECONDS" -gt 200 ]; do sleep 1; done
  booted=$SECONDS
  adb shell settings put global hide_error_dialogs 1
  adb install "$apk" > /dev/null 2>&1
  hogs=
  if [ "$load" = busy ]; then for _ in 1 2; do (while :; do :; done) & hogs="$hogs $!"; done; fi
  if add; then
    adb shell input keyevent KEYCODE_HOME; sleep 5
    from=$SECONDS result="NOT THERE until the end" seen=no swipes=0
    while [ $((SECONDS - from)) -lt 75 ]; do
      if [ -n "$(place '^Add a win$' all)" ]; then result="there after $((SECONDS - from)) s"; break; fi
      size=$(adb shell 'wc -c < /sdcard/screen.xml 2> /dev/null' | tr -d '\r')
      if [ "$swipes" -lt 4 ] && [ -n "$(place '^(Gmail|YouTube)$' all)" ]; then swipes=$((swipes + 1)); adb shell input swipe 950 1200 100 1200 250; sleep 3; continue; fi
      seen=$((SECONDS - from)); echo "  missing at $seen s, the screen says ${size:-nothing} bytes"
      picture "m$round-$seen"
      sleep 6
    done
    if [ "${result:0:3}" = NOT ]; then
      echo "NODES"; adb exec-out cat /sdcard/screen.xml | grep -o '<node [^>]*' | sed -E 's/.* text="([^"]*)".* class="([^"]*)" package="([^"]*)" content-desc="([^"]*)".* bounds="([^"]*)".*/\3 \2 "\1" "\4" \5/' | cut -c1-170 | head -24
      echo "VIEWS"; adb shell dumpsys activity "$launcher" | grep -iE -A14 "WidgetHostView" | cut -c1-210 | head -60
      echo "LOG"; adb logcat -d | grep -iE "remotecompose|RemoteViews|AppWidget|WidgetHost|tessera" | grep -viE "PackageManager|dex2oat|BackgroundInstall" | cut -c1-260 | tail -50
      adb logcat -d -b crash | tail -30
      adb shell am start -W -n "$app/.ui.MainActivity" > /dev/null; sleep 4; adb shell input keyevent KEYCODE_HOME; sleep 5
      if [ -n "$(place '^Add a win$' all)" ]; then echo "  there after a look into the app"; else echo "  still missing after a look into the app"; fi
      picture "m$round-later"
    fi
  else result="COULD NOT ADD IT"; picture "x$round"; fi
  echo "ROUND $round $load: started within $booted s, $swipes swipes, $result, $(($(date +%s) - begin)) s"
  for h in $hogs; do kill "$h" 2> /dev/null; done
  adb emu kill > /dev/null 2>&1
  for _ in $(seq 15); do if ! kill -0 "$emulator" 2> /dev/null; then break; fi; sleep 1; done
  kill -9 "$emulator" 2> /dev/null; wait "$emulator" 2> /dev/null
done
exit 0
