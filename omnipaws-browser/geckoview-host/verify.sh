#!/usr/bin/env bash
# Source-only: pure host lifecycle tests and real pinned Android/GeckoView API compile.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
bash "$root/geckoview-backend/verify.sh"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
app="$root/app/src/main/java/app/omnipaws/browser"
mkdir -p "$tmp/pure" "$tmp/data" "$tmp/classes"
javac -source 17 -target 17 -d "$tmp/pure" "$app"/{Spaces,LocalTools}.java \
  "$root/geckoview-host/src/"{GeckoHostLifecycle,GeckoTranslationRequests,GeckoRouteGate,GeckoLobbyGate}.java "$root/geckoview-host/tests/"{GeckoHostLifecycleChecks,GeckoTranslationChecks,GeckoRouteGateChecks,GeckoLobbyChecks}.java
java -cp "$tmp/pure" app.omnipaws.browser.GeckoHostLifecycleChecks "$tmp/data"
java -cp "$tmp/pure" app.omnipaws.browser.GeckoTranslationChecks "$tmp/data"
java -cp "$tmp/pure" app.omnipaws.browser.GeckoRouteGateChecks
java -cp "$tmp/pure" app.omnipaws.browser.GeckoLobbyChecks "$tmp/data"
# Real local data-model regressions: grouping/default names and manual ledger/archive.
bash "$root/tests/run.sh"
bash "$root/tests/run-ledger.sh"
python3 -B "$root/geckoview-host/tests/check-lobby-wiring.py"
unzip -p "$GECKO_AAR" classes.jar > "$tmp/gecko.jar"
javac -source 17 -target 17 -cp "$ANDROID_37_2_JAR:$tmp/gecko.jar:$KOTLIN_STDLIB_JAR" -d "$tmp/classes" \
  "$app"/{Spaces,WebPolicy,Ui,ClockPanel,LocalTools,EmailNote,VaultKey,DeviceTranslation,PlatformGroup,Ledger,LedgerPanel}.java \
  "$root/geckoview-probe/src/GeckoProbeOwnership.java" "$root/geckoview-backend/src/"*.java \
  "$root/geckoview-host/src/"*.java
count=$(python3 -B "$root/geckoview-probe/check-classes.py" host "$tmp/classes")
echo "GECKO_HOST_API_PASS classes=$count packaging=NONE engine=NOT_RUN"
