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
words=("a cat that sleeps when it rains" "big orange clock with a moon" "seven days of weather in blue")
for time in $(seq 9); do
  adb shell am start -W -S -n "$app/.ui.MainActivity" > /dev/null
  sleep 6
  # Into the field at the top, where a widget is described.
  adb shell input tap 400 640
  for _ in $(seq 10); do if typing; then break; fi; sleep 1; done
  sleep 1
  say=${words[$((time % 3))]}
  adb shell input text "'${say// /%s}'"
  # Until nothing has come for 12 seconds.
  got= still=0 begin=$SECONDS
  while [ "$still" -lt 4 ] && [ $((SECONDS - begin)) -lt 90 ]; do
    sleep 3
    now=$(look | grep -o 'text="[^"]*" class="android.widget.EditText"' | head -1 | cut -d'"' -f2)
    if [ "$now" = "$got" ]; then still=$((still + 1)); else still=0; got=$now; fi
    if [ "${got,,}" = "$say" ]; then break; fi
  done
  same=LOST; if [ "${got,,}" = "$say" ]; then same=all; fi
  echo "TYPED $android time $time: $same \"$say\" became \"$got\" after $((SECONDS - begin)) s"
done
exit 0
