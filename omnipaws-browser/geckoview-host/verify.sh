#!/usr/bin/env bash
# Source-only: pure host lifecycle tests and real pinned Android/GeckoView API compile.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
bash "$root/geckoview-backend/verify.sh"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
app="$root/app/src/main/java/app/omnipaws/browser"
mkdir -p "$tmp/pure" "$tmp/data" "$tmp/classes"
javac -source 17 -target 17 -d "$tmp/pure" "$app"/{Spaces,LocalTools,WebPolicy,DownloadStore,ExportOutcome,PlatformGroup}.java \
  "$root/geckoview-host/src/"{GeckoHostLifecycle,GeckoTranslationRequests,GeckoRouteGate,GeckoLobbyGate,GeckoPrivateDownload,GeckoExportPlan,GeckoFileExport,GeckoHomePage,GeckoToolGate}.java "$root/geckoview-backend/src/"{GeckoBrowserState,GeckoDownloadGate,GeckoPermissionSnapshot,GeckoEntryState,GeckoLoadFeedback}.java "$root/geckoview-probe/src/GeckoProbeOwnership.java" "$root/geckoview-host/tests/"{GeckoHostLifecycleChecks,GeckoTranslationChecks,GeckoRouteGateChecks,GeckoLobbyChecks,GeckoDownloadChecks,GeckoFileExportChecks,GeckoEntryChecks,GeckoHomePageChecks,GeckoToolGateChecks}.java
java -cp "$tmp/pure" app.omnipaws.browser.GeckoHostLifecycleChecks "$tmp/data"
java -cp "$tmp/pure" app.omnipaws.browser.GeckoTranslationChecks "$tmp/data"
java -cp "$tmp/pure" app.omnipaws.browser.GeckoRouteGateChecks
java -cp "$tmp/pure" app.omnipaws.browser.GeckoLobbyChecks "$tmp/data"
java -cp "$tmp/pure" app.omnipaws.browser.GeckoDownloadChecks "$tmp/data"
java -cp "$tmp/pure" app.omnipaws.browser.GeckoFileExportChecks "$tmp/data"
java -cp "$tmp/pure" app.omnipaws.browser.GeckoEntryChecks "$tmp/data"
java -cp "$tmp/pure" app.omnipaws.browser.GeckoHomePageChecks "$tmp/data"
java -cp "$tmp/pure" app.omnipaws.browser.GeckoToolGateChecks
# Real local data-model regressions: grouping/default names and manual ledger/archive.
bash "$root/tests/run.sh"
bash "$root/tests/run-ledger.sh"
bash "$root/tests/run-files.sh"
python3 -B "$root/geckoview-host/tests/check-lobby-wiring.py"
python3 -B "$root/geckoview-host/tests/check-download-wiring.py"
python3 -B "$root/geckoview-host/tests/check-permission-wiring.py"
python3 -B "$root/geckoview-host/tests/check-export-wiring.py"
python3 -B "$root/geckoview-host/tests/check-home-wiring.py"
python3 -B "$root/geckoview-host/tests/check-view-ux.py"
python3 -B "$root/geckoview-host/tests/check-entry-wiring.py" "$(dirname "$ANDROID_37_2_JAR")/data/api-versions.xml"
unzip -p "$GECKO_AAR" classes.jar > "$tmp/gecko.jar"
python3 -B "$root/geckoview-host/tests/check-prepared-project.py"
python3 -B "$root/geckoview-host/prepare-project.py" prepare "$tmp/project"
javac -source 17 -target 17 -cp "$ANDROID_37_2_JAR:$tmp/gecko.jar:$KOTLIN_STDLIB_JAR" -d "$tmp/classes" \
  "$tmp/project/probe/src/main/java/app/omnipaws/browser/"*.java
count=$(python3 -B "$root/geckoview-probe/check-classes.py" host "$tmp/classes")
echo "GECKO_HOST_API_PASS classes=$count packaging=NONE engine=NOT_RUN"
