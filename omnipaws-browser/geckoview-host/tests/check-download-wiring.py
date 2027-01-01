#!/usr/bin/env python3
"""Structural negative boundaries in addition to pure stream/state tests and real API compile."""
from pathlib import Path
p=Path(__file__).resolve().parents[2]
be=(p/'geckoview-backend/src/GeckoBrowserBackend.java').read_text()
st=(p/'geckoview-backend/src/GeckoBrowserState.java').read_text()
host=(p/'geckoview-host/src/GeckoHostActivity.java').read_text()
manager=(p/'geckoview-host/src/GeckoPrivateDownload.java').read_text()
count=0
def ok(test,label):
    global count
    if not test: raise AssertionError(label)
    count+=1
ok('response.uri, response.isSecure,' in be and 'response.statusCode, response.requestExternalApp, response.headers' in be,'actual response metadata')
ok('if (!owned)' in be and 'response.body.close()' in be,'nonowned response closed')
ok('live(binding,session) && downloads.approve(offer,session,generation)' in st,'explicit exact session generation approval')
ok(st.count('downloads.invalidate();')==2,'close and state transitions revoke tickets')
ok('!source.approveDownload(offer)' in host and 'transfer.start()' in host and '保存到本空间' in host,'only manual accepted prompt starts')
ok('life.locallyCurrent(visit) && source.authorizedDownload(offer)' in host and 'source.downloadLock()' in host,'host worker local authorization')
ok('if (lastGeneration >= 0) { cancelDownload(); closeModal(); }' in host,'generation rejects UI transfer')
ok(host.index('cancelDownload();\n        GeckoHostLifecycle.Visit oldVisit')<host.index('life.beginClose()'),'cancel before retiring host lease')
ok('store.save(stream,offer.length,this::authorized,cancelLock)' in manager and 'ACTIVE.compareAndSet(null,request)' in manager,'one process slot and atomic private copy')
ok('closeDone && (!started || workerDone)' in manager and 'closeOnce.compareAndSet' in manager,'close and worker settle before slot release')
receive=host[host.index('public boolean onDownload('):host.index('private void cancelPendingDownload()')]
ok('skipConfirmation' not in be and 'DownloadManager' not in host and 'ACTION_CREATE_DOCUMENT' not in receive,'no prompt bypass/automatic external transfer')
ok('expected.setPromptDelegate(new GeckoSession.PromptDelegate() {});' in be and 'callback.reject(); // API lacks trustworthy requester URI' in be,'file input and Android permission not enabled')
ok('GeckoResult.fromValue(ContentPermission.VALUE_DENY)' in be and 'return deny();' in be,'existing content/clipboard denial stays')
print('GECKO_DOWNLOAD_WIRING_PASS checks=%d android=NOT_RUN engine=NOT_RUN' % count)
