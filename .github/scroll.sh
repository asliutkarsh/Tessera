#!/usr/bin/env bash
# scroll.sh <version of Android> <apk> <folder for pictures>
# Installs a finished app in an emulator, scrolls through it, puts a widget on the home screen and taps on it. Then it opens a
# widget from a link, shares it, and takes all widgets to a new phone in a file. Fails if the app closes or does not say so.
# The other tests run on the code before it is shrunk for a release, so they cannot see what breaks after that.
set -euo pipefail
android=$1 apk=$2 pictures=$3
app=dev.tessera.app
image="system-images;android-$android;google_apis;x86_64"
tools=$ANDROID_HOME/cmdline-tools/latest/bin
export PATH=$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH
# Without it, the two tools for emulators look in different folders on the machines of GitHub.
export ANDROID_AVD_HOME=$HOME/.android/avd
mkdir -p "$pictures" "$pictures/../look" "$ANDROID_AVD_HOME"

[ -w /dev/kvm ] || sudo chmod 666 /dev/kvm
(yes 2> /dev/null || true) | "$tools/sdkmanager" --install "$image" emulator platform-tools > /dev/null
newest() { find "$ANDROID_HOME/$1" -name "$2" | sort -V | tail -1; }
javac --release 11 -cp "$(newest platforms android.jar)" -d "$pictures/../look" "$(dirname "$0")/Look.java"
"$(newest build-tools d8)" --min-api 26 --output "$pictures/../look" "$pictures/../look/Look.class"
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
adb push "$pictures/../look/classes.dex" /data/local/tmp/look.dex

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
  adb shell "cd /data/local/tmp; rm -f screen.xml; CLASSPATH=/system/framework/uiautomator.jar:/data/local/tmp/look.dex app_process /system/bin Look > new.xml 2> look.txt && mv new.xml screen.xml" > /dev/null 2>&1 || true
  adb exec-out cat /data/local/tmp/screen.xml 2> /dev/null | python3 -c '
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
# Whether the last look at the screen worked.
readable() { adb shell '[ -s /data/local/tmp/screen.xml ]'; }
typing() { adb shell dumpsys input_method | has 'mInputShown=true'; }
# Whether the widget is there to see on the home screen, for which this looks for the orange sun on its right.
visible() {
  if adb shell dumpsys window | grep mCurrentFocus | has "$app"; then return 1; fi
  adb exec-out screencap | python3 -c '
import struct, sys
screen = sys.stdin.buffer.read()
def is_orange(x, y):
    red, green, blue = screen[16 + (y * width + x) * 4:][:3]
    return red > 215 and 90 < green < 215 and blue < 130
width, height = struct.unpack_from("<II", screen) if len(screen) > 16 else (0, 0)
sys.exit(not (width == 1080 and sum(is_orange(x, y) for x, y in ((880, 440), (912, 422), (940, 380), (860, 380))) >= 3))
'
}
# The home button. A slow emulator loses it at times, and then it is pressed again, as a person would.
home() {
  for _ in 1 2 3 4; do
    adb shell input keyevent KEYCODE_HOME
    for _ in $(seq 5); do
      sleep 1
      if adb shell dumpsys window | grep mCurrentFocus | has launcher; then sleep 2; return; fi
    done
    echo "::warning::The home button did nothing for 5 seconds with Android $android"
  done
}
press() {
  local at
  for _ in $(seq 12); do
    at=$(place "$@")
    # shellcheck disable=SC2086 # These are two numbers.
    if [ -n "$at" ]; then echo "Pressing \"$1\" at $at"; adb shell input tap $at; return; fi
    sleep 2
  done
  if [ -n "${OTHERWISE:-}" ] && ! readable; then
    echo "::warning::The screen with Android $android could not be read, so \"$1\" is pressed at $OTHERWISE, where it should be"
    # shellcheck disable=SC2086 # These are two numbers.
    adb shell input tap $OTHERWISE
    return
  fi
  echo "What is on the screen:"
  adb exec-out cat /data/local/tmp/look.txt 2> /dev/null | tail -20 || true
  adb exec-out cat /data/local/tmp/screen.xml 2> /dev/null | grep -o '<node [^>]*' | sed -E 's/.* text="([^"]*)".* class="([^"]*)" package="([^"]*)" content-desc="([^"]*)".* bounds="([^"]*)".*/\3 \2 "\1" "\4" \5/' || true
  echo "What the phone knows of the widgets:"
  adb shell dumpsys appwidget | grep -A60 '^Widgets' || true
  fail "There is no \"$1\" on the screen"
}
# In the empty margin beside the widgets. When the emulator is slower than the swipe, the finger is only down at the start and up at the
# end, with nothing between. That is a tap, and elsewhere it would open a widget.
scroll() { for _ in $(seq "$3"); do adb shell input swipe 30 "$1" 30 "$2" 400; done; }
check() {
  sleep 2
  [ "$(process)" = "$started" ] || fail "The app closed while $1"
  adb shell dumpsys window | grep -E 'mCurrentFocus|mFocusedApp' | has "$app" || fail "The app is not in front any more after $1"
  adb exec-out screencap -p > "$pictures/$android-$2.png"
}

