#!/usr/bin/env bash
# Source-only verification. Requires an offline Gradle cache, SDK 35 and Build Tools 35.0.0.
set -euo pipefail
unset PYTHONOPTIMIZE
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
: "${sdk:?Set ANDROID_HOME to the verified Android SDK}"
aapt="$sdk/build-tools/35.0.0/aapt2"
test -x "$aapt"
test -f "$sdk/platforms/android-35/android.jar"
bash tests/run.sh
bash tests/run-privacy.sh
bash tests/run-registry-cost.sh
gradle --offline --no-daemon --console=plain --no-scan --max-workers=1 \
    --dependency-verification strict -Pandroid.builder.sdkDownload=false \
    "-Pandroid.aapt2FromMavenOverride=$aapt" \
    :app:verifyBrowserGraph :app:compileReleaseJavaWithJavac
python3 -B tests/inspect_release.py
