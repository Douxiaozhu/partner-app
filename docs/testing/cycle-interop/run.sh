#!/usr/bin/env bash
# In-memory v3 transport and temporary, synthetic ciphertext only.
set -euo pipefail
cd "$(dirname "$0")/../../.."
: "${ORG_JSON_JAR:?Set ORG_JSON_JAR to json-20240303.jar}"
echo "3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed  $ORG_JSON_JAR" | shasum -a 256 -c - >/dev/null
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
dir=docs/testing/cycle-interop
src=android/app/src/main/java/app/betweenus/diary
javac --release 17 -encoding UTF-8 -proc:none -cp "$ORG_JSON_JAR" -d "$tmp" \
    "$src"/{CycleLog,CycleSharing,SharedCipher,DiaryJournalCipher}.java "$dir"/AndroidCyclePeer.java
"${SWIFTC:-swiftc}" -swift-version 5 -warnings-as-errors -module-cache-path "$tmp/cache" \
    ios/BetweenUs/{CycleLog,CycleSharing,AccountLocalFiles,SharedCipher}.swift "$dir"/AppleCyclePeer.swift -o "$tmp/apple"
android=(java -ea -cp "$tmp:$ORG_JSON_JAR" app.betweenus.diary.AndroidCyclePeer)
"${android[@]}" start "$tmp/feed"
"$tmp/apple" start "$tmp/feed"
"${android[@]}" end "$tmp/feed"
"$tmp/apple" end "$tmp/feed"
