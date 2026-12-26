#!/usr/bin/env bash
# Used by the Ubuntu JVM tests and the macOS Swift/Java round trips.
set -euo pipefail
: "${RUNNER_TEMP:?}" "${GITHUB_ENV:?}" "${GITHUB_PATH:?}"
if [[ "$RUNNER_OS" == macOS ]]; then
  jdk="$(/usr/libexec/java_home -v 17)"
else
  jdk="${JAVA_HOME_17_X64:?}"
fi
"$jdk/bin/javac" -version
jar="$RUNNER_TEMP/json-20240303.jar"
# Shared runners can hit the Central CDN's HTTP 429 limit. Change only
# the download origin on failure. A checksum mismatch always stops the job.
download_test_jar() {
  curl --fail --show-error --silent --location --proto '=https' --proto-redir '=https' \
    --connect-timeout 10 --max-time 45 --max-filesize 1048576 --retry 1 \
    "$1/org/json/json/20240303/json-20240303.jar" -o "$jar"
}
if ! download_test_jar https://repo.maven.apache.org/maven2; then
  echo 'Retrying the pinned JSON-java download on the Google-hosted Central mirror.' >&2
  download_test_jar https://maven-central.storage-download.googleapis.com/maven2
fi
printf '%s  %s\n' 3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed "$jar" | shasum -a 256 -c -
printf 'JAVA_HOME=%s\nORG_JSON_JAR=%s\n' "$jdk" "$jar" >> "$GITHUB_ENV"
printf '%s/bin\n' "$jdk" >> "$GITHUB_PATH"
