#!/usr/bin/env bash
# Builds the BoxHome home screen as a standalone, debug-signed APK with the Android SDK, without the Android
# source tree. Used by CI to check BoxHome quickly; the APK also installs on any Android 7+ device for testing
# (as a normal app: "Install APK" then asks for Unknown sources, because it is not a privileged system app there).
#
#   ANDROID_HOME=~/Android/Sdk scripts/build-boxhome-apk.sh    # -> out/BoxHome-debug.apk
set -euo pipefail

here="$(cd "$(dirname "$0")/.." && pwd)"
app="$here/packages/BoxHome"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[ -d "$sdk" ] || { echo "set ANDROID_HOME to an Android SDK" >&2; exit 1; }

platform="$(find "$sdk/platforms" -mindepth 1 -maxdepth 1 -name 'android-[0-9]*' | sort -V | tail -1)"
tools="$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 | sort -V | tail -1)"
if [ ! -f "$platform/android.jar" ] || [ ! -x "$tools/aapt2" ]; then
  echo "no SDK platform or build-tools in $sdk" >&2
  exit 1
fi
jar="$platform/android.jar"
echo "using $(basename "$platform"), build-tools $(basename "$tools")"

work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
mkdir -p "$work/gen" "$work/classes" "$work/dex" "$here/out"

"$tools/aapt2" compile --dir "$app/res" -o "$work/res.zip"
"$tools/aapt2" link -o "$work/unsigned.apk" -I "$jar" --manifest "$app/AndroidManifest.xml" \
    --java "$work/gen" "$work/res.zip"

# Java 8 bytecode, like the Android 7 build (Jack) produces.
find "$app/src" "$work/gen" -name '*.java' > "$work/sources.txt"
javac --release 8 -Xlint:-options -cp "$jar" -d "$work/classes" @"$work/sources.txt"

jar cf "$work/classes.jar" -C "$work/classes" .
"$tools/d8" --release --min-api 24 --lib "$jar" --output "$work/dex" "$work/classes.jar"
(cd "$work/dex" && zip -q -j "$work/unsigned.apk" classes.dex)

"$tools/zipalign" -f -p 4 "$work/unsigned.apk" "$work/aligned.apk"
keystore="$work/debug.keystore"
keytool -genkeypair -keystore "$keystore" -storepass android -keypass android -alias debug \
    -dname "CN=BoxHome debug" -keyalg RSA -keysize 2048 -validity 3650 >/dev/null 2>&1
"$tools/apksigner" sign --ks "$keystore" --ks-pass pass:android --key-pass pass:android \
    --out "$here/out/BoxHome-debug.apk" "$work/aligned.apk"
"$tools/apksigner" verify "$here/out/BoxHome-debug.apk"
echo "OK: out/BoxHome-debug.apk"
