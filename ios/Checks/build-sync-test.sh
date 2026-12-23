#!/bin/bash
# Run from a checkout. --prepare-only needs the command line tools, not a signing team.
set -euo pipefail
prepare=false
upgrade=false
while [[ $# -gt 0 ]]; do
    case "$1" in
        --prepare-only) prepare=true ;;
        --upgrade) upgrade=true ;;
        *) break ;;
    esac
    shift
done
if [[ $# != 1 || -z "$1" || -e "$1" ]]; then
    echo "Usage: bash ios/Checks/build-sync-test.sh [--upgrade] [--prepare-only] NEW_DIRECTORY" >&2
    exit 2
fi
root="$(cd "$(dirname "$0")/../.." && pwd)"
mkdir "$1"
out="$(cd "$1" && pwd)"
version=2.7.12
build=51
if $upgrade; then
    name="Partner-iPhone-$version-upgrade"
    identifier=app.betweenus.offlinediary
    label="伴侣"
else
    name="Partner-iPhone-$version-sync.1"
    identifier=app.betweenus.offlinediary.synctest
    label="伴侣·直连测试"
fi
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
project="$work/$name"
if $prepare; then project="$out"; fi

# Copy just the tracked app and project files. Keep the live source and Xcode user data separate.
cd "$root/ios"
python3 - "$project" "$upgrade" "$version" "$build" <<'PY'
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
settings = pbx.read_text(encoding="utf-8")
for key, value in {"MARKETING_VERSION":sys.argv[3], "CURRENT_PROJECT_VERSION":sys.argv[4],
                   "PRODUCT_BUNDLE_IDENTIFIER":"app.betweenus.offlinediary",
                   "INFOPLIST_KEY_CFBundleDisplayName":"伴侣"}.items():
    if settings.count(f'{key} = "{value}";') != 2:
        raise SystemExit(f"Unexpected original {key} in project")
if "DEVELOPMENT_TEAM =" in settings or "PROVISIONING_PROFILE" in settings:
    raise SystemExit("Do not package personal signing settings")
replace(pbx, 'SWIFT_COMPILATION_MODE = "wholemodule";',
        'SWIFT_COMPILATION_MODE = "wholemodule";\n\t\t\t\tSWIFT_OPTIMIZATION_LEVEL = "-O";')
replace(dest/"BetweenUs.xcodeproj/xcshareddata/xcschemes/BetweenUs.xcscheme",
        '<LaunchAction buildConfiguration="Debug"', '<LaunchAction buildConfiguration="Release"')
# For an in-place upgrade keep the original identity, display names and executable.
if sys.argv[2] == "true":
    sys.exit(0)
replace(pbx, 'PRODUCT_BUNDLE_IDENTIFIER = "app.betweenus.offlinediary";',
        'PRODUCT_BUNDLE_IDENTIFIER = "app.betweenus.offlinediary.synctest";', 2)
replace(pbx, 'INFOPLIST_KEY_CFBundleDisplayName = "伴侣";',
        'INFOPLIST_KEY_CFBundleDisplayName = "伴侣·直连测试";', 2)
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
[[ "$(plutil -extract CFBundleIdentifier raw "$app/Info.plist")" == "$identifier" ]]
[[ "$(plutil -extract CFBundleDisplayName raw "$app/Info.plist")" == "$label" ]]
[[ "$(plutil -extract CFBundleShortVersionString raw "$app/Info.plist")" == "$version" ]]
[[ "$(plutil -extract CFBundleVersion raw "$app/Info.plist")" == "$build" ]]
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
