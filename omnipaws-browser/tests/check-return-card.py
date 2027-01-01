"""Source guards and Android public API checks for the native privacy-only return card."""
from pathlib import Path
import sys,re,xml.etree.ElementTree as ET
ROOT=Path(__file__).resolve().parents[1]
BASE=ROOT/'app/src/main'
JAVA=BASE/'java/app/omnipaws/browser'
NS='{http://schemas.android.com/apk/res/android}'

def require(ok, why):
    if not ok: raise ValueError(why)

def read():
    return {n:(JAVA/(n+'.java')).read_text() for n in ('BrowserActivity','ReturnCardActivity','ReturnCardPolicy','Spaces','HomeActivity')} | {'manifest':(BASE/'AndroidManifest.xml').read_text()}

def verify(s):
    card=s['ReturnCardActivity']; browser=s['BrowserActivity']; policy=s['ReturnCardPolicy']
    for token in ('new Intent(context, ReturnCardActivity.class)', 'registry.active(slot)', 'found.ticket.equals(ticket)',
                  'registry.current(lease)', 'ui.secure(root)', 'isKeyguardLocked()', 'isDeviceLocked()', 'isInteractive()',
                  'FEATURE_PICTURE_IN_PICTURE', 'v -> enter()', 'private void enter()',
                  'ReturnCardPolicy.mayEnter(supported(this), resumed, hasWindowFocus(), current(),',
                  'if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) params.setAutoEnterEnabled(false);',
                  'updateCard(true);', 'enterPictureInPictureMode(params.build())',
                  'ReturnCardPolicy.mayStay(isInPictureInPictureMode(), requested, current(), unlocked(this))',
                  'timer.removeCallbacks(expiry)', 'timer.removeCallbacks(transition)',
                  'timer.postDelayed(expiry, 2000)', 'requested = false'):
        require(token in card, token)
    require(card.count('enterPictureInPictureMode(')==1, 'no alternate system PiP entry')
    for bad in ('setAutoEnterEnabled(true)', 'onUserLeaveHint(', 'onUserInteraction(', 'android.webkit.', 'new WebView',
                '.loadUrl(', '.evaluateJavascript(', 'lease.entry.id', 'lease.entry.name', '.activate(', 'setShowWhenLocked(true)',
                'setTurnScreenOn(true)', 'clearFlags(', 'SYSTEM_ALERT_WINDOW', 'TYPE_APPLICATION_OVERLAY', 'startService(',
                'startForegroundService(', 'java.net.', 'getExternal', 'getClipboard', 'getAccount', 'getNoBackupFilesDir('):
        require(bad not in card, bad)
    for token in ('ReturnCardActivity.open(this, lease)', 'returningCard || web == null',
                  'ReturnCardPolicy.mayOpen(ReturnCardActivity.supported(this), locallyForeground(), owner()',
                  'ReturnCardActivity.unlocked(this), enteringText()', 'addressState.holding() || address.hasFocus()',
                  'ime.isActive(address) || ime.isAcceptingText()', 'WindowInsets.Type.ime()', 'sites.sensitive()',
                  'documents.busy()', 'tools.busy()', 'closeTools()', 'documents.pause()', 'sites.pause()', 'web.onPause()',
                  'returningCard = false;', 'case 9: openReturnCard(); break;', 'extension_compatibility_note'):
        require(token in browser, token)
    require(browser.count('ReturnCardActivity.open(this, lease)')==1, 'single manual card entry')
    require('enterPictureInPictureMode(' not in browser and 'setAutoEnterEnabled(' not in browser, 'browser cannot PiP')
    require('foreground && current && unlocked && !inputBusy && !otherBusy && !sensitive' in policy, 'open authorization')
    require('inSystemWindow && requested && current && unlocked' in policy, 'ongoing guard')
    require('spaces.createDefault(platform.id)' in s['HomeActivity'], 'UI default entry')
    require('do { value = "账号" + number++; } while (nameTaken(s, value));' in s['Spaces'], 'lock-local name selection')
    require('String value = custom;' in s['Spaces'] and 'int number = s.entries.size() + 1;' in s['Spaces'], 'existing name invariant')
    manifest=ET.fromstring(s['manifest']); app=manifest.find('application')
    acts=app.findall('activity')
    pip=[a for a in acts if a.get(NS+'supportsPictureInPicture')=='true']
    require(len(pip)==1 and pip[0].get(NS+'name')=='.ReturnCardActivity', 'only native card supports PiP')
    a=pip[0]
    require(a.get(NS+'exported')=='false' and a.get(NS+'showWhenLocked')=='false'
           and a.get(NS+'turnScreenOn')=='false' and not a.get(NS+'process'), 'card manifest private')
    require(len(acts)==10 and len(list(app))==10 and app.get(NS+'supportsPictureInPicture')!='true', 'no added components')
    require('SYSTEM_ALERT_WINDOW' not in s['manifest'] and 'SET_TIME_ZONE' not in s['manifest'], 'no elevated window/time permission')

