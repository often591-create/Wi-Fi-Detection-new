#!/bin/bash
# Runs on the CI emulator: installs the app and its instrumentation tests, runs them, collects evidence.
out="$1"
mkdir -p "$out"
echo "install did not finish" > "$out/result.txt"
timeout 120 adb wait-for-device
timeout 30 adb shell getprop ro.build.version.release > "$out/android.txt"
# Old images report boot_completed before the package manager answers; an install then hangs forever.
for i in $(seq 1 60); do timeout 10 adb shell pm path android 2>/dev/null | grep -q package: && break; sleep 5; done
install() {
  for try in 1 2 3; do
    timeout 300 adb install -r -g "$1" >> "$out/install.txt" 2>&1 && return 0
    echo "retry $try for $1" >> "$out/install.txt"; adb reconnect offline > /dev/null 2>&1; sleep 15
  done
  return 1
}
install apk/app-debug.apk && install apk/app-debug-androidTest.apk || { echo FAIL > "$out/result.txt"; exit 1; }
timeout 30 adb logcat -c
timeout 1500 adb shell am instrument -w -r app.wifianalyzer.test/androidx.test.runner.AndroidJUnitRunner > "$out/instrument.txt" 2>&1
# Second pass in Traditional Chinese: the screens people actually use, for layout checks.
T=app.wifianalyzer.ui.DeviceTest
timeout 900 adb shell am instrument -w -r -e lang zh-TW \
  -e class "$T#a_everyTab,$T#b_diagnosis,$T#c_recordAndSurvey,$T#h_otherScreens,$T#k_pdfPlanScaleZonesBeforeAfter" \
  app.wifianalyzer.test/androidx.test.runner.AndroidJUnitRunner > "$out/instrument-zh.txt" 2>&1
timeout 120 adb logcat -d -v time > "$out/logcat.txt"
timeout 60 adb logcat -d -b crash > "$out/crash.txt" 2>&1
timeout 300 adb pull /sdcard/Android/data/app.wifianalyzer/files/screens "$out/" > /dev/null 2>&1
# A crash of the app process anywhere in the run fails it, even if the tests passed.
if grep -q "OK (" "$out/instrument.txt" && grep -q "OK (" "$out/instrument-zh.txt" && ! grep -A3 "FATAL EXCEPTION" "$out/logcat.txt" | grep -q "Process: app.wifianalyzer"; then
  echo OK > "$out/result.txt"
else
  echo FAIL > "$out/result.txt"
  exit 1
fi
