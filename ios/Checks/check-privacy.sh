#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
plutil -lint BetweenUs/PrivacyInfo.xcprivacy
for locale in en ja ko zh-Hans zh-Hant; do
  file="BetweenUs/$locale.lproj/InfoPlist.strings"
  plutil -lint "$file"
  for key in NSFaceIDUsageDescription NSCalendarsFullAccessUsageDescription NSRemindersFullAccessUsageDescription NSCameraUsageDescription NSMicrophoneUsageDescription; do
    grep -Eq "^\"$key\" = \".+\";" "$file"
  done
done
grep -q C617.1 BetweenUs/PrivacyInfo.xcprivacy
! grep -rq 'ProcessInfo.processInfo.systemUptime' BetweenUs --include='*.swift'
echo "PASS: localized permission strings, required-reason manifest, monotonic sampler"
