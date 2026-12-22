#!/bin/bash
# Run from a checkout. --prepare-only needs the command line tools, not a signing team.
set -euo pipefail
prepare=false
if [[ "${1:-}" == --prepare-only ]]; then prepare=true; shift; fi
if [[ $# != 1 || -z "$1" || -e "$1" ]]; then
    echo "Usage: bash ios/Checks/build-sync-test.sh [--prepare-only] NEW_DIRECTORY" >&2
    exit 2
fi
root="$(cd "$(dirname "$0")/../.." && pwd)"
mkdir "$1"
out="$(cd "$1" && pwd)"
name="Partner-iPhone-2.7.8-sync.1"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
project="$work/$name"
if $prepare; then project="$out"; fi

# Copy just the tracked app and project files. Keep the live source and Xcode user data separate.
cd "$root/ios"
python3 - "$project" <<'PY'
from pathlib import Path
import shutil, subprocess, sys
dest = Path(sys.argv[1])
paths = subprocess.check_output(["git", "ls-files", "-z", "--", "BetweenUs", "BetweenUs.xcodeproj"])
for entry in paths.decode().split("\0"):
    if not entry:
        continue
    path = Path(entry)
    if path.is_symlink():
        raise SystemExit(f"Unexpected symlink {path}")
    (dest/path).parent.mkdir(exist_ok=True, parents=True)
    shutil.copyfile(path, dest/path)
for path in [Path("../LICENSE"), Path("../LICENSING.md"), Path("ICON-CREDITS.md")]:
    shutil.copyfile(path, dest/path.name)

def replace(path, old, new, count=1):
    text = path.read_text(encoding="utf-8")
    if text.count(old) != count:
        raise SystemExit(f"Unexpected project setting {old} in {path.name}")
    path.write_text(text.replace(old, new), encoding="utf-8")

pbx = dest/"BetweenUs.xcodeproj/project.pbxproj"
replace(pbx, 'PRODUCT_BUNDLE_IDENTIFIER = "app.betweenus.offlinediary";',
        'PRODUCT_BUNDLE_IDENTIFIER = "app.betweenus.offlinediary.synctest";', 2)
replace(pbx, 'CURRENT_PROJECT_VERSION = "46";', 'CURRENT_PROJECT_VERSION = "47";', 2)
replace(pbx, 'INFOPLIST_KEY_CFBundleDisplayName = "伴侣";',
        'INFOPLIST_KEY_CFBundleDisplayName = "伴侣·直连测试";', 2)
replace(pbx, 'SWIFT_COMPILATION_MODE = "wholemodule";',
        'SWIFT_COMPILATION_MODE = "wholemodule";\n\t\t\t\tSWIFT_OPTIMIZATION_LEVEL = "-O";')
replace(dest/"BetweenUs.xcodeproj/xcshareddata/xcschemes/BetweenUs.xcscheme",
        '<LaunchAction buildConfiguration="Debug"', '<LaunchAction buildConfiguration="Release"')
names = {
    "zh-Hans": ("伴侣", "伴侣·直连测试"), "zh-Hant": ("伴侶", "伴侶·直連測試"),
    "en": ("Partner", "Partner Sync Test"), "ja": ("パートナー", "パートナー 同期テスト"),
    "ko": ("연인", "연인 동기화 테스트")
}
for locale, (before, after) in names.items():
    replace(dest/f"BetweenUs/{locale}.lproj/InfoPlist.strings",
            f'"CFBundleDisplayName" = "{before}";', f'"CFBundleDisplayName" = "{after}";')
PY
plutil -lint "$project/BetweenUs.xcodeproj/project.pbxproj" "$project"/BetweenUs/*.lproj/InfoPlist.strings
if $prepare; then
    echo "$project/BetweenUs.xcodeproj"
    exit 0
fi

# Select the newest stable Xcode with an iPhoneOS 26+ SDK without changing the system default.
developer="$(python3 - <<'PY'
from pathlib import Path
import os, subprocess
possible = []
for app in Path("/Applications").glob("Xcode*.app"):
    if "beta" in app.name.lower():
        continue
    developer = app/"Contents/Developer"
    check = subprocess.run(["xcrun", "--sdk", "iphoneos", "--show-sdk-version"],
                           env=dict(os.environ, DEVELOPER_DIR=str(developer)),
                           capture_output=True, text=True)
    if check.returncode == 0:
        version = tuple(map(int, check.stdout.strip().split(".")))
        if version >= (26,):
            possible.append((version, str(developer)))
if not possible:
    raise SystemExit("This build requires Xcode with an iPhoneOS 26 or newer SDK")
print(max(possible)[1])
PY
)"
export DEVELOPER_DIR="$developer"
xcodebuild -version
xcrun --sdk iphoneos --show-sdk-version
(cd "$work" && zip -q -r -X "$out/$name-Xcode.zip" "$name")
xcodebuild -quiet -project "$project/BetweenUs.xcodeproj" -scheme BetweenUs \
    -configuration Release -sdk iphoneos -destination 'generic/platform=iOS' \
    -derivedDataPath "$work/DerivedData" ARCHS=arm64 COMPILER_INDEX_STORE_ENABLE=NO \
    CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" build
app="$work/DerivedData/Build/Products/Release-iphoneos/BetweenUs.app"
[[ "$(plutil -extract CFBundleIdentifier raw "$app/Info.plist")" == app.betweenus.offlinediary.synctest ]]
[[ "$(plutil -extract CFBundleShortVersionString raw "$app/Info.plist")" == 2.7.8 ]]
[[ "$(plutil -extract CFBundleVersion raw "$app/Info.plist")" == 47 ]]
[[ ! -e "$app/embedded.mobileprovision" && ! -d "$app/_CodeSignature" ]]
[[ -s "$app/Translations.json" && -s "$app/Assets.car" && -s "$app/PrivacyInfo.xcprivacy" ]]
xcrun lipo "$app/BetweenUs" -verify_arch arm64
mkdir "$work/Payload"
mv "$app" "$work/Payload/"
(cd "$work" && zip -q -r -X -y "$out/$name-unsigned.ipa" Payload)
cd "$out"
unzip -tq "$name-unsigned.ipa"
unzip -tq "$name-Xcode.zip"
shasum -a 256 "$name-unsigned.ipa" "$name-Xcode.zip" | tee SHA256SUMS.txt
