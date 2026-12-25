#!/usr/bin/env bash
# type.sh <version of Android> <apk>: searches many times, and says what of the word arrived.
set -uo pipefail
android=$1 apk=$2
app=dev.tessera.app
image="system-images;android-$android;google_apis;x86_64"
tools=$ANDROID_HOME/cmdline-tools/latest/bin
export PATH=$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH ANDROID_AVD_HOME=$HOME/.android/avd
mkdir -p "$ANDROID_AVD_HOME" look
[ -w /dev/kvm ] || sudo chmod 666 /dev/kvm
(yes 2> /dev/null || true) | "$tools/sdkmanager" --install "$image" emulator platform-tools > /dev/null
newest() { find "$ANDROID_HOME/$1" -name "$2" | sort -V | tail -1; }
javac --release 11 -cp "$(newest platforms android.jar)" -d look .github/Look.java
"$(newest build-tools d8)" --min-api 26 --output look look/Look.class
echo no | "$tools/avdmanager" create avd --force --name scroll --package "$image" --device pixel_6 > /dev/null
emulator -avd scroll -no-window -no-audio -no-boot-anim -no-snapshot -gpu swangle_indirect -memory 4096 > /dev/null 2>&1 &
until [ "$(adb shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ] || [ "$SECONDS" -gt 300 ]; do sleep 1; done
adb shell settings put global hide_error_dialogs 1
adb install "$apk"
adb push look/classes.dex /data/local/tmp/look.dex > /dev/null
look() { adb shell "CLASSPATH=/system/framework/uiautomator.jar:/data/local/tmp/look.dex app_process /system/bin Look" 2> /dev/null; }
typing() { [ "$(adb shell dumpsys input_method | grep -c 'mInputShown=true')" -gt 0 ]; }
for time in $(seq 9); do
  adb shell am start -W -S -n "$app/.ui.MainActivity" > /dev/null
  sleep 6
  at=
  for _ in $(seq 8); do
    at=$(look | grep -o 'content-desc="Search" bounds="[^"]*"' | grep -oE '[0-9]+' | tr '\n' ' ')
    if [ -n "$at" ]; then break; fi
    adb shell input swipe 30 1500 30 1100 400
    sleep 2
  done
  read -r left top right bottom <<< "$at"
  adb shell input tap $(((left + right) / 2)) $(((top + bottom) / 2))
  sleep 3
  adb shell input tap 400 234
  for _ in $(seq 10); do if typing; then break; fi; sleep 1; done
  sleep 1
  adb logcat -c
  begin=$(date +%s%N)
  adb shell input text Tenn
  took=$((($(date +%s%N) - begin) / 1000000))
  sleep 3
  before=$(look | grep -o 'text="[^"]*" class="android.widget.EditText"' | head -1 | cut -d'"' -f2)
  adb shell input keyevent KEYCODE_ENTER
  sleep 6
  after=$(look | grep -o 'text="[^"]*" class="android.widget.EditText"' | head -1 | cut -d'"' -f2)
  open=no; if typing; then open=yes; fi
  echo "TYPED $android time $time: \"$before\" then \"$after\", keyboard still open: $open, typing took $took ms"
  adb logcat -d | grep -iE "Dropp|stale|not responding|ANR in|Skipped [0-9]+ frames|InputDispatcher|PhysicalKeyboard|HardKey" | grep -v "Connection\|FocusEvent" | cut -c1-200 | tail -6
done
exit 0