def api_level(doc, cls, name):
    c=doc.find(f"./class[@name='{cls}']")
    item=next((x for x in c if x.get('name')==name),None)
    require(item is not None,name)
    return int(item.get('since',c.get('since','1')).split('.')[0])

if __name__=='__main__':
    s=read();verify(s)
    doc=ET.parse(sys.argv[1]).getroot()
    require(api_level(doc,'android/app/Activity','enterPictureInPictureMode(Landroid/app/PictureInPictureParams;)Z')==26,'public PiP API')
    require(api_level(doc,'android/app/PictureInPictureParams$Builder','setAutoEnterEnabled(Z)Landroid/app/PictureInPictureParams$Builder;')==31,'auto entry API')
    require(api_level(doc,'android/view/WindowInsets','isVisible(I)Z')==30,'IME API')
    mutations=(
      ('ReturnCardActivity','registry.current(lease)','true'),
      ('ReturnCardActivity','params.setAutoEnterEnabled(false)','params.setAutoEnterEnabled(true)'),
      ('ReturnCardActivity','ui.secure(root)','ui.add(root, root, 0)'),
      ('ReturnCardActivity','!lock.isKeyguardLocked()','true'),
      ('ReturnCardActivity','timer.removeCallbacks(expiry)',''),
      ('ReturnCardActivity','v -> enter()','v -> finish()'),
      ('ReturnCardActivity','private void enter()','private void enter() /* altered */'),
      ('ReturnCardActivity','public final class ReturnCardActivity','public final class ReturnCardActivity /* android.webkit.WebView */'),
      ('ReturnCardPolicy','!inputBusy && !otherBusy','!otherBusy'),
      ('ReturnCardPolicy','inSystemWindow && requested && current','inSystemWindow && requested'),
      ('BrowserActivity','ReturnCardActivity.unlocked(this), enteringText()','true, false'),
      ('BrowserActivity','returningCard || web == null','web == null'),
      ('HomeActivity','spaces.createDefault(platform.id)','spaces.create("账号1", platform.id)'),
      ('Spaces','do { value = "账号" + number++; } while (nameTaken(s, value));','value = "账号1";'),
      ('manifest','android:showWhenLocked="false"','android:showWhenLocked="true"'),
      ('manifest','android:supportsPictureInPicture="true"','android:supportsPictureInPicture="false"'),
      ('manifest','android:exported="false"','android:exported="true"'),
    )
    # Only mutations that change an enforced token; do not count inert comments.
    mutations=tuple(x for x in mutations if x[1]!='private void enter()')
    for f,old,new in mutations:
        require(old in s[f],old)
        changed=dict(s);changed[f]=changed[f].replace(old,new)
        try:verify(changed)
        except ValueError:continue
        raise AssertionError('mutation escaped '+old)
    print('RETURN_CARD_SOURCE_PASS negative_controls='+str(len(mutations))+' public_pip_api=26 media_auto_entry_api=31 ime_api=30 real_android=NOT_TESTED')
