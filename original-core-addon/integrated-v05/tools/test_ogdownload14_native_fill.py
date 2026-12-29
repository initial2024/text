#!/usr/bin/env python3
from pathlib import Path
p=Path(__file__).resolve().parents[1]/"library/src/main/java/com/omnigate/integrated"
d=(p/"GeckoBrowserDownloads.java").read_text()
n=(p/"GeckoNewPasswordFill.java").read_text()
b=(p/"IsolatedGeckoBrowser.java").read_text()
t=(p/"GeckoBrowserTransfers.java").read_text()
assert "GeckoDownloadResponsePolicy.reject(status,source,body!=null)" in d
assert d.index("if(args[0]!=session||!owner.getAsBoolean()")<d.index("GeckoDownloadResponsePolicy.reject")
assert "GeckoDownloadApprovalActivity.class" in d
assert "getNoBackupFilesDir()" in d
for required in ("getAutofillSession","getFocused","getDomain","getHint","getAttribute","new-password",
    "isVisible","now.node!=original.node","now.id!=original.id","now.structure!=original.structure",
    "origin.equals(LocalPasswordCenter.origin(domain))","owner.getAsBoolean()",
    'getMethod("autofill",SparseArray.class)'):
    assert required in n, required
for forbidden in ('getValue','evaluateJavascript','ClipboardManager','onLoginFetch','getCookies','getPassword'):
    assert forbidden not in n, forbidden
assert "passwordPageEpoch==epoch" in b and b.count("id.equals(verifiedPageOwner(owner,slot))")==2
assert "id.equals(verifiedPageOwner(created,index))" in b
owner=b.split("private String verifiedPageOwner(",1)[1].split("private void showDownloads()",1)[0]
assert "AccountBrowserStore.savedContextId(host,provider,slot)" in owner and "GeckoLiveWindowHandoff.verify(page,id)" in owner
assert "session!=page" in owner and "selected!=slot" in owner and "!ownsLiveSession(page)" in owner
assert '"onLoginSave".equals(callback)' in t and '"onLoginSelect".equals(callback)' in t
print("OGDOWNLOAD14_OWNER_AND_APPROVAL_SOURCE=PASS")
print("OGVAULT14_NATIVE_FORM_GATE_SOURCE=PASS")
print("OGVAULT14_SAVED_PASSWORD_FILL_DEVICE_E2E=NOT_TESTED")
print("OGVAULT14_ANDROID_REAL_FORM_AND_BLOB=NOT_TESTED")
