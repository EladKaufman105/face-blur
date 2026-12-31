#!/usr/bin/env bash
set -x
OUT=store-results
mkdir -p "$OUT"
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell settings put global hide_error_dialogs 1
adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher || true
adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural
if [ "$DEVICE" = tablet ]; then adb shell wm size 2560x1600; adb shell wm density 320; else adb shell wm size 1080x2160; adb shell wm density 420; fi
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell cmd uimode night yes
adb shell settings put global sysui_demo_allowed 1
demo() { adb shell am broadcast -a com.android.systemui.demo -e command "$@"; }
demo enter
demo clock -e hhmm 1000
demo battery -e level 100 -e plugged false
demo network -e wifi show -e level 4 -e fully true
demo network -e mobile hide
demo notifications -e visible false
demo status -e volume hide -e bluetooth hide -e location hide -e alarm hide -e mute hide
timeout 5400 adb shell am instrument -w -e storeLang "$STORE_LANG" -e class com.elad.faceblur.StoreShotsTest \
  com.elad.faceblur.test/androidx.test.runner.AndroidJUnitRunner | tee "$OUT/instrument.txt"
adb logcat -d -v time | grep -iE "AndroidRuntime|FATAL|TestRunner|faceblur|whisper" | tail -n 600 > "$OUT/logcat.txt"
adb pull /sdcard/Android/data/com.elad.faceblur/files/store "$OUT/"
cat "$OUT"/store/*/log.txt "$OUT/instrument.txt"
true
