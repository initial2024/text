#!/usr/bin/env python3
"""Source regression checks, not Android routing or actual UI E2E."""
from pathlib import Path
p=Path(__file__).resolve().parents[1]/"library/src/main/java/com/omnigate/integrated"
a=(p/"GeckoTimezoneAddonUi.java").read_text()
h=(p/"OmniGateHomeActivity.java").read_text()
s=(p/"CompatSettingsActivity.java").read_text()
b=(p/"IsolatedGeckoBrowser.java").read_text()
o=(p/"ClaudeFloatingOverlay.java").read_text()
assert 'listAndManage(a,true,options?2:1)' in a
assert 'if(quick!=0){openFoxPage(a,addon,quick==1);return;}' in a
assert 'if(fox&&quick!=0&&data instanceof List)' in a
assert 'if(a.isDestroyed()||a.isFinishing())return;' in a
assert 'fox?FOX_ID:ADDON_ID' in a
assert 'GeckoTimezoneAddonUi.quickFox(this,false)' in h
assert 'GeckoTimezoneAddonUi.quickFox(this,true)' in s
assert 'foxShortcut.setOnClickListener(v->GeckoTimezoneAddonUi.quickFox(host,false))' in b
assert 'foxShortcut.setOnLongClickListener(v->{GeckoTimezoneAddonUi.quickFox(host,true)' in b
assert b.count('case 14:GeckoTimezoneAddonUi.quickFox(host,false);return true;')==2
assert 'if(item.getItemId()==115)' in o
assert 'GeckoTimezoneAddonUi.quickFox(host,false)' in o
assert 'foxOptions?sharedFoxSettingsContext():AccountBrowserSlots.newContextId()' in s
print("OGADDON19_QUICK_MODE_OPTIONS_AND_GUEST_ENTRY_SOURCE=PASS")
print("OGADDON19_ANDROID_SHORTCUT_E2E=NOT_TESTED")
