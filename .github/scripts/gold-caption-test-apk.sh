#!/usr/bin/env bash
set -euo pipefail
TOOLS="$1"
OUT="$2"
SDK="$(find "$ANDROID_HOME/platforms" -name android.jar -type f | sort -V | tail -1)"
test -f "$SDK"
work="$(mktemp -d "$RUNNER_TEMP/gold-test.XXXXXXXX")"
trap 'rm -rf "$work"' EXIT
mkdir "$work/classes" "$work/dex" "$work/assets"
cat > "$work/AndroidManifest.xml" <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="org.schabi.newpipe.gold.test">
    <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35" />
    <application android:hasCode="true" android:testOnly="true" />
    <instrumentation android:name="org.schabi.newpipe.player.ui.GoldCaptionRuntimeTest"
        android:targetPackage="org.schabi.newpipe.gold" />
</manifest>
XML
# Keep Java 8 standard classes from the JDK; android.jar is only the framework API.
javac --release 8 -classpath "$SDK" -d "$work/classes" \
  app/src/goldRuntimeTest/java/org/schabi/newpipe/player/ui/GoldCaptionRuntimeTest.java
jar cf "$work/test-classes.jar" -C "$work/classes" .
"$TOOLS/d8" --min-api 26 --release --lib "$SDK" --output "$work/dex" "$work/test-classes.jar"
if [[ "${GOLD_OFFLINE_ASR_RUNTIME:-}" == 1 ]]; then
curl --retry 4 -fsSL 'https://raw.githubusercontent.com/ggml-org/whisper.cpp/2eeeba56e9edd762b4b38467bab96c2517163158/samples/jfk.wav' -o "$work/fixture.wav"
(cd "$work"; printf '%s\n' '59dfb9a4acb36fe2a2affc14bacbee2920ff435cb13cc314a08c13f66ba7860e  fixture.wav' | sha256sum -c -)
ffmpeg -v error -i "$work/fixture.wav" -af 'adelay=4000,apad' -t 18 \
  -ac 1 -ar 44100 -c:a aac -b:a 64k "$work/assets/asr-fixture.m4a"
fi
"$TOOLS/aapt2" link -I "$SDK" --manifest "$work/AndroidManifest.xml" \
  -A "$work/assets" -o "$work/unaligned.apk"
(cd "$work/dex" && zip -q -0 "$work/unaligned.apk" classes.dex)
"$TOOLS/zipalign" -f 4 "$work/unaligned.apk" "$work/aligned.apk"
"$TOOLS/apksigner" sign --ks "$GOLD_SIGNING_STORE_FILE" --ks-key-alias "$GOLD_SIGNING_KEY_ALIAS" \
  --ks-pass env:GOLD_SIGNING_STORE_PASSWORD --key-pass env:GOLD_SIGNING_KEY_PASSWORD \
  --out "$OUT" "$work/aligned.apk"
