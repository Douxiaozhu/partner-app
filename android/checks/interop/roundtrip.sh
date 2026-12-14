#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
app="$PWD"
: "${IOS_SOURCE_ROOT:?Set IOS_SOURCE_ROOT to the absolute path of the iOS BetweenUs Xcode source}"
: "${ORG_JSON_JAR:?Set ORG_JSON_JAR to the org.json JSON-java 20240303 JAR}"
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT
javaSource=app/src/main/java/app/betweenus/diary
if [[ -n "${ECJ_JAR:-}" ]]; then
   java -jar "$ECJ_JAR" -17 -proc:none -nowarn -cp "$ORG_JSON_JAR" -d "$scratch" "$javaSource/DiaryModel.java" "$javaSource/DiaryBackup.java" "$javaSource/LocalCopy.java" checks/interop/AndroidRoundTrip.java
else
   javac -encoding UTF-8 --release 17 -cp "$ORG_JSON_JAR" -d "$scratch" "$javaSource/DiaryModel.java" "$javaSource/DiaryBackup.java" "$javaSource/LocalCopy.java" checks/interop/AndroidRoundTrip.java
fi
cd "$IOS_SOURCE_ROOT"
for swiftTool in Apple5Fixture ReadAndroidRoundTrip; do
    "${SWIFTC:-swiftc}" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors \
      BetweenUs/Domain.swift BetweenUs/EverydayDomain.swift BetweenUs/UpgradeDomain.swift BetweenUs/BackupTransfer.swift \
      "$app/checks/interop/$swiftTool.swift" -o "$scratch/$swiftTool"
done
"$scratch/Apple5Fixture" "$scratch/in"
java -cp "$scratch:$ORG_JSON_JAR" app.betweenus.diary.AndroidRoundTrip "$scratch/in/swift-generated.json" "$scratch/android-v3.json"
"$scratch/ReadAndroidRoundTrip" "$scratch/android-v3.json" "$scratch"
