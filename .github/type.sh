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
field() { look | grep -o '<[^>]*class="android.widget.EditText"[^>]*>' | head -1; }
# round <name> <time>: opens the app, taps its first text field, types and says what arrived.
round() {
  case $1 in
    tessera) adb shell am start -W -S -n "$app/.ui.MainActivity" > /dev/null ;;
    settings) adb shell am start -W -S -a android.settings.APP_SEARCH_SETTINGS > /dev/null ;;
    contacts) adb shell am start -W -S -a android.intent.action.INSERT -t vnd.android.cursor.dir/contact > /dev/null ;;
  esac
  sleep 6
  at=
  for _ in $(seq 6); do
    at=$(field | grep -o 'bounds="[^"]*"' | grep -o '[0-9]*' | tr '\n' ' ')
    [ -n "$at" ] && break; sleep 2
  done
  if [ -z "$at" ]; then
    echo "TYPED $android $1 time $2: no field; $(adb shell dumpsys window | grep mCurrentFocus | tr -d '\r'); $(look | grep -o 'text="[^"]\+"' | head -8 | tr '\n' ' ')"
    return
  fi
  read -r x1 y1 x2 y2 <<< "$at"
  adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
  for _ in $(seq 10); do if typing; then break; fi; sleep 1; done
  sleep 1
  say=${words[$(($2 % 3))]}
  adb shell input text "'${say// /%s}'"
  got='' still=0 begin=$SECONDS
  while [ "$still" -lt 4 ] && [ $((SECONDS - begin)) -lt 60 ]; do
    sleep 3
    now=$(field | grep -o ' text="[^"]*"' | cut -d'"' -f2)
    if [ "$now" = "$got" ]; then still=$((still + 1)); else still=0; got=$now; fi
    if [ "${got,,}" = "$say" ]; then break; fi
  done
  same=LOST; if [ "${got,,}" = "$say" ]; then same=all; fi
  echo "TYPED $android $1 time $2: $same \"$say\" became \"$got\" after $((SECONDS - begin)) s"
}
for time in $(seq 8); do
  # Each of them is first as often as the others, because the machine is slowest in the beginning.
  case $((time % 3)) in
    0) order="tessera settings contacts" ;;
    1) order="settings contacts tessera" ;;
    2) order="contacts tessera settings" ;;
  esac
  for name in $order; do round "$name" "$time"; done
done
adb logcat -d | grep -i "input_method.*timeout\|Timeout waiting for IME\|InputMethodManager.*[Tt]imeout" | cut -c1-160 | sort | uniq -c | sort -rn | head -5 | sed 's/^/TYPED log /'
adb logcat -d | grep -ci "Timeout waiting for IME" | sed 's/^/TYPED timeouts of the keyboard: /'
exit 0
