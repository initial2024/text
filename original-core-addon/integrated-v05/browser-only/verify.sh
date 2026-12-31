#!/usr/bin/env bash
# Run the integrated Q suite separately. This profile creates no Android archives.
set -euo pipefail
unset PYTHONOPTIMIZE
export PYTHONDONTWRITEBYTECODE=1
here=$(cd "$(dirname "$0")" && pwd -P)
tools=$here/../tools/account-isolation-tests
deps=$(cd "${1:?provide the verified local SDK/Maven input directory}" && pwd -P)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
opts="-Xmx768m -XX:ActiveProcessorCount=2 -XX:+UseSerialGC -XX:TieredStopAtLevel=1"
python3 -B "$tools/release_preflight.py" --deps "$deps"
gradle --project-cache-dir "$tmp/cache" --offline --no-daemon --console=plain --no-scan --max-workers=1 \
  -Pandroid.builder.sdkDownload=false "-Dorg.gradle.jvmargs=$opts -Dfile.encoding=UTF-8" \
  -p "$here" -I "$here/graph.gradle" :browser:stageBrowserSources :browser:dependencies \
  | tee "$tmp/graph.log"
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} $opts"
bash "$tools/compile-sdk.sh" "$deps" "$tmp" browser-only
python3 -B "$here/test_browser.py" "$tmp/main"
python3 -B "$here/lifecycle_test.py" "$tmp/main" "$deps/android.jar"
python3 -B "$here/translation_check.py" "$tmp" "$deps" "$tmp/graph.log"
echo 'BROWSER_SOURCE_PASS APK=NOT_BUILT ANDROID=NOT_TESTED MODEL=NOT_TESTED'
