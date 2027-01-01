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
java -cp "$tmp" com.omnigate.integrated.LegacyBoundaryProbe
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
home=(root/'OmniGateHomeActivity.java').read_text()
quick=(root/'AccountQuickSettings.java').read_text()
meta=(root/'AccountMetadataStore.java').read_text()
convenience=browse.split('static void show(Activity host,String provider){',1)[1].split('static void show(Activity host,String provider,int slot){',1)[0]
assert 'AccountBrowserStore.selectedForOpen(host,provider)' in convenience
assert 'AccountBrowserStore.selected(host,provider)' not in convenience
assert convenience.index('return;') < convenience.index('show(host,provider,slot);')
guard=store.split('static synchronized int selectedForOpen',1)[1].split('static synchronized void select',1)[0]
assert 'saved_selection_missing' in guard and 'used.contains(owner)' in guard
assert 'saved_selection_invalid' in guard and '.edit()' not in guard
assert home.index('button(browser,"打开网页 · 账号 / 访客"') < home.index('Button browserHelp=')
assert home.count('今天想去哪里？')==1 and home.count('选择你的账号空间，或开启一次临时访客。')==1
assert 'browserHelpBody.setVisibility(View.GONE)' in home
assert 'browserHelpBody.setVisibility(expand?View.VISIBLE:View.GONE)' in home
assert 'advancedBody.setVisibility(View.GONE)' in home
assert 'if(which==16)emailNote(a,provider,slot,owner);' in quick
assert 'if(which==14)LocalPasswordCenter.launch(a,provider,slot);' in quick
assert 'if(which==15)GeckoScopedPermissionGate.offerReset(a,provider,slot);' in quick
assert 'dialog.setOnDismissListener(ignored->input.discard())' in quick
assert 'hasWindowFocus()' in quick and 'FLAG_SECURE' in quick
assert 'AccountInput.sensitiveClip("邮箱备注",value)' in quick
assert 'AccountMetadataStore.emailNote(a,provider,slot,owner)' in quick
assert meta.count('synchronized(AccountBrowserStore.class)')>=2
assert 'AccountBrowserStore.owns(c,provider,slot,owner)' in meta
assert 'owner.equals(record.substring(0,split))' in meta
assert 'AccountBrowserStore.selectedForDisplay(host,provider)' in browse
assert 'AccountBrowserStore.selectedForDisplay(this,last)' in home and '上次账号未确认' in home
print("LEGACY MANUAL EMAIL / SELECTION / HELP STRUCTURE PASS checks=22")
email=quick.split('private static void emailNote(',1)[1].split('private static void toggleFoldMemory',1)[0]
assert email.index('if(!dialog.isShowing()||a.isFinishing()||a.isDestroyed()') < email.index('input.setText(opened)')
assert email.index('FLAG_SECURE') < email.index('opened=AccountMetadataStore.emailNote')
assert 'AccountMetadataStore.replaceEmailNote(a,provider,slot,owner,opened,input.getText().toString())' in email
copy=email.split('dialog.getButton(AlertDialog.BUTTON_NEUTRAL)',1)[1]
assert copy.index('synchronized(AccountBrowserStore.class)') < copy.rindex('!emailDialogCurrent(') < copy.index('confirmedEmailNote(a,provider,slot,owner,opened)') < copy.index('clipboard.setPrimaryClip(')
assert 'input.getText()' not in copy and email.count('setPrimaryClip(')==1
print("LEGACY EMAIL DIALOG SOURCE PASS checks=5")

PY
