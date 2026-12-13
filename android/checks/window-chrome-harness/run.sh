#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
dir=checks/window-chrome-harness
sources=(app/src/main/java/app/betweenus/diary/WindowChrome.java "$dir"/WindowChromeTest.java "$dir"/android/os/*.java "$dir"/android/view/*.java)
if [[ -n "${ECJ_JAR:-}" ]]; then
    java -jar "$ECJ_JAR" -source 8 -target 8 -proc:none -d "$tmp" "${sources[@]}"
else
    javac -encoding UTF-8 --release 8 -d "$tmp" "${sources[@]}"
fi
java -cp "$tmp" app.betweenus.diary.WindowChromeTest
