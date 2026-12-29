#!/usr/bin/env bash
set -x
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class com.elad.faceblur.TranslationCompareTest \
  com.elad.faceblur.test/androidx.test.runner.AndroidJUnitRunner | tee instrument.txt
adb logcat -d -v time | grep -iE "translat|AndroidRuntime" | tail -n 60
adb pull /sdcard/Android/data/com.elad.faceblur/files/mt/mlkit.json . || exit 1
set +x
echo MLKIT_B64_BEGIN
gzip -9c mlkit.json | base64 -w 1000 | sed 's/^/B64:/'
echo MLKIT_B64_END
