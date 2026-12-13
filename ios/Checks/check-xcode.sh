#!/bin/bash
# Local, unsigned simulator build. No device or developer account required.
set -euo pipefail
cd "$(dirname "$0")/.."
if ! command -v xcodebuild >/dev/null 2>&1; then
    echo "请在安装了完整 Xcode 和 iOS 26 或更高版本 SDK 的 Mac 上运行。" >&2
    exit 1
fi
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
xcodebuild -project BetweenUs.xcodeproj -scheme BetweenUs -configuration Debug \
  -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' -derivedDataPath "$out" \
  CODE_SIGNING_ALLOWED=NO build
