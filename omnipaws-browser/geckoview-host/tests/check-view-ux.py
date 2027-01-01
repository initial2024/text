#!/usr/bin/env python3
"""Structural/contrast checks of the real native view source; not a handset layout test."""
from pathlib import Path
import re
p=Path(__file__).resolve().parents[2]
host=(p/'geckoview-host/src/GeckoHostActivity.java').read_text()
lobby=(p/'geckoview-host/src/GeckoLobby.java').read_text()
state=(p/'geckoview-backend/src/GeckoBrowserState.java').read_text()
backend=(p/'geckoview-backend/src/GeckoBrowserBackend.java').read_text()
ui=(p/'app/src/main/java/app/omnipaws/browser/Ui.java').read_text()
n=0
def ok(condition,label):
    global n
    if not condition:raise AssertionError(label)
    n+=1
def section(a,b):return host[host.index(a):host.index(b)]
compact=section('private Button compactAction(','private void toolButton(')
menu=section('private void showToolMenu(','private void handoffTool(')
handoff=section('private void handoffTool(','private void renderBrowser(')
render=section('private void renderBrowser(','private void go(')
ok('ui.flat(' not in host and 'new StateListDrawable()' in compact and 'ui.shape(ui.surface,11)' in compact,'no flat white dark theme')
ok('b.setMinimumWidth(ui.dp(48))' in compact and 'b.setMinHeight(ui.dp(48))' in compact,'48 dp controls')
ok('-android.R.attr.state_enabled' in compact and 'new int[]{ui.muted,ui.teal}' in compact,'disabled theme')
ok('ScrollView scroll=new ScrollView(this)' in menu and 'showModal(dialog,body)' in menu,'scrolling secure native menu')
ok('账号 "+visit.lease.entry.slot+" · 工具' in menu and 'free(visit)' in menu,'owned menu')
ok('toolButton(row,dialog,visit,category.label+" 官网"' in menu and 'manualPlatformHome(visit,category)' in menu,'current platform only')
for label,method in [('手动翻译','translate'),('私有下载 / 导出','showDownloads'),('本站权限（只读）','showPermissionSnapshot'),('邮箱备注','showNotes'),('时区换算','clock'),('暂停网页连接','requireProxy'),('功能状态','unsupported')]:
    ok('"'+label+'",()->'+method+'(visit)' in menu,'retains '+label)
ok('ui.share(accountRow, identity, 4)' in render and 'ui.share(navigation, b, 0)' in render,'weighted compact toolbar')
ok(4*48<=320 and 'back = compactAction("后退"' in render and 'forward = compactAction("前进"' in render and
   'reload = compactAction("刷新"' in render and 'stop = compactAction("停止"' in render,'minimum width budget at nominal 320dp, not actual layout')
ok('progress.setProgressTintList' in render and 'progress.setIndeterminateTintList' in render and 'ui.dp(7)' in render,'visible 7dp progress track')
ok('GeckoLoadFeedback.Display loadingView=snapshot.loadDisplay' in host and 'status.setText(loadingView.text())' in host and 'progress.setIndeterminate(loadingView.percent==null)' in host,'engine evidence presentation')
ok('if(loadingView.percent!=null)progress.setProgress(loadingView.percent)' in host and 'snapshot.progress' not in host and 'setProgress(100)' not in host,'never manufacture a percent')
ok('onProgressChange(GeckoSession observed, int progress)' in backend and 'state.progress(chosen, observed, progress)' in backend and 'feedback.progress(value)' in state,'actual engine progress chain')
ok('feedback.ended(success, loading && pageStarted)' in state and 'feedback.stopped()' in state and 'state.loadError(chosen, observed, uri)' in backend,'actual stop/error chain')
ok(handoff.index('ownsModal(dialog,visit)')<handoff.index('closeModal()')<handoff.index('toolHandoff.stage('),'owned selection dismissed before fresh ticket')
ok('backend!=source || lastGeneration!=generation' in handoff and 'toolHandoff.take(ticket,visit,backend,lastGeneration,toolEpoch' in handoff,'exact session and generation')
ok('current(visit),modal==null,hasWindowFocus()' in handoff and 'if(action!=null && free(visit)) action.run()' in handoff,'no permission bypass')
ok('main.postDelayed(toolHandoffTimeout,2000L)' in handoff and 'if(focused)drainToolHandoff()' in handoff,'bounded focus-only return')
ok('private void closeModal() {\n        cancelToolHandoff();' in host and 'cancelDownload(); closeModal();' in host,'document/lifecycle invalidation')
ok('ui.protect(dialog, protectedBody)' in host and 'FLAG_SECURE' in ui and 'FLAG_SECURE' in host,'window privacy')
ok('toggle.setGravity(Gravity.START | Gravity.CENTER_VERTICAL)' in lobby and 'getApplicationInfo().icon' in host and 'Firefox · GeckoView' in host,'existing icon and left-aligned groups')
def color(name):
    m=re.search(r'\b'+name+r'\s*= dark \? 0xff([0-9a-f]{6}) : 0xff([0-9a-f]{6});',ui)
    if not m:raise AssertionError('theme channel '+name)
    return [int(s,16) for s in m.groups()]
def luminance(rgb):
    v=[(rgb>>i&255)/255 for i in (16,8,0)]
    v=[s/12.92 if s<=0.04045 else ((s+0.055)/1.055)**2.4 for s in v]
    return sum(a*b for a,b in zip(v,[0.2126,0.7152,0.0722]))
info=[]
for foreground,background in [('teal','surface'),('muted','bg'),('ink','bg'),('teal','mint'),('teal','bg')]:
    for theme,a,b in zip(('dark','light'),color(foreground),color(background)):
        l=sorted([luminance(a),luminance(b)])
        ratio=(l[1]+0.05)/(l[0]+0.05)
        ok(ratio>=4.5,theme+' '+foreground+'/'+background)
        info.append('%s:%s/%s=%.2f'%(theme,foreground,background,ratio))
print('GECKO_VIEW_UX_WIRING_PASS checks=%d contrast=%s layout=STATIC_ONLY engine=NOT_RUN network=NONE'%(n,','.join(info)))
