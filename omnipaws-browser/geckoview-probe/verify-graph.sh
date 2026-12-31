#!/usr/bin/env bash
# Dependency graph and artifact ledger only. No source packaging or device work.
set -euo pipefail
cd "$(dirname "$0")"
: "${GRADLE_USER_HOME:?Use the separately prepared, verified offline Gradle 9.6 cache}"
: "${ANDROID_HOME:?Use officially installed Android SDK 37.2 and Build Tools 36.0.0}"
: "${JAVA_HOME:?Use full independently verified JDK 17+}"
command -v gradle >/dev/null
mkdir -p "${TMPDIR:-/tmp}"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cp -a gradle-check/. "$tmp/"
export ANDROID_USER_HOME="$tmp/android-user"
mkdir "$ANDROID_USER_HOME"
# Explicitly use the already-authorized SDK. No automatic downloads or changed lock state.
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > "$tmp/local.properties"
(cd "$tmp" && gradle --offline --no-daemon --console=plain --no-scan --max-workers=1 \
    -Pandroid.builder.sdkDownload=false :probe:auditRuntime) > "$tmp/graph.log"
grep -E '^(GRAPH|COMPONENT|ARTIFACT|ARTIFACT_COUNT)' "$tmp/graph.log" > "$tmp/actual-graph.tsv"
diff -u gradle-check/expected-graph.tsv "$tmp/actual-graph.tsv"
python3 -B verify-artifacts.py gradle-check/expected-graph.tsv "$GRADLE_USER_HOME/caches/modules-2/files-2.1"
printf 'GECKO_GRADLE_GRAPH_PASS pinned_configurations=2 source_packaging=NONE\n'
