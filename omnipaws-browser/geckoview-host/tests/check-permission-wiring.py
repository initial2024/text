#!/usr/bin/env python3
"""Structural read-only permission boundaries; actual device storage is untested."""
from pathlib import Path
p=Path(__file__).resolve().parents[2]
be=(p/'geckoview-backend/src/GeckoBrowserBackend.java').read_text()
st=(p/'geckoview-backend/src/GeckoBrowserState.java').read_text()
gate=(p/'geckoview-backend/src/GeckoPermissionSnapshot.java').read_text()
ui=(p/'geckoview-host/src/GeckoHostActivity.java').read_text()
n=0
def ok(v,label):
    global n
    if not v: raise AssertionError(label)
    n+=1
ok('getPermissions(ticket.uri,ticket.contextId,false)' in be,'official exact scoped read')
ok('.getAllPermissions(' not in be and '.setPermission(' not in be and '.setPrivateBrowsingPermanentPermission(' not in be,'no runtime-wide or mutating permission API')
ok('callback.reject(); // API lacks trustworthy requester URI' in be and 'GeckoResult.fromValue(ContentPermission.VALUE_DENY)' in be,'deny new runtime/content requests remains')
ok('p.uri,p.contextId,p.thirdPartyOrigin,p.privateMode' in be,'actual result provenance')
ok('!ticket.contextId.equals(row.contextId)' in gate and '!ticket.origin.equals(WebPolicy.origin(row.uri))' in gate and 'row.privateMode || row.thirdPartyOrigin!=null' in gate,'reject mixed scope')
ok('GeckoPermissionSnapshot.checked(ticket,rows)' in be and 'Collections.unmodifiableList(out)' in gate,'only sanitized rows returned')
ok('permissionQuery!=ticket' in st and 'ticket.generation==generation && ticket.uri.equals(location)' in st and 'live(active,ticket.session)' in st,'exact state response gate')
ok(st.count('downloads.invalidate();\n        permissionQuery=null;')==2,'generation and close revoke query')
ok('if (!main.post(() -> {' in be and 'if (!state.finishPermissions(snapshot.ticket)) return;' in be,'async exact result checked before delivery')
ok('本站权限（只读）' in ui and 'source.readPermissions(snapshot -> {' in ui and 'permissionReadTimeout' in ui,'explicit local read UI')
ok('permissionRead!=snapshot.ticket' in ui and '!ownsModal(dialog,visit)' in ui and 'lastGeneration!=snapshot.ticket.generation' in ui,'native modal and exact visit checks')
close=ui[ui.index('private void closeModal()'):ui.index('private void endVisit(')]
ok('cancelPermissionRead();' in close and 'source.cancelPermissions(ticket)' in ui,'cancel query on dismiss')
print('GECKO_PERMISSION_WIRING_PASS checks=%d access=READ_ONLY engine=NOT_RUN' % n)
