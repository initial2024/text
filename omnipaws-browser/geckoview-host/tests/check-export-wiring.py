#!/usr/bin/env python3
"""Structural gates for native user export; never launches a picker."""
from pathlib import Path
p=Path(__file__).resolve().parents[2]
host=(p/'geckoview-host/src/GeckoHostActivity.java').read_text()
life=(p/'geckoview-host/src/GeckoHostLifecycle.java').read_text()
plan=(p/'geckoview-host/src/GeckoExportPlan.java').read_text()
flow=(p/'geckoview-host/src/GeckoFileExport.java').read_text()
sp=(p/'app/src/main/java/app/omnipaws/browser/Spaces.java').read_text()
store=(p/'app/src/main/java/app/omnipaws/browser/DownloadStore.java').read_text()
n=0
def ok(v,label):
    global n
    if not v: raise AssertionError(label)
    n+=1
ask=host[host.index('private void askExport('):host.index('private boolean grantedExport')]
ok(ask.index('verifyExport(item')<ask.index('endVisit(false,true,false)')<ask.index('exportPlan.begin')<ask.index('startActivityForResult'),'exact source, close browser and retire before picker')
ok('if(!life.maySelect() || life.blocked() || backend!=null)' in ask,'require clean independent browsing release')
ok('prefs.edit().putInt("next",next).commit()' in host and 'stored>=LIMIT_CODE' in plan,'durable no-reuse code, only counter persisted')
ok('new Intent(Intent.ACTION_CREATE_DOCUMENT)' in ask and 'FLAG_GRANT_PERSISTABLE_URI_PERMISSION' not in host and 'takePersistableUriPermission' not in host,'ordinary picker without persistent grant')
ok('exportPlan.waitingCode(requestCode)' in host and 'data.getFlags()&Intent.FLAG_GRANT_WRITE_URI_PERMISSION' in host and 'clip.getItemCount()==1' in host,'exact single writable result')
ok('DocumentsContract.isDocumentUri(this,uri)' in host and '!DocumentsContract.isTreeUri(uri)' in host and 'uri.getUserInfo()==null' in host,'document not tree, raw file or external URI')
ok('if (exportPlan.current()!=null) {' in host and 'return; // no lobby, selection or route change' in host,'no browsing while handoff pending')
ok('if(!exportPlan.waiting()) cancelExport(true);' in host and 'life.resumed(false);\n            pauseExport();\n            endVisit' in host,'all non-picker pause revokes; existing close remains')
ok('life.destroyed();\n            cancelExport(false);' in host,'recreation cannot recover ticket')
ok('exportPlan.approve(ticket,destination)' in host and 'life.enterFile(ticket.entry)' in host and 'registry.activateIfIdle(entry)' in life,'second explicit confirmation and new idle file-only lease')
ok('if (s.active != null) throw new IOException("selection already active")' in sp,'never replace existing browser or file lease')
ok('store.verifyExport(ticket.file,live)' in flow and flow.count('store.verifyExport(ticket.file,live)')==2,'source verified before and after destination metadata')
ok('!destination.empty()' in flow and flow.index('!destination.empty()')<flow.index('destination.open()'),'refuse nonempty or unverifiable destination before open')
ok('getLong(c.getColumnIndex(OpenableColumns.SIZE))==0' in host and 'getContentResolver().openOutputStream(destination,"w")' in host,'actual empty-size provider metadata and only user-selected output')
ok('spaces.current(fileVisit.lease)' in host and 'Path file = checkedExport(item, local)' in store,'lease and exact file rechecked during real copy')
ok('EXPORT_WORKER.compareAndSet(null,ticket)' in host and 'if(life.visit()==fileVisit) endVisit(false,true,false)' in host,'single worker and only its exact lease retired')
ok('exportPlan.finish(ticket,done && !life.blocked())' in host and '不自动删除或重试' in host,'no silent partial success, delete or retry')
print('GECKO_EXPORT_WIRING_PASS checks=%d picker=NOT_RUN engine=NOT_RUN' % n)
