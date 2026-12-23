#!/usr/bin/env bash
# Compile the exact release AAB but intentionally leave it unsigned.
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
BT="${ANDROID_BUILD_TOOLS:-$SDK/build-tools/36.0.0}"
API="${ANDROID_PLATFORM_JAR:-$SDK/platforms/android-36/android.jar}"
: "${BUNDLETOOL_JAR:?Point BUNDLETOOL_JAR to official bundletool-all jar}"
APP=app/src/main
OUT="${1:-$PWD/out/Partner-2.3.0-unsigned.aab}"
[[ "$OUT" = /* ]] || OUT="$PWD/$OUT"
mkdir -p "$(dirname "$OUT")"
P="$(sed -n "s/^[[:space:]]*applicationId '\([^']*\)'.*/\1/p" app/build.gradle)"
V="$(sed -n "s/^[[:space:]]*versionCode \([0-9][0-9]*\).*/\1/p" app/build.gradle)"
N="$(sed -n "s/^[[:space:]]*versionName '\([^']*\)'.*/\1/p" app/build.gradle)"
M="$(awk '$1=="minSdk" {print $2; exit}' app/build.gradle)"
T="$(awk '$1=="targetSdk" {print $2; exit}' app/build.gradle)"
[[ "$P" == app.betweenus.diary && "$V" =~ ^[0-9]+$ && "$M" =~ ^[0-9]+$ && "$T" =~ ^[0-9]+$ && "$T" -ge 36 ]]
W="$(mktemp -d)"; trap 'rm -rf "$W"' EXIT
mkdir -p "$W/classes" "$W/gen" "$W/module/manifest" "$W/module/dex"
sed -e "s/<manifest /<manifest package=\"$P\" /" -e 's/${applicationId}/'"$P"'/g' "$APP/AndroidManifest.xml" > "$W/manifest.xml"
"$BT/aapt2" compile --dir "$APP/res" -o "$W/compiled-res.zip"
"$BT/aapt2" link --proto-format -I "$API" --manifest "$W/manifest.xml" -A "$APP/assets" \
  --min-sdk-version "$M" --target-sdk-version "$T" --version-code "$V" --version-name "$N" \
  --java "$W/gen" -o "$W/proto.apk" "$W/compiled-res.zip"
find "$APP/java" "$W/gen" -name '*.java' -print >"$W/sources"
javac -encoding UTF-8 -source 8 -target 8 -classpath "$API" -d "$W/classes" @"$W/sources"
(cd "$W/classes" && zip -qr "$W/compiled-classes.zip" .)
"$BT/d8" --lib "$API" --min-api "$M" --output "$W/module/dex" "$W/compiled-classes.zip"
unzip -qp "$W/proto.apk" AndroidManifest.xml >"$W/module/manifest/AndroidManifest.xml"
unzip -q "$W/proto.apk" 'res/*' 'resources.pb' 'assets/*' -d "$W/module"
cmp "$APP/assets/partner-contact-production.txt" "$W/module/assets/partner-contact-production.txt"
(cd "$W/module" && zip -qr "$W/base.zip" .)
java -jar "$BUNDLETOOL_JAR" build-bundle --modules="$W/base.zip" --output="$W/release.aab"
java -jar "$BUNDLETOOL_JAR" validate --bundle="$W/release.aab"
cp "$W/release.aab" "$OUT"
echo "Unsigned release AAB: $OUT"