adb shell am start -W -n "$app/.ui.MainActivity"
sleep 8
started=$(process)
[ -n "$started" ] || fail "The app closed right after it was opened"
check "it was opening" 1-opened
scroll 1800 600 3
check "scrolling slowly" 2-first-widgets
scroll 1900 400 40
check "scrolling down" 3-far-down
for y in 900 1300; do
  adb shell input tap 300 $y
  check "opening a widget" "4-widget-at-$y"
  adb shell input keyevent KEYCODE_BACK
  # A slow emulator still shows the widget for a while, and the next tap would be one on that.
  sleep 4
  # When the tap was between two widgets, going back has left the app, which is no crash.
  adb shell am start -W -n "$app/.ui.MainActivity" > /dev/null
done
# How far a swipe goes depends on how slow the emulator is.
for _ in 1 2 3 4 5 6; do
  scroll 700 1900 20
  top=$(place '^What should your widget show')
  if [ -n "$top" ]; then break; fi
done
check "scrolling up" 5-back-up
[ "$android" = 26 ] || [ -n "$top" ] || fail "The list did not scroll back to the top"
# From the top again.
adb shell am start -W -n "$app/.ui.MainActivity" --activity-clear-task > /dev/null
# Swipes down on the home screen, which is there for a moment when an app is slow to open, pull down the quick settings.
adb shell cmd statusbar collapse || true
sleep 4

# What the launcher takes is stricter than what the app itself shows.
if [ "$android" = 26 ]; then
  # Here the tool that reads the screen runs in circles on the first page of the app, and on the page of some widgets. And some widgets
  # first ask what to show.
  for further in 3 4 5 6 7 8; do
    scroll 1800 600 "$further"
    sleep 2
    adb shell input tap 300 900
    sleep 4
    if [ -n "$(place '^Add to home screen$')" ]; then break; fi
    adb shell am start -W -n "$app/.ui.MainActivity" --activity-clear-task > /dev/null
    sleep 4
  done
else
  # On a slow emulator, a tap or a word can get lost on the way, and then this begins again.
  for try in 1 2 3; do
    if [ "$try" != 1 ]; then
      adb shell am start -W -n "$app/.ui.MainActivity" --activity-clear-task > /dev/null
      sleep 4
    fi
    press '^Search$'
    sleep 3
    adb shell input tap 400 234
    # What is typed before the field listens gets lost, and Enter then presses something else.
    for _ in $(seq 10); do
      if typing; then break; fi
      sleep 1
    done
    sleep 1
    adb shell input text Tenn
    sleep 2
    adb shell input keyevent KEYCODE_ENTER
    # The keyboard goes away now, and what is found may lie where it was. A tap too early would be one on the keyboard.
    for _ in $(seq 10); do
      sleep 1
      if ! typing; then break; fi
    done
    for _ in $(seq 5); do
      sleep 2
      found=$(place '^Table Tennis$')
      if [ -n "$found" ]; then break; fi
    done
    if [ -z "$found" ]; then continue; fi
    # shellcheck disable=SC2086 # These are two numbers.
    adb shell input tap $found
    sleep 4
    if [ -n "$(place '^Add to home screen$')" ] || ! readable; then break; fi
  done
fi
sleep 4
if [ "$android" = 26 ]; then
  press '^Add to home screen$'
  sleep 8
  [ "$(process)" = "$started" ] || fail "The app closed while a widget was put on the home screen"
  adb exec-out screencap -p > "$pictures/$android-6-asking.png"
  # Here, "Add to Home screen" is only the title.
  press '^add automatically$' others
  sleep 5
  [ "$(process)" = "$started" ] || fail "The app closed after a widget was put on the home screen"
  home
  adb shell input swipe 950 1200 100 1200 200
  sleep 3
  adb exec-out screencap -p > "$pictures/$android-8-home.png"
  adb shell dumpsys appwidget | grep -A40 '^Widgets' | has "$app" || fail "There is no widget on the home screen"
