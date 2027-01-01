#!/usr/bin/env python3
"""Structural checkpoints, alongside true API compilation and pure model tests (no Android UI run)."""
from pathlib import Path
import xml.etree.ElementTree as ET
p = Path(__file__).resolve().parents[2]
host = (p/'geckoview-host/src/GeckoHostActivity.java').read_text()
lobby = (p/'geckoview-host/src/GeckoLobby.java').read_text()
manifest = ET.parse(p/'geckoview-host/AndroidManifest.source-check.xml').getroot()
web = ET.parse(p/'app/src/main/AndroidManifest.xml').getroot()
ns = '{http://schemas.android.com/apk/res/android}'
a = manifest.find('application')
checks = []
def verify(value, label):
    if not value:
        raise AssertionError(label)
    checks.append(label)
def region(first, end):
    return host[host.index(first):host.index(end, host.index(first)+len(first))]
verify('new Spaces(getNoBackupFilesDir())' in host and 'app.omnipaws.geckobrowser' in host, 'independent private registry')
verify('EXPERIMENTAL_APP_ID.equals(getPackageName())' in host and 'EXPERIMENTAL_APP_ID.equals(Application.getProcessName())' in host, 'distinct process/identity guard')
verify(all('Gecko' not in elem.attrib.get(ns+'name','') for elem in web.iter()), 'no Gecko entry in WebView manifest')
verify(a.find('activity').attrib.get(ns+'name') == 'app.omnipaws.browser.GeckoHostActivity' and a.attrib.get(ns+'allowBackup') == 'false', 'separate host manifest')
verify('new GeckoLobby(ui, spaces, cards,' in host and 'this::openSpace' in host and 'modal == null,' in host, 'host passes exact registry and explicit selection')
verify('if (!route.allows(chosenPermit)) { entryFeedback(GeckoEntryState.Choice.CONFIRM.message);return; }' in host, 'existing ordinary connection gate')
open_space = region('private void openSpace(', 'private void renderBrowser(')
verify(open_space.index('closeLobby();') < open_space.index('life.enter(entry)'), 'invalidate before activation')
end_visit = host[host.index('private void endVisit('):]
verify(end_visit.index('life.beginClose()') < end_visit.index('closeLobby();') < end_visit.index('old.close()'), 'revoke lobby and visit before engine cleanup')
verify('endVisit(false, true, false)' in region('protected void onPause()', 'protected void onDestroy('), 'pause closes native hall')
verify('if (!top) { pauseExport(); endVisit(false, true, false); }' in host, 'lost top ownership closes native hall')
verify('endVisit(false, true, false)' in region('protected void onDestroy()', 'public void onBackPressed('), 'destroy closes native hall')
verify(lobby.index('gate.close();') < lobby.index('ledger.pause();') < lobby.index('closeDialog(shown);'), 'invalidate before dismissing panels')
verify('Ledger.lobbySnapshot(list)' in lobby and 'Ledger.prioritizeLobbyGroup(rows, now)' in lobby, 'reuse archived filtering and valid local sort')
verify('gate.invalidateRows();' in lobby and 'gate.ownsRows(presentation)' in lobby and 'gate.owns(d)' in lobby, 'exact presentation and dialog gate')
verify('spaces.createDefault(group.id)' in lobby and 'spaces.rename(entry, name)' in lobby and 'spaces.categorize(row.entry' in lobby and 'ledger.archiveList()' in lobby, 'reuse local model operations')
verify(all(x not in lobby for x in ('import org.mozilla', 'import android.webkit', 'import java.net', 'loadUri(', 'loadUrl(', 'startActivity(', 'https://', 'http://')), 'lobby not an engine/network entry')
print('GECKO_LOBBY_WIRING_PASS checks=%d android=NOT_RUN engine=NOT_RUN' % len(checks))
