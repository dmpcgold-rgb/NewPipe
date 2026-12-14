#!/usr/bin/env bash
set -euo pipefail

fail() { echo "::error::$*" >&2; exit 1; }
mapfile -t app_apks < <(find app/build/outputs/apk/release -type f -name '*.apk' | sort)
[[ ${#app_apks[@]} = 1 ]] || fail "Expected one release APK, found ${#app_apks[@]}"
APK="${app_apks[0]}"
TEST="$RUNNER_TEMP/gold-caption-test.apk"
TOOLS="$ANDROID_HOME/build-tools/$(ls "$ANDROID_HOME/build-tools" | sort -V | tail -1)"
SIGNER="$TOOLS/apksigner"
cert() {
  local report
  report="$("$SIGNER" verify --verbose --print-certs "$1")" || return 1
  printf '%s\n' "$report" | awk '
    /^[[:space:]]*(V[1-4](\.[0-9]+)?[[:space:]]+)?Signer([[:space:]]+#[0-9]+)?:?[[:space:]]+certificate SHA-256 digest:/ &&
      $NF ~ /^[0-9a-fA-F]+$/ && length($NF) == 64 { print tolower($NF) }
  ' | sort -u
}
APP_CERT="$(cert "$APK")" || fail 'Release APK signature did not verify.'
[[ "$APP_CERT" = 40e76c6d956071e8166494f6ba1dbc680b817b98538c72aab29f8b2d8cb69ae3 ]] \
  || fail "Release signer mismatch: expected one known fingerprint, got ${APP_CERT:-no fingerprint}."
echo 'Installing verified release APK (no instrumentation installed).'
adb install -r "$APK"
adb shell am start -W -n org.schabi.newpipe.gold/org.schabi.newpipe.MainActivity
sleep 4
adb shell pidof org.schabi.newpipe.gold >/dev/null || {
  adb logcat -d -s GoldCaptions AndroidRuntime
  fail 'The signed release crashed before the test APK was installed.'
}
echo 'PASS: signed Gold app starts independently of instrumentation.'
adb shell am force-stop org.schabi.newpipe.gold
bash .github/scripts/gold-caption-test-apk.sh "$TOOLS" "$TEST"
TEST_CERT="$(cert "$TEST")" || fail 'Instrumentation APK signature did not verify.'
if [[ "$TEST_CERT" != "$APP_CERT" ]]; then
  "$SIGNER" verify --verbose --print-certs "$TEST" \
    | grep -Ei 'verified using|certificate SHA-256 digest|number of signers' || true
  fail "Instrumentation APK signer differs: ${TEST_CERT:-no recognized fingerprint}."
fi
adb install -r -t "$TEST"
adb shell svc wifi enable
mapfile -t runners < <(adb shell pm list instrumentation | tr -d '\r' \
  | sed -nE 's#^instrumentation:([a-zA-Z0-9._]+/org\.schabi\.newpipe\.player\.ui\.GoldCaptionRuntimeTest) \(target=org\.schabi\.newpipe\.gold\)$#\1#p')
[[ ${#runners[@]} = 1 ]] || fail "Expected one runner targeting org.schabi.newpipe.gold, found ${#runners[@]}."
EXTRA=()
TEST_COUNT=12
if [[ "${GOLD_OFFLINE_ASR_RUNTIME:-}" == 1 ]]; then
  EXTRA=(-e goldOfflineAsr true)
  TEST_COUNT=13
fi
if [[ "${GOLD_PINNED_COMMENTS_RUNTIME:-}" == 1 ]]; then
  EXTRA+=(-e goldPinnedComments true)
  TEST_COUNT=$((TEST_COUNT + 1))
fi
echo "Running $TEST_COUNT subtitle and narration checks on the signed Gold app."
if ! timeout 420 adb shell am instrument -w -r "${EXTRA[@]}" "${runners[0]}" \
    | tr -d '\r' | tee "$RUNNER_TEMP/gold-runtime-test.txt" \
    || ! grep -F 'PASS: German progress displays percent and minutes/seconds.' "$RUNNER_TEMP/gold-runtime-test.txt" \
    || ! grep -F 'PASS: first dubbing window is bounded and prioritizes playback.' "$RUNNER_TEMP/gold-runtime-test.txt" \
    || ! grep -F 'PASS: full natural narration extends its window and captions preserve every word.' "$RUNNER_TEMP/gold-runtime-test.txt" \
    || ! grep -Fx "OK ($TEST_COUNT tests)" "$RUNNER_TEMP/gold-runtime-test.txt" \
    || ! grep -Fx 'INSTRUMENTATION_CODE: -1' "$RUNNER_TEMP/gold-runtime-test.txt"; then
  adb logcat -d -s GoldCaptions AndroidRuntime
  fail 'The signed release did not pass all caption checks.'
fi
echo 'PASS: signed Gold build runs ML Kit, translates a cue and survives missing backend.'
