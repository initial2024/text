#!/usr/bin/env python3
"""Native integration source contracts. No account, site, VPN or device access."""
from pathlib import Path
root = Path(__file__).resolve().parents[1] / 'library/src/main/java/com/omnigate/integrated'
perm = (root / 'GeckoPlaybackPermissions.java').read_text()
gate = (root / 'GeckoScopedPermissionGate.java').read_text()
account = (root / 'AccountBrowserStore.java').read_text()
browser = (root / 'IsolatedGeckoBrowser.java').read_text()
overlay = (root / 'ClaudeFloatingOverlay.java').read_text()
settings = (root / 'AccountQuickSettings.java').read_text()
files = (root / 'GeckoDownloadManagerActivity.java').read_text()
approval = (root / 'GeckoDownloadApprovalActivity.java').read_text()
upload = (root / 'GeckoUploadStaging.java').read_text()
assert 'scope.origin.equals(pageOrigin)' in perm and 'scope.equals(engine.scope(p, false))' in perm
assert 'scope.equals(e.scope(p, false))' in perm and 'e.clear(storage, p)' in perm
assert 'setPermission", content, int.class' in perm and 'invoke(storage, permission, ask)' in perm
revoke = perm.split('private static void revoke(', 1)[1]
assert 'owns(a, provider, slot, scope.profile)' in revoke and 'getPermissions' in revoke
for forbidden in ('clearData', 'closeCurrentPage', 'clearWholeContext', 'getSharedPreferences',
                  'requestPermissions(', 'setPrivateBrowsingPermanentPermission'):
    assert forbidden not in perm
saved = account.split('static synchronized String savedContextId', 1)[1].split('static synchronized String contextId', 1)[0]
assert 'assertUniqueOwner' in saved and 'newContextId' not in saved
assert '"onAndroidPermissionsRequest"' in gate and 'getMethod("reject")' in gate
assert '"onMediaPermissionRequest"' in gate and 'reject(args[4])' in gate
assert '.setNegativeButton("不记住", (d,w) -> complete(token, engine.ask))' in perm
assert 'GeckoPlaybackPermissions.close(prior)' in browser
assert 'GeckoPlaybackPermissions.close(old)' in overlay
assert 'GeckoPlaybackPermissions.pageChanged(ownedSession,' in browser
assert 'GeckoPlaybackPermissions.showSitePermissions(a,provider,slot)' in settings
assert 'ownsGuestContext(contextId)' in files and 'if(!available()||result!=RESULT_OK' in files
assert 'ACTION_CREATE_DOCUMENT' in files and 'putExtra(GeckoDownloadManagerActivity.EXTRA_GUEST,true)' in browser
assert 'GeckoDownloadResponsePolicy.displaySource(info[1])' in approval
assert 'GeckoUploadStaging.retireGuest(host,guestId)' in browser
assert 'retiredGuests.contains(id)' in upload and 'GuestFileLease.finish(app,id)' in upload
print("OMNIPAWS_NATIVE_SITE_REVOCATION_AND_GUEST_FILE_SOURCE=PASS")
print("OMNIPAWS_ANDROID_GECKO_PERMISSION_AND_GUEST_SAF=NOT_TESTED")
lease = (root / 'GuestFileLease.java').read_text()
assert 'GeckoUploadStaging.clearContext(c,id)' in lease and 'GeckoBrowserDownloads.clearContextFiles(c,id)' in lease
assert 'if(!AccountBrowserSlots.isGuestId(id))throw' in lease and 'channel.tryLock()' in lease
assert 'GuestFileLease.start(app)' in (root / 'CompatBootstrapProvider.java').read_text()
