#!/usr/bin/env bash
# Optional ordinary-browser backend: real API compile and pure JVM state checks, no runtime.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
: "${GECKO_AAR:?Set verified GeckoView arm64 162.0.2 AAR}"
: "${ANDROID_37_2_JAR:?Set verified SDK37.2 android.jar}"
: "${KOTLIN_STDLIB_JAR:?Set verified Kotlin stdlib 2.4.21 jar}"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/pure" "$tmp/api" "$tmp/data"
# Reuse complete pinned-input/ABI/CRC gate and synthetic initial probe checks.
bash "$root/geckoview-probe/verify.sh"
python3 -B - "$GECKO_AAR" "$tmp" <<'PY'
import hashlib,pathlib,sys,zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    jar=z.read('classes.jar')
    if hashlib.sha256(jar).hexdigest()!='0763dc373562e14371fd2b1b40233272eb8d834f09de0e25a18ac396c7cb0bd1':
        raise SystemExit('Gecko classes digest mismatch')
    pathlib.Path(sys.argv[2], 'gecko-classes.jar').write_bytes(jar)
PY
src="$root/app/src/main/java/app/omnipaws/browser"
javac -proc:none -encoding UTF-8 -source 17 -target 17 -d "$tmp/pure" "$src"/{Spaces,WebPolicy}.java \
    "$root/geckoview-probe/src/GeckoProbeOwnership.java" "$root/geckoview-backend/src/"{GeckoBrowserState,GeckoDownloadGate,GeckoPermissionSnapshot,GeckoEntryState,GeckoLoadFeedback}.java \
    "$root/geckoview-backend/tests/"{GeckoBrowserChecks,GeckoPermissionSnapshotChecks,GeckoLoadFeedbackChecks}.java
java -Xmx48m -cp "$tmp/pure" app.omnipaws.browser.GeckoBrowserChecks "$tmp/data"
java -Xmx48m -cp "$tmp/pure" app.omnipaws.browser.GeckoPermissionSnapshotChecks "$tmp/data"
java -Xmx48m -cp "$tmp/pure" app.omnipaws.browser.GeckoLoadFeedbackChecks "$tmp/data"
javac -proc:none -encoding UTF-8 -source 17 -target 17 \
    -cp "$ANDROID_37_2_JAR:$tmp/gecko-classes.jar:$KOTLIN_STDLIB_JAR:$tmp/pure" \
    -d "$tmp/api" "$root/geckoview-backend/src/GeckoBrowserBackend.java"
count=$(find "$tmp/api" -type f -name '*.class' | wc -l)
[ "$count" = 10 ]
printf 'GECKO_BROWSER_API_PASS classes=%s packaging=NONE engine=NOT_RUN\n' "$count"
