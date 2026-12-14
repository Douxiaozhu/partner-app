#!/bin/sh
set -eu
cd "$(dirname "$0")/../.."
: "${ANDROID_DIARY_MODEL:?Set to the absolute path of the original Android DiaryModel.java source.}"
: "${ORG_JSON_JAR:?Set to the absolute path of the JSON-java jar.}"
temporary="$(mktemp -d)"
trap 'rm -rf "$temporary"' EXIT HUP INT TERM
"${SWIFTC:-swiftc}" -module-cache-path "$temporary/cache" -swift-version 5 -warnings-as-errors \
    BetweenUs/Domain.swift BetweenUs/EverydayDomain.swift BetweenUs/UpgradeDomain.swift \
    BetweenUs/BackupTransfer.swift Checks/Interop/GenerateBridge.swift -o "$temporary/bridge"
"$temporary/bridge" "$temporary"
set -- "$ANDROID_DIARY_MODEL" Checks/Interop/ReadSwiftBridge.java
# Current DiaryModel uses a pure-Java LocalCopy.Message to carry localized formatting arguments.
# Historical standalone sources still work when they have no sibling helper.
local_copy="$(dirname "$ANDROID_DIARY_MODEL")/LocalCopy.java"
if [ -f "$local_copy" ]; then set -- "$@" "$local_copy"; fi
if [ -n "${ECJ_JAR:-}" ]; then
    java -jar "$ECJ_JAR" -17 -proc:none -nowarn -cp "$ORG_JSON_JAR" -d "$temporary" \
        "$@"
else
    javac -encoding UTF-8 -cp "$ORG_JSON_JAR" -d "$temporary" \
        "$@"
fi
java -cp "$temporary:$ORG_JSON_JAR" app.betweenus.diary.ReadSwiftBridge "$temporary/swift-generated.json"
