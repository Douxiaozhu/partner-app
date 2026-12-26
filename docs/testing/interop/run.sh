#!/usr/bin/env bash
# macOS with Swift/CryptoKit, JDK 17, Node 24 and the same JSON-java JAR as android/checks.
set -euo pipefail
cd "$(dirname "$0")/../../.."
: "${ORG_JSON_JAR:?Set ORG_JSON_JAR to an absolute path to json-20240303.jar}"
[[ "$ORG_JSON_JAR" = /* && -f "$ORG_JSON_JAR" ]]
echo "3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed  $ORG_JSON_JAR" | shasum -a 256 -c - >/dev/null
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
fixture=docs/testing/interop
java=android/app/src/main/java/app/betweenus/diary
javac --release 17 -encoding UTF-8 -proc:none -cp "$ORG_JSON_JAR" -d "$tmp" \
  "$java"/{LocalCopy,DiaryModel,SharedCipher}.java \
  "$java"/{AccountDetails,AccountPassword,SyncPilot,SyncHealthRace,SyncConnection,JournalBinding}.java \
  "$java"/DiaryJournal{Projection,Cipher,Sender,Outbox,Inbox,Delta}.java "$fixture/AndroidPeer.java"
"${SWIFTC:-swiftc}" -module-cache-path "$tmp/cache" -swift-version 5 -warnings-as-errors \
  ios/BetweenUs/{Domain,EverydayDomain,UpgradeDomain,BackupTransfer,SharedCipher,SyncPilotWire}.swift \
  ios/BetweenUs/WholeDiary{Projection,Outbox,Checkpoint}.swift "$fixture/ApplePeer.swift" -o "$tmp/apple"

# Only the archived request handlers and migrations are used. No deployment configuration.
archive=server/partner-password-service-2.4.2-source.zip
for name in journal password policy profile; do
  unzip -p "$archive" "partner-password-service/src/$name.mjs" >"$tmp/$name.mjs"
done
unzip -p "$archive" partner-password-service/src/worker.js >"$tmp/worker.mjs"
for version in 0001 0002 0003 0004 0005 0006; do
  unzip -p "$archive" "partner-password-service/migrations/${version}_*.sql"
  printf '\n'
done >"$tmp/schema.sql"
node "$fixture/roundtrip.mjs" "$tmp"
node --test server/ai/worker.test.mjs server/ai/free.test.mjs server/ai/deepseek.test.mjs
bash docs/testing/cycle-interop/run.sh
