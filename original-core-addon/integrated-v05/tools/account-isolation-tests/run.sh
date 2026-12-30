#!/usr/bin/env bash
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
cd "${1:-$here/../../../..}"
base=original-core-addon/integrated-v05
src=$base/library/src/main/java/com/omnigate/integrated
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
tests=(AccountBrowserSlots AccountQuickSwitchRows SitePlaybackPolicy GeckoDownloadResponsePolicy BrowserViewport LocalPasswordAdvice MainAccountRoutePolicy ProviderRiskScopes RelayActiveRequestIds RelayConnectionEpoch RelayReplySendGate RelaySseCompletionGate UpstreamRiskCircuit)
files=("$here"/src/*.java)
for n in "${tests[@]}"; do files+=("$src/$n.java" "$base/relay-tests/${n}Test.java"); done
for n in OverlayAttachmentDraft MainAccountTargetStore MainAccountRequestGuard NativeGeckoContextInspector RelayQueuePacer RelayRequestLimiter AccountInput GeckoWindowScope GeckoAccountNavigationGuard GeckoEmptyLoginStorage LocalContextEstimator LocalContextLedger BrowserSessionOwner GeckoLiveWindowHandoff GeckoBrowserTransfers GeckoDownloadManagerActivity GeckoAccountIsolationAudit AccountBrowserStore AccountClockFormat SlidingHourAcknowledgements VoluntaryAccountBudget AccountMetadataStore AccountStorageCleaner GeckoBrowserDownloads GeckoUploadStaging GuestFileLease; do files+=("$src/$n.java"); done
files+=("$base/relay-tests/RelayResourceBoundsTest.java")
javac -proc:none -encoding UTF-8 -d "$tmp" "${files[@]}"
for n in "${tests[@]}"; do java -cp "$tmp" com.omnigate.integrated."${n}Test"; done
java -cp "$tmp" com.omnigate.integrated.RelayResourceBoundsTest
for phase in registry live restart; do
 java -Dtest.root="$tmp" -cp "$tmp" com.omnigate.integrated.SpaceTest "$phase"
done
java -Dtest.root="$tmp" -cp "$tmp" com.omnigate.integrated.ScopeTest
java -Dtest.root="$tmp" -cp "$tmp" com.omnigate.integrated.WindowScopeTest
java -Dtest.root="$tmp" -cp "$tmp" com.omnigate.integrated.R5Test
java -Dtest.root="$tmp" -cp "$tmp" com.omnigate.integrated.R51Test
java -Dtest.root="$tmp" -cp "$tmp" com.omnigate.integrated.R52ProcessTest
java -cp "$tmp" ParseChanged "$here/changed.txt" "$src"
unset PYTHONOPTIMIZE
python3 -B "$base/tools/test_dex_integrity.py"
python3 -B "$here/test_dex_preflight.py"
python3 -B "$here/test_loading_callbacks.py"
python3 -B "$here/test_package_sizes.py"
python3 "$base/tools/test_live_gecko_window_handoff.py"
python3 "$base/tools/test_omnipaws_gecko_permission_roundtrip.py"
python3 "$base/tools/test_ogmem01_storage_safety.py"
python3 "$base/tools/test_ogcontext01_opt_in_and_clipboard.py"
count=0
contracts=(
  "original-core-addon/integrated-v05/tools/test_ogtz07_activity_ime.py"
  "original-core-addon/integrated-v05/tools/test_ogime08_overlay_ime.py"
  "original-core-addon/integrated-v05/tools/test_ogspace10_overlay.py"
  "original-core-addon/integrated-v05/tools/test_ogui11_vault.py"
  "original-core-addon/integrated-v05/tools/test_ogdownload14_native_fill.py"
  "original-core-addon/integrated-v05/tools/test_ogvault15_native_consent.py"
  "original-core-addon/integrated-v05/tools/test_ogvault16_ui.py"
  "original-core-addon/integrated-v05/tools/test_ogtz10_guest_progress.py"
  "original-core-addon/integrated-v05/tools/test_ogaddon17_foxyproxy.py"
  "original-core-addon/integrated-v05/tools/test_ogaddon19_shortcut.py"
  "original-core-addon/integrated-v05/tools/test_ogaddon20_proxy_diagnostics.py"
  "original-core-addon/integrated-v05/tools/test_omnipaws_site_permissions_guest.py"
  "original-core-addon/integrated-v05/tools/test_omnipaws_compact_viewport.py"
)
for t in "${contracts[@]}"; do
 python3 "$t"
 count=$((count+1))
done
test "$count" = 13
echo "SOURCE_CHECKS PASS scripts=$count"
python3 - "$src" <<'PY'
from pathlib import Path
import sys
root=Path(sys.argv[1])
store=(root/'AccountBrowserStore.java').read_text()
ui=(root/'AccountManagerUi.java').read_text()
browse=(root/'IsolatedGeckoBrowser.java').read_text()
assert 'if(n>=AccountBrowserSlots.MAX_SLOTS)' in store and 'assertUniqueOwner(p,provider,n,id)' in store
assert '.putInt(provider+".count",n+1)' in store and '.putString(key,id).commit()' in store
assert 'if(list.size()!=1)' in ui and 'if(!phrase.equals(typed.getText().toString().trim()))' in ui
assert 'host,only.provider,only.slot,expected,full' in ui
assert 'AccountBrowserStore.restoreRegistration(host,provider,slot,prior)' in ui
opening=browse.split('private void open(int index){',1)[1]
assert opening.index('AccountBrowserStore.savedContextId') < opening.index('releaseSession();')
assert 'try{renderLocalBudget();}' in browse
print("R2 UI source checks PASS")
PY
