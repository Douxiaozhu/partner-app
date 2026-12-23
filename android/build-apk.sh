#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
BT="${ANDROID_BUILD_TOOLS:-$SDK/build-tools/36.0.0}"
API="${ANDROID_PLATFORM_JAR:-$SDK/platforms/android-36/android.jar}"
SRC="app/src/main"
OUT="${1:-$PWD/out/BetweenUs-Android.apk}"
STORE_PACKAGE="$(sed -n "s/^[[:space:]]*applicationId '\([^']*\)'.*/\1/p" app/build.gradle)"
PACKAGE="${BETWEEN_APK_PACKAGE:-$STORE_PACKAGE}"
CODE="$(sed -n 's/^[[:space:]]*versionCode \([0-9][0-9]*\).*/\1/p' app/build.gradle)"
NAME="$(sed -n "s/^[[:space:]]*versionName '\([^']*\)'.*/\1/p" app/build.gradle)"
MIN_API="$(awk '$1=="minSdk" {print $2; exit}' app/build.gradle)"
TARGET_API="${BETWEEN_TARGET_SDK:-$(awk '$1=="targetSdk" {print $2; exit}' app/build.gradle)}"
[[ -n "$PACKAGE" && -n "$CODE" && -n "$NAME" && "$MIN_API" =~ ^[0-9]+$ && "$TARGET_API" =~ ^[0-9]+$ ]]
mkdir -p "$(dirname "$OUT")"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$TMP/gen" "$TMP/classes" "$TMP/dex"
# Use the source package for Java/R; aapt2 switches only the installed app ID.
sed -e 's/<manifest /<manifest package="app.betweenus.diary" /' \
    -e 's/${applicationId}/'"$PACKAGE"'/g' "$SRC/AndroidManifest.xml" > "$TMP/AndroidManifest.xml"
RES="$SRC/res"
if [[ "$PACKAGE" == app.betweenus.diary.preview || "$PACKAGE" == app.betweenus.diary.polishpreview ]]; then
    # Keep the optional preview clearly identifiable beside the original app.
    RES="$TMP/res"
    cp -R "$SRC/res" "$RES"
    for name in "$RES"/values*/app_name.xml "$RES"/values/themes.xml; do
        sed -e 's/>伴侣<\/string>/>伴侣·预览<\/string>/' -e 's/>伴侶<\/string>/>伴侶·預覽<\/string>/' \
            -e 's/>Partner<\/string>/>Partner Preview<\/string>/' -e 's/>パートナー<\/string>/>パートナー 体験版<\/string>/' \
            -e 's/>연인<\/string>/>연인 미리보기<\/string>/' "$name" > "$TMP/names.xml"
        mv "$TMP/names.xml" "$name"
    done
    if [[ "$PACKAGE" == app.betweenus.diary.polishpreview ]]; then
        for name in "$RES"/values*/app_name.xml "$RES"/values/themes.xml; do
            sed -e 's/伴侣·预览/伴侣·体验/g' -e 's/伴侶·預覽/伴侶·體驗/g'                 -e 's/Partner Preview/Partner UI Preview/g' \
                -e 's/パートナー 体験版/パートナー UI 体験版/g' \
                -e 's/연인 미리보기/연인 UI 체험판/g' "$name" > "$TMP/names.xml"
            mv "$TMP/names.xml" "$name"
        done
    fi
fi
"$BT/aapt2" compile --dir "$RES" -o "$TMP/resources.zip"
"$BT/aapt2" link -o "$TMP/resources.apk" -I "$API" --manifest "$TMP/AndroidManifest.xml" -A "$SRC/assets" \
    --min-sdk-version "$MIN_API" --target-sdk-version "$TARGET_API" --version-code "$CODE" --version-name "$NAME" \
    --rename-manifest-package "$PACKAGE" --java "$TMP/gen" "$TMP/resources.zip"
find "$SRC/java" "$TMP/gen" -name '*.java' > "$TMP/sources"
if [ -n "${ECJ_JAR:-}" ]; then
    java -jar "$ECJ_JAR" -encoding UTF-8 -proc:none -source 8 -target 8 -classpath "$API" -d "$TMP/classes" @"$TMP/sources"
else
    javac -J-Dfile.encoding=UTF-8 -encoding UTF-8 -source 8 -target 8 -classpath "$API" -d "$TMP/classes" @"$TMP/sources"
fi
(cd "$TMP/classes" && zip -qr "$TMP/compiled.zip" .)
"$BT/d8" --min-api "$MIN_API" --lib "$API" --output "$TMP/dex" "$TMP/compiled.zip"
cp "$TMP/resources.apk" "$TMP/unsigned.apk"
(cd "$TMP/dex" && zip -q -0 "$TMP/unsigned.apk" classes*.dex)
"$BT/zipalign" -f -p 4 "$TMP/unsigned.apk" "$TMP/aligned.apk"
unzip -p "$TMP/aligned.apk" assets/partner-contact-production.txt | cmp - "$SRC/assets/partner-contact-production.txt"
if [[ "${BETWEEN_UNSIGNED_PREVIEW:-0}" == 1 ]]; then
    if [[ "$PACKAGE" != app.betweenus.diary.polishpreview || "$OUT" != *-unsigned.apk ]]; then
        echo "Unsigned output requires the UI preview package and an -unsigned.apk filename." >&2
        exit 2
    fi
    "$BT/zipalign" -c -p 4 "$TMP/aligned.apk"
    cp "$TMP/aligned.apk" "$OUT"
    echo "Unsigned APK for signing on the original build Mac: $OUT"
    exit 0
fi
KS="${BETWEEN_KEYSTORE:-$HOME/.android/betweenus-test.jks}"
ALIAS="${BETWEEN_KEY_ALIAS:-betweenus-sideload}"
if [ -n "${BETWEEN_KEYSTORE_PASSWORD_FILE:-}" ]; then
    PASS="file:$BETWEEN_KEYSTORE_PASSWORD_FILE"
else
    PASS="pass:android"
fi
if [[ "$PACKAGE" == "$STORE_PACKAGE" && -z "${BETWEEN_KEYSTORE:-}" ]]; then
    echo "正式包不允许使用测试签名；在仓库根目录执行 bash android/build-bundle.sh 生成待签名 AAB，或明确提供正式签名。" >&2; exit 2
fi
if [ ! -f "$KS" ]; then
    if [ -n "${BETWEEN_KEYSTORE:-}" ]; then
        echo "The requested signing key was not found; refusing to silently use a replacement." >&2
        exit 1
    fi
    mkdir -p "$(dirname "$KS")"
    keytool -genkeypair -keystore "$KS" -storetype PKCS12 -storepass android -keypass android \
        -alias "$ALIAS" -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=BetweenUs Test, O=Local Build' >/dev/null
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass "$PASS" \
    --ks-key-alias "$ALIAS" --out "$OUT" "$TMP/aligned.apk"
"$BT/apksigner" verify --verbose "$OUT"
echo "APK: $OUT"
