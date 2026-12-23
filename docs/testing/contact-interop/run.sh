#!/usr/bin/env bash
# Run on macOS with Swift/CryptoKit, JDK 17, Node 24 and the Android checks' JSON-java JAR.
set -euo pipefail
cd "$(dirname "$0")/../../.."
: "${ORG_JSON_JAR:?Set the same absolute JSON-java JAR as the Android tests}"
[[ "$ORG_JSON_JAR" = /* && -f "$ORG_JSON_JAR" ]]
echo "3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed  $ORG_JSON_JAR" | shasum -a 256 -c - >/dev/null
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
fixture=docs/testing/contact-interop
java=android/app/src/main/java/app/betweenus/diary
javac --release 17 -proc:none -encoding UTF-8 -cp "$ORG_JSON_JAR" -d "$tmp" \
  "$java"/{LocalCopy,DiaryModel,SharedCipher,AccountDetails,AccountPassword,SyncPilot,SyncHealthRace,SyncConnection,ContactChat,ContactMedia}.java \
  "$fixture/AndroidPeer.java"
"${SWIFTC:-swiftc}" -module-cache-path "$tmp/cache" -swift-version 5 -warnings-as-errors \
  ios/BetweenUs/{Domain,EverydayDomain,UpgradeDomain,SyncPilotWire,AccountLocalFiles,ContactChat,ChatMediaCodec,ChatMediaTransport}.swift \
  "$fixture/ApplePeer.swift" -o "$tmp/apple"
node "$fixture/roundtrip.mjs" "$tmp"
