#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
sdk="${ANDROID_SDK_ROOT:?Set ANDROID_SDK_ROOT}"
platform="$sdk/platforms/android-36"
tools="$sdk/build-tools/36.0.0"
export PATH="${JAVA_HOME:+$JAVA_HOME/bin:}$PATH"
python3 checks/sync_guide.py
mkdir -p build
stage="$(mktemp -d "$PWD/build/stage.XXXXXX")"
trap 'rm -r -- "$stage"' EXIT
mkdir -p "$stage/classes" "$stage/dex" "$stage/generated"
mkdir "$stage/assets"
cp LICENSE "$stage/assets/LICENSE"
cp assets/{dashboard.html,properties.json,signal-guide.js,startup-guide.js} "$stage/assets/"
assets_dir="$stage/assets"
"$tools/aapt2" compile --dir res -o "$stage/resources.zip"
"$tools/aapt2" link -I "$platform/android.jar" --no-compile-sdk-metadata --manifest AndroidManifest.xml -A "$assets_dir" --java "$stage/generated" -o "$stage/unsigned.apk" "$stage/resources.zip"
find src "$stage/generated" -name '*.java' -print > "$stage/sources"
javac -encoding UTF-8 --release 11 -classpath "$platform/android.jar:$platform/optional/android.car.jar" -d "$stage/classes" @"$stage/sources"
jar cf "$stage/classes.jar" -C "$stage/classes" .
"$tools/d8" --release --min-api 29 --lib "$platform/android.jar" --lib "$platform/optional/android.car.jar" --output "$stage/dex" "$stage/classes.jar"
zip -q -j "$stage/unsigned.apk" "$stage/dex/classes.dex"
"$tools/zipalign" -f 4 "$stage/unsigned.apk" "$stage/aligned.apk"
"$tools/zipalign" -c 4 "$stage/aligned.apk"
mv "$stage/aligned.apk" build/qiyuan-a06-telemetry-unsigned.apk
echo "Unsigned APK ready. Sign with your own key before installing."