else
  # Where the launcher has not got what was pressed, this is done once more. The log then says so.
  for try in 1 2 3; do
    press '^Add to home screen$'
    sleep 8
    [ "$(process)" = "$started" ] || fail "The app closed while a widget was put on the home screen"
    adb exec-out screencap -p > "$pictures/$android-6-asking.png"
    # The window is empty at first, and "Cancel" is then where "Add" comes later.
    OTHERWISE="844 2253" press '^add( to home screen)?$' others
    sleep 5
    [ "$(process)" = "$started" ] || fail "The app closed after a widget was put on the home screen"
    home
    for _ in $(seq 6); do
      if visible; then break 2; fi
      adb exec-out screencap -p > "$pictures/$android-7-page.png"
      adb shell input swipe 950 1200 100 1200 300
      sleep 3
    done
    known=$(adb shell dumpsys appwidget | grep -c "provider=.*$app" || true)
    echo "::warning::The widget is not to be seen on the home screen after time $try with Android $android, which knows of $known"
    [ "$try" != 3 ] || fail "The widget is not on the home screen"
    adb shell am start -W -n "$app/.ui.MainActivity" > /dev/null
    sleep 4
  done
  # What a screen reader finds in it. Android 16.0 does not tell what can be tapped inside a widget.
  if [ "$android" != 36 ]; then
    for _ in $(seq 5); do
      label=$(place '^Add a win$' all)
      if [ -n "$label" ]; then break; fi
      sleep 2
    done
    if [ -z "$label" ]; then
      if adb shell 'cat /data/local/tmp/screen.xml 2> /dev/null' | has 'Table Tennis'; then fail "Android does not know what can be tapped in the widget"; fi
      echo "::warning::The screen with Android $android was never still enough to read what can be tapped in the widget"
    fi
  fi
  # This is a win.
  adb shell input tap 290 430
  sleep 4
  adb exec-out screencap -p > "$pictures/$android-8-home.png"
  [ -z "$(place '(can.t|couldn.t|problem) .*(load|add|show)' others)" ] || fail "The launcher cannot show the widget"
  # On the right, where a tap does not count anything.
  adb shell input tap 900 450
  sleep 5
  check "opening it from the home screen" 9-from-home
fi

# Links and backups are read and written with names from the code, which are not there any more after shrinking.
says() {
  for _ in $(seq 8); do
    if [ -n "$(place "$1")" ]; then return; fi
    sleep 2
  done
  fail "The app does not say \"$1\""
}
settings() {
  adb shell am start -W -n "$app/.ui.MainActivity" --activity-clear-task > /dev/null
  sleep 4
  # The first page cannot be read on Android 8, see above.
  if [ "$android" = 26 ]; then adb shell input tap 963 147; else press '^Settings$'; fi
  says '^Your widgets$'
}
link=$(cat "$(dirname "$0")/../core/src/test/resources/share/widget.packed.txt")
adb shell am start -W -a android.intent.action.VIEW -d "'https://tessera-5hf.pages.dev/w/#$link'" "$app" > /dev/null
says '^Keep it$'
check "opening a widget from a link" 10-received
press '^Keep it$'
press '^Share$'
press '^Send a link$'
sleep 4
adb exec-out screencap -p > "$pictures/$android-11-sharing.png"
adb shell input keyevent KEYCODE_BACK
settings
press '^Save all widgets to a file$'
press '^Choose a place$'
sleep 3
adb exec-out screencap -p > "$pictures/$android-12-saving.png"
press '^save$' others
says '^Saved, with [0-9]+ widget'
check "saving all widgets" 13-saved
adb shell pm clear "$app" > /dev/null
settings
started=$(process)
press '^Restore from a file$'
sleep 3
adb exec-out screencap -p > "$pictures/$android-14-restoring.png"
press '^tessera-backup' others
says 'widgets? (is|are) back'
check "restoring all widgets" 15-restored

if adb logcat -d -b crash | has "$app\|launcher"; then fail "The app or the home screen crashed somewhere on the way"; fi
echo "Android $android: scrolled through the app, put a widget on the home screen, shared one and took all to a new phone, without a crash"
