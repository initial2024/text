"""Source boundary tripwires and SDK API checks, not instrumentation."""
from pathlib import Path
from xml.etree import ElementTree as ET
import sys
ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/app/omnipaws/browser"
def require(ok, why):
    if not ok: raise ValueError(why)
def verify(b, p, m):
    for token in ('case 11: showResources(); break;', 'if (!noteAllowed() || web == null || mini.folded() || notes.busy()) return;',
                  'if (!ResourcePanel.begin())', 'ResourcePanel.measure(this, panel)', 'menu = panel;',
                  'return menu == panel && panel.isShowing() && locallyForeground() && owner()',
                  'panel.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);',
                  'if (menu == d) menu = null;', 'if (menu != null) menu.dismiss();'):
        require(token in b, token)
    require(b.count('showResources();') == 1, 'only explicit menu entry')
    for token in ('Debug.getMemoryInfo(info);','pss = info.getTotalPss();',
                  'host.getApplicationContext()', 'running.compareAndSet(false, true)',
                  'stats.queryStatsForUid(volumes.getUuidForPath(app.getDataDir()), Process.myUid())',
                  'WeakReference<BrowserActivity>', 'WeakReference<AlertDialog>',
                  'new Thread(() ->', 'new Handler(Looper.getMainLooper()).post(',
                  'live.resourcePanelCurrent(current)', 'finally {', 'end();'):
        require(token in p, token)
    require(p.count('.queryStatsForUid(')==1 and p.count('new Thread(')==1, 'single own UID sample')
    for bad in ('queryStatsForPackage(', 'queryStatsForUser(', 'getRunningAppProcesses(', 'listFiles(',
                'FileInputStream','java.net','postDelayed(', 'Timer','SharedPreferences','android.util.Log'):
        require(bad not in p, bad)
    require('PACKAGE_USAGE_STATS' not in m and 'sharedUserId' not in m, 'no other uid access')
def level(c, signature, expected):
    cls = doc.find(f"./class[@name='{c}']")
    require(cls is not None,c)
    method = next((x for x in cls if x.get('name') == signature), None)
    require(method is not None, signature)
    require(int(method.get('since', cls.get('since', '1')).split('.')[0]) <= expected, signature)
if __name__=='__main__':
    b=(JAVA/'BrowserActivity.java').read_text()
    p=(JAVA/'ResourcePanel.java').read_text()
    m=(ROOT/'app/src/main/AndroidManifest.xml').read_text()
    verify(b,p,m)
    doc=ET.parse(sys.argv[1]).getroot()
    apis=[
       ('android/content/Context','getApplicationContext()Landroid/content/Context;',28),
       ('android/content/Context','getDataDir()Ljava/io/File;',28),
       ('android/os/Debug','getMemoryInfo(Landroid/os/Debug$MemoryInfo;)V',28),
       ('android/os/Debug$MemoryInfo','getTotalPss()I',28),
       ('android/os/storage/StorageManager','getUuidForPath(Ljava/io/File;)Ljava/util/UUID;',28),
       ('android/app/usage/StorageStatsManager','queryStatsForUid(Ljava/util/UUID;I)Landroid/app/usage/StorageStats;',28),
       ('android/app/usage/StorageStats','getAppBytes()J',28),
       ('android/app/usage/StorageStats','getDataBytes()J',28),
       ('android/app/usage/StorageStats','getCacheBytes()J',28),
       ('android/os/Process','myUid()I',28)]
    for args in apis: level(*args)
    mutations=[
      (0,'case 11: showResources(); break;', ''),
      (0,'if (!ResourcePanel.begin())','if (false)'),
      (0,'menu == panel && panel.isShowing() && locallyForeground() && owner()', 'true'),
      (0,'if (menu != null) menu.dismiss();',''),
      (1,'Process.myUid()', '10000'),
      (1,'WeakReference<BrowserActivity>', 'Object'),
      (1,'new Thread(() ->', 'new Object('),
      (1,'live.resourcePanelCurrent(current)', 'true'),
      (1,'running.compareAndSet(false, true)', 'true'),
      (1,'finally {','if (true) {'),
      (2,'<application','<!-- PACKAGE_USAGE_STATS --><application'),
      (2,'<application','<!-- sharedUserId --><application'),
      (1,'/* unknown */','/* unknown */ queryStatsForUser('),
      (1,'/* unknown */','/* unknown */ postDelayed(')]
    for i, old, new in mutations:
        docs=[b,p,m]
        require(old in docs[i], old)
        docs[i]=docs[i].replace(old,new)
        try: verify(*docs)
        except ValueError: continue
        raise AssertionError('not rejected '+old)
    print(f'RESOURCE_PANEL_SCOPE_PASS public_apis={len(apis)} negative_controls={len(mutations)} real_android=NOT_TESTED')
