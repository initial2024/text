#!/usr/bin/env python3
"""Local route visibility, no automatic selection, pinned Android API29/30 boundary."""
from pathlib import Path
from xml.etree.ElementTree import parse
import sys
p=Path(__file__).resolve().parents[2]
host=(p/'geckoview-host/src/GeckoHostActivity.java').read_text()
lobby=(p/'geckoview-host/src/GeckoLobby.java').read_text()
gate=(p/'geckoview-backend/src/GeckoEntryState.java').read_text()
backend=(p/'geckoview-backend/src/GeckoBrowserBackend.java').read_text()
n=0
def ok(v,label):
    global n
    if not v:raise AssertionError(label)
    n+=1
ok('open.setEnabled(mayBrowse.getAsBoolean())' not in lobby and 'GeckoEntryState.button(mayBrowse.getAsBoolean())' in lobby,'paused button visibly guides confirmation')
ok('loaded && gate.ownsRows(presentation)' in lobby and 'ui.a.hasWindowFocus()' in lobby,'stale and focus checks kept')
ok('choice == GeckoEntryState.Choice.ENTER || choice == GeckoEntryState.Choice.CONFIRM' in lobby and 'enter.accept(row.entry)' in lobby,'one host callback, no route change in lobby')
begin=host[host.index('private void openSpace('):host.index('private void renderBrowser(')]
ok('GeckoEntryState.host(life != null && life.maySelect()' in begin and 'route.allows(chosenPermit)' in begin,'host exact permit and lifecycle still required')
ok('chooseDirect(); // the same explicit dialog; never auto-enter after confirmation' in begin and begin.index('chooseDirect();')<begin.index('life.enter(entry)'),'confirmation path returns before activation')
choice=host[host.index('private void chooseDirect()'):host.index('private void openSpace(')]
ok('route.promptDirect()' in choice and 'route.confirmDirect(choice)' in choice and 'life.enter(' not in choice and 'openSpace(' not in choice,'original explicit dialog no auto open')
ok('refreshRoutePresentation();' in choice and 'lobby.connectionChanged()' in host and 'if (loaded && gate.canAct()) renderGroups();' in lobby,'preserve expanded/search current lobby')
ok('普通连接已确认，请点击原空间的进入按钮。' in choice and '连接选择未能安全保存，网页仍暂停。' in choice,'visible success or failure')
ok('lastEntryFeedback = startupStage.failed();' in begin and 'entryFeedbackView = ui.text' in host,'sanitized retained failure')
ok('startupStage = GeckoEntryState.Startup.READY;' in begin and begin.index('viewport.addView(engine')<begin.index('startupStage = GeckoEntryState.Startup.READY;'),'UI ready only after attaching view')
ok(all(f'startup(GeckoEntryState.Startup.{s})' in backend for s in ['RUNTIME','SESSION','VIEW','OPEN','ATTACH']),'actual engine phases')
android=parse(sys.argv[1]).getroot()
view=next(x for x in android.findall("class") if x.get("name")=="android/view/View")
method=next(m for m in view.findall("method") if m.get("name")=="setImportantForContentCapture(I)V")
ok(method.get("since")=="30",'official SDK method introduced API30')
ok('return sdk>=30;' in gate and 'GeckoEntryState.contentCaptureSupported(Build.VERSION.SDK_INT)' in backend,'guard actual SDK boundary, not 29')
print('GECKO_ENTRY_WIRING_PASS checks=%d api30=VERIFIED engine=NOT_RUN' % n)
