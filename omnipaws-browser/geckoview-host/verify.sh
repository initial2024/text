#!/usr/bin/env bash
# Source-only: pure host lifecycle tests and real pinned Android/GeckoView API compile.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
bash "$root/geckoview-backend/verify.sh"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
app="$root/app/src/main/java/app/omnipaws/browser"
mkdir -p "$tmp/pure" "$tmp/data" "$tmp/classes"
javac -source 17 -target 17 -d "$tmp/pure" "$app/Spaces.java" \
  "$root/geckoview-host/src/GeckoHostLifecycle.java" "$root/geckoview-host/tests/GeckoHostLifecycleChecks.java"
java -cp "$tmp/pure" app.omnipaws.browser.GeckoHostLifecycleChecks "$tmp/data"
unzip -p "$GECKO_AAR" classes.jar > "$tmp/gecko.jar"
javac -source 17 -target 17 -cp "$ANDROID_37_2_JAR:$tmp/gecko.jar:$KOTLIN_STDLIB_JAR" -d "$tmp/classes" \
  "$app"/{Spaces,WebPolicy,Ui,ClockPanel,LocalTools,EmailNote,VaultKey}.java \
  "$root/geckoview-probe/src/GeckoProbeOwnership.java" "$root/geckoview-backend/src/"*.java \
  "$root/geckoview-host/src/"*.java
count=$(find "$tmp/classes" -type f -name '*.class' | wc -l)
[ "$count" -eq 38 ]
echo "GECKO_HOST_API_PASS classes=$count packaging=NONE engine=NOT_RUN"
