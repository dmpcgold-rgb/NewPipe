#!/usr/bin/env bash
set -euo pipefail

fail() { echo "::error::$*" >&2; exit 1; }
mapfile -t app_apks < <(find app/build/outputs/apk/release -type f -name '*.apk' | sort)
mapfile -t test_apks < <(find app/build/outputs/apk/androidTest -type f -name '*.apk' | sort)
[[ ${#app_apks[@]} = 1 ]] || fail "Expected one release APK, found ${#app_apks[@]}"
[[ ${#test_apks[@]} = 1 ]] || fail "Expected one instrumentation APK, found ${#test_apks[@]}"
APK="${app_apks[0]}"
TEST="${test_apks[0]}"
TOOLS="$ANDROID_HOME/build-tools/$(ls "$ANDROID_HOME/build-tools" | sort -V | tail -1)"
SIGNER="$TOOLS/apksigner"
cert() {
  # apkSigner changed the label in newer build tools, but the fingerprint
  # must still match our known certificate, after cryptographic verification.
  "$SIGNER" verify --verbose --print-certs "$1" \
    | awk '/^(Signer #1 certificate|V[23](\.1|\.2)? Signer: certificate) SHA-256 digest:/ { print tolower($NF) }' \
    | sort -u
}
APP_CERT="$(cert "$APK")" || fail 'Release APK signature did not verify.'
[[ "$APP_CERT" = 40e76c6d956071e8166494f6ba1dbc680b817b98538c72aab29f8b2d8cb69ae3 ]] \
  || fail "Release signer mismatch: expected one known fingerprint, got ${APP_CERT:-no fingerprint}."
TEST_CERT="$(cert "$TEST" 2>/dev/null)" || TEST_CERT=
if [[ "$APP_CERT" != "$TEST_CERT" ]]; then
  echo 'Signing only the test APK with the existing Gold key for instrumentation.'
  "$SIGNER" sign --ks "$GOLD_SIGNING_STORE_FILE" --ks-key-alias "$GOLD_SIGNING_KEY_ALIAS" \
    --ks-pass env:GOLD_SIGNING_STORE_PASSWORD --key-pass env:GOLD_SIGNING_KEY_PASSWORD \
    --out "$RUNNER_TEMP/gold-caption-test.apk" "$TEST"
  TEST="$RUNNER_TEMP/gold-caption-test.apk"
fi
[[ "$(cert "$TEST")" = "$APP_CERT" ]] || fail 'Instrumentation APK signer differs from app signer.'
echo 'Installing verified release and instrumentation APKs.'
adb install -r "$APK"
adb install -r -t "$TEST"
adb shell svc wifi enable
mapfile -t runners < <(adb shell pm list instrumentation | tr -d '\r' \
  | sed -nE 's#^instrumentation:([a-zA-Z0-9._]+/org\.schabi\.newpipe\.player\.ui\.GoldCaptionRuntimeTest) \(target=org\.schabi\.newpipe\.gold\)$#\1#p')
[[ ${#runners[@]} = 1 ]] || fail "Expected one runner targeting org.schabi.newpipe.gold, found ${#runners[@]}."
echo "Running both subtitle checks on the signed Gold app."
if ! timeout 220 adb shell am instrument -w -r "${runners[0]}" \
    | tr -d '\r' | tee "$RUNNER_TEMP/gold-runtime-test.txt" \
    || ! grep -Fx 'OK (2 tests)' "$RUNNER_TEMP/gold-runtime-test.txt" \
    || ! grep -Fx 'INSTRUMENTATION_CODE: -1' "$RUNNER_TEMP/gold-runtime-test.txt"; then
  adb logcat -d -s GoldCaptions AndroidRuntime
  fail 'The signed release did not pass both caption checks.'
fi
echo 'PASS: signed Gold build runs ML Kit, translates a cue and survives missing backend.'
