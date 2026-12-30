#!/usr/bin/env bash
# Opt-in for the offline dependency report and standalone SDK/JVM test only.
set -euo pipefail
if [[ $# -ne 1 || ! -d "$1" ]]; then
    echo "Usage: bash run-low-memory.sh LOCAL_DEPS_DIRECTORY" >&2
    exit 2
fi
here=$(cd "$(dirname "$0")" && pwd -P)
module=$(cd "$here/../.." && pwd -P)
deps=$(cd "$1" && pwd -P)
options="-Xmx768m -XX:ActiveProcessorCount=2 -XX:+UseSerialGC -XX:TieredStopAtLevel=1"
python3 -B "$here/release_preflight.py" --deps "$deps"
project_cache=$(mktemp -d)
trap 'rm -rf "$project_cache"' EXIT
gradle --project-cache-dir "$project_cache" --offline --no-daemon --console=plain --no-scan --max-workers=1 \
  -Pandroid.builder.sdkDownload=false "-Dorg.gradle.jvmargs=$options -Dfile.encoding=UTF-8" \
  -p "$module" -I "$here/gradle_preflight.gradle" \
  :library:dependencies :offline-translation:dependencies
JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} $options" bash "$here/run-transport.sh" "$deps"
