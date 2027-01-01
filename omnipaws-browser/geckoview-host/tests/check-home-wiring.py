#!/usr/bin/env python3
"""Structural conditions for explicit category home settings and one actual browser-entry navigation."""
from pathlib import Path
p=Path(__file__).resolve().parents[2]
lobby=(p/'geckoview-host/src/GeckoLobby.java').read_text()
host=(p/'geckoview-host/src/GeckoHostActivity.java').read_text()
homes=(p/'geckoview-host/src/GeckoHomePage.java').read_text()
prefs=(p/'geckoview-host/src/GeckoHomePreferences.java').read_text()
n=0
def ok(v,label):
    global n
    if not v:raise AssertionError(label)
    n+=1
ok('进入时打开平台官网：' in lobby and 'GeckoHomePage.fixed(category)!=null' in lobby and 'homes.enabled(category)' in lobby,'explicit known group preference display')
ok('if(!owns(d))return;' in lobby and 'homes.set(group,old,!old)' in lobby,'only exact user-confirmed setting')
ok('loadUserAddress(' not in lobby and 'startActivity(' not in lobby,'no directory/homepage browsing from lobby')
ok('return Boolean.TRUE.equals(store.read(group.id))' in homes and 'fixed(group)==null' in homes and 'unconfirmed.add(group)' in homes,'missing/corrupt/uncertain defaults closed')
ok('getSharedPreferences("gecko-platform-home-v1",Context.MODE_PRIVATE)' in prefs and 'getBoolean(key,false)' in prefs and 'putBoolean(key,enabled).commit()' in prefs,'private category boolean only')
ok('return group==null || WebPolicy.origin(group.home)==null?null:group.home;' in homes,'only original fixed HTTPS addresses')
begin=host[host.index('private void openSpace('):host.index('private PlatformGroup groupFor(')]
ok(begin.index('life.enter(entry)')<begin.index('new GeckoHomePage.Attempt(visit)')<begin.index('viewport.addView(engine')<begin.index('initialPlatformHome('),'manual visit and actual attachment before automatic preference')
ok('used=true; // no retry' in homes and 'observed!=visit' in homes and 'enabled && routeAndLease && attached && initialNavigation' in homes,'one exact consumption')
ok('PlatformGroup.parse(spaces.category(visit.lease))' in host and 'lastGeneration==snapshot.generation' in host and 'snapshot.slot==visit.lease.entry.slot' in host,'current lease classification and initialized engine state')
ok('ready && snapshot.location==null && !snapshot.loading' in host and 'groupFor(visit)!=category || !current(visit) || !source.loadUserAddress(target)' in host,'auto only fresh blank initialized same category')
ok('category.label+" 官网"' in host and '"账号 "+visit.lease.entry.slot+" · 工具"' in host and 'manualPlatformHome(visit,category)' in host,'manual known-platform entry in actual browser')
ok('GeckoHomePage.manual(expected,groupFor(visit),current(visit)' in host and 'if(!source.loadUserAddress(target)' in host,'manual exact space and normal gated navigation')
print('GECKO_PLATFORM_HOME_WIRING_PASS checks=%d engine=NOT_RUN network=NONE' % n)
