"""Guard the Android entry points separately from JVM/DOM simulations."""
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
def files(root):
    main = root / 'app/src/main'
    src = main / 'java/app/omnipaws/browser'
    return {x.stem: x.read_text(encoding='utf8') for x in src.glob('*.java')} | {'manifest': (main / 'AndroidManifest.xml').read_text()}

def verify(src):
    def need(file,*terms):
        if not all(term in src.get(file,'') for term in terms):
            raise ValueError(file)
    need('DocumentFlow','MODE_OPEN_MULTIPLE','params.getAcceptTypes()', 'EXTRA_ALLOW_MULTIPLE',
         'Intent.ACTION_OPEN_DOCUMENT', 'Intent.ACTION_CREATE_DOCUMENT', 'EXTRA_MIME_TYPES',
         'activity.checkUriPermission(', '!DocumentsContract.isTreeUri(uri)', 'gate.returned(',
         'live(p)', 'activity.locallyForeground()', 'store.export(', 'store.save(',
         'connection.setInstanceFollowRedirects(false)', 'WebPolicy.sameOrigin(')
    need('BrowserActivity','documents.upload(callback, params)', 'documents.result(code, result, data)',
         'documents.library()', 'mini.toggle()', '!mini.folded()', 'gate.close()', 'documents.cancel()')
    if src['BrowserActivity'].count('documents.resume()') != 2: raise ValueError('resume')
    need('MiniWindow','performClick()', 'web.setLayoutParams(', 'web.setVisibility(')
    need('HomeActivity','ledger.dashboard()', 'ledger.archiveList()', 'ledger.manage(', 'ledger.pause()',
         'Ledger.lobbySnapshot(cards)', 'Ledger.prioritizeLobbyGroup(rows, now)', 'row.hasRecordedBalance(now)')
    need('LedgerPanel','spaces.archive(', 'Ledger.ordered(', 'ui.protect(', 'active(current)')
    need('ClockPanel','ZoneId.systemDefault()', 'LocalTools.convert(')
    need('Spaces','if (cardForList(entry, null).hidden) continue;', 'readCard(s.at(entry.slot), null).hidden')
    for file in ['Ledger','LedgerPanel','MiniWindow','MiniBounds','ClockPanel']:
        if any(t in src[file] for t in ['.loadUrl(', '.evaluateJavascript(', 'setDefault(', 'startActivity(',
                                        'java.net.', 'TYPE_APPLICATION_OVERLAY', '.activate(']):
            raise ValueError(file)
    if any(t in src['manifest'] for t in ['SYSTEM_ALERT_WINDOW','READ_MEDIA_','EXTERNAL_STORAGE','MANAGE_DOCUMENTS']):
        raise ValueError('permissions')
    if 'takePersistableUriPermission' in src['DocumentFlow']: raise ValueError('persistent grants')

if __name__ == '__main__':
    src = files(ROOT)
    verify(src)
    bad = [('HomeActivity','Ledger.prioritizeLobbyGroup(rows, now)'), ('BrowserActivity','documents.resume()'), ('DocumentFlow','MODE_OPEN_MULTIPLE'),
           ('DocumentFlow','activity.checkUriPermission('), ('DocumentFlow','params.getAcceptTypes()'),
           ('DocumentFlow','gate.returned('),('LedgerPanel','active(current)'),
           ('BrowserActivity','!mini.folded()'),('Spaces','readCard(s.at(entry.slot), null).hidden')]
    inject = [('manifest','SYSTEM_ALERT_WINDOW'),('manifest','READ_MEDIA_IMAGES'),
              ('ClockPanel','.evaluateJavascript('),('LedgerPanel','.activate('),
              ('DocumentFlow','takePersistableUriPermission')]
    for file,token in bad+inject:
        changed = dict(src)
        changed[file] = src[file].replace(token,'') if (file,token) in bad else src[file]+token
        try: verify(changed)
        except ValueError: continue
        raise AssertionError('mutation escaped: '+token)
    if len(sys.argv) == 2:
        old = files(Path(sys.argv[1]))['DocumentFlow']
        if 'MODE_OPEN_MULTIPLE' in old or 'params.getAcceptTypes()' in old or 'params.getMode() != FileChooserParams.MODE_OPEN)' not in old:
            raise AssertionError('unexpected v6 baseline')
        print('V6_SINGLE_FILE_LIMIT_CONFIRMED source_only=YES')
    print('LOCAL_ENTRY_SOURCE_PASS negative_controls='+str(len(bad+inject))+' android=NOT_TESTED')
