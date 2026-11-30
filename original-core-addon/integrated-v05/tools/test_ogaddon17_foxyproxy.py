#!/usr/bin/env python3
"""Source guard only. Native proxy routing, persistence and guest traffic need E2E."""
from pathlib import Path
p=Path(__file__).resolve().parents[1]/"library/src/main/java/com/omnigate/integrated"
addon=(p/"GeckoTimezoneAddonUi.java").read_text()
settings=(p/"CompatSettingsActivity.java").read_text()
page=(p/"IsolatedGeckoBrowser.java").read_text()
home=(p/"OmniGateHomeActivity.java").read_text()
overlay=(p/"ClaudeFloatingOverlay.java").read_text()
assert 'FOX_ID="foxyproxy@eric.h.jung"' in addon
assert 'https://addons.mozilla.org/firefox/downloads/file/5198108/foxyproxy_standard-9.9.xpi' in addon
assert 'fox?FOX_XPI:SIGNED_XPI' in addon
assert '(fox?FOX_ID:ADDON_ID).equals(id)' in addon
assert 'newInstance(allow,Boolean.FALSE,Boolean.FALSE)' in addon
assert 'checkFoxBeforeInstall(a)' in addon
check=addon.split('private static void checkFoxBeforeInstall',1)[1].split('private static void offerFoxInstall',1)[0]
assert 'getMethod("list")' in check and 'FOX_ID.equals' in check
assert 'listAndManage(a,true);return;' in check
assert 'confirmPrivatePermission(a,addon,!allowed,true)' in addon
assert 'Boolean observed=privatePermission(updated,fox)' in addon
assert 'Boolean.valueOf(allow).equals(observed)' in addon
assert 'setAllowedInPrivateBrowsing",wc,boolean.class' in addon
assert 'popup?"content/popup.html":"content/options.html"' in addon
assert 'content/(options|popup)[.]html' in settings
assert 'GeckoVaultFormHint.disableSystemAutofill(browser)' in settings
assert 'GeckoTimezoneAddonUi.showCatalog(this)' in home
assert 'GeckoTimezoneAddonUi.showGuestPermissions(host)' in page
assert 'usePrivateMode",boolean.class).invoke(builder,true)' in page
for source in (page,overlay):
    assert 'FOX_XPI' not in source
    assert 'GeckoRuntime.create(' not in source
for forbidden in ('clearData(', 'getCookies(', 'setProxyOverride(', 'GeckoRuntime.create(', 'remoteDebuggingEnabled('):
    assert forbidden not in addon
picker=(p/"GeckoAddonChoicePrompts.java").read_text()
assert 'getSharedPreferences("og_fox_settings_context_v1",Context.MODE_PRIVATE)' in settings
assert 'if(AccountBrowserSlots.validContextId(id))return id;' in settings
assert 'putString("context_id",id).commit()' in settings
assert 'foxOptions?sharedFoxSettingsContext():AccountBrowserSlots.newContextId()' in settings
assert 'GeckoAddonChoicePrompts.install(this,session,timezoneAddonChoiceDialog,foxOptions)' in settings
assert 'c.getField("selected").getBoolean(v)' in picker
assert 'row.selected?"✓  ":""' in picker
assert 'list.setSelection(i)' in picker
assert 'Tab Proxy 仅用于当前标签' in settings
assert '选择全局代理模式（非临时标签）' in addon
print("OGADDON17_SETTINGS_CONTEXT_AND_SELECTED_STATE_SOURCE=PASS")
print("OGADDON17_SINGLE_RUNTIME_AND_CONSENT_SOURCE=PASS")
print("OGADDON17_GUEST_PERMISSION_SOURCE=PASS")
print("OGADDON17_SIGNED_INSTALL_PROXY_AND_RESTART_E2E=NOT_TESTED")
