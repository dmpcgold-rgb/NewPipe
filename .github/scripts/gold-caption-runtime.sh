#!/usr/bin/env bash
set -euo pipefail
APK="$(find app/build/outputs/apk/release -name '*.apk' -type f | head -n 1)"
TEST="$(find app/build/outputs/apk/androidTest/release -name '*.apk' -type f | head -n 1)"
AAPT="$ANDROID_HOME/build-tools/$(ls "$ANDROID_HOME/build-tools" | sort -V | tail -1)/aapt"
test -n "$APK"
test -n "$TEST"
"$AAPT" dump badging "$TEST" > "$RUNNER_TEMP/gold-test-badging.txt"
TEST_ID="$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" "$RUNNER_TEMP/gold-test-badging.txt")"
grep -q "targetPackage='org.schabi.newpipe.gold'" "$RUNNER_TEMP/gold-test-badging.txt"
adb install -r "$APK"
adb install -r "$TEST"
adb shell svc wifi enable
adb shell am instrument -w -r -e class org.schabi.newpipe.player.ui.GoldCaptionRuntimeTest \
  "$TEST_ID/androidx.test.runner.AndroidJUnitRunner" | tee "$RUNNER_TEMP/gold-runtime-test.txt"
if ! grep -F 'OK (2 tests)' "$RUNNER_TEMP/gold-runtime-test.txt"; then
  adb logcat -d -s GoldCaptions AndroidRuntime
  exit 1
fi
echo 'PASS: signed Gold build runs ML Kit, translates a cue and survives missing backend.'
