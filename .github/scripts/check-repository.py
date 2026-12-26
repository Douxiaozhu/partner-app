"""Check the paired client metadata and repository links without network access."""
from pathlib import Path
import re
import subprocess
from urllib.parse import unquote, urlsplit


ROOT = Path(__file__).resolve().parents[2]


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


def require(ok, problem):
    if not ok:
        raise SystemExit(problem)


def value(text, pattern, count=1):
    matches = re.findall(pattern, text, flags=re.MULTILINE)
    require(len(matches) == count and len(set(matches)) == 1,
            f"Missing or inconsistent build setting matching {pattern}")
    return matches[0]


gradle = read("android/app/build.gradle")
xcode = read("ios/BetweenUs.xcodeproj/project.pbxproj")
packaging = read("ios/Checks/build-sync-test.sh")
version = value(gradle, r"^\s*versionName '(\d+\.\d+\.\d+)-preview'\s*$")
android = value(gradle, r"^\s*versionCode (\d+)\s*$")
ios = value(xcode, r'CURRENT_PROJECT_VERSION = "(\d+)";', 2)
require(value(xcode, r'MARKETING_VERSION = "([\d.]+)";', 2) == version,
        "iPhone and Android versions disagree")
require(value(packaging, r"^version=([\d.]+)$") == version
        and value(packaging, r"^build=(\d+)$") == ios, "Stale iPhone packaging script")
require(value(xcode, r'PRODUCT_BUNDLE_IDENTIFIER = "([^"]+)";', 2)
        == "app.betweenus.offlinediary", "Check the original iPhone application ID")
for platform, build in (("ios", ios), ("android", android)):
    notes = f"{platform}/RELEASE-{version}.md"
    heading = read(notes).splitlines()[0]
    require(version in heading and f"（{build}）" in heading, f"Check build number in {notes}")
    for path in ["README.md", "CHANGELOG.md"]:
        require(notes in read(path), f"Missing {notes} link in {path}")
print(f"PASS Partner {version} · iPhone {ios} · Android {android}")

# Check tracked files, including images embedded with HTML in the README.
tracked = set(subprocess.check_output(["git", "ls-files", "-z"], cwd=ROOT)
              .decode("utf-8").split("\0"))
require(read("ios/BetweenUs/PartnerQAInvite.txt") == "disabled\n"
        and "android/app/src/main/assets/PartnerQAInvite.txt" not in tracked,
        "Internal chat credentials must stay out of public builds")
print("PASS internal chat credentials excluded")
docs = sorted(path for path in tracked if path.endswith(".md"))
for path in docs:
    source = read(path)
    targets = re.findall(r'\]\(([^\s)]+)\)|<img\s[^>]*?src="([^"]+)"', source)
    for link, image in targets:
        url = urlsplit(link or image)
        if url.scheme or url.netloc or not url.path:
            continue
        base = ROOT if url.path.startswith("/") else (ROOT / path).parent
        resolved = (base / unquote(url.path.lstrip("/"))).resolve()
        relative = resolved.relative_to(ROOT).as_posix()
        require(resolved.exists() and (relative in tracked or resolved.is_dir()),
                f"Missing local link in {path} → {url.path}")
print(f"PASS local links and image paths in {len(docs)} Markdown files")
