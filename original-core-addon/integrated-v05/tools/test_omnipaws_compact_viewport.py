#!/usr/bin/env python3
"""Guard real view wiring and existing actions. Does not claim a physical-device run."""
from pathlib import Path
src = Path(__file__).resolve().parents[1]/"library/src/main/java/com/omnigate/integrated"
ui = (src/"IsolatedGeckoBrowser.java").read_text()
overlay = (src/"ClaudeFloatingOverlay.java").read_text()
ctor = ui.split("private IsolatedGeckoBrowser(",1)[1].split("private void setFullscreen(",1)[0]
assert "toolsPanel.setVisibility(View.GONE)" in ctor and "BrowserViewport.panelLimit(" in ctor
assert "toolsPanel.addView(details" in ctor and "MeasureSpec.AT_MOST" in ctor
children = [line.strip() for line in ctor.splitlines() if "root.addView(" in line]
assert children == ["root.addView("+child+",new LinearLayout.LayoutParams(-1,"+size+"));" for child,size in
    [("nativeHeader","dp(host,48)"), ("toolsPanel","-2"), ("state","dp(host,24)"),
     ("display","0,1"), ("footer","dp(host,48)")]], children
for child in ("info","clockLabel","scroll","addressBar","instructions","localBudgetState",
              "budgetActions","mainTarget","add","accountActions","guestActions"):
    assert "details.addView("+child in ctor,child
for action in ("showNativeAccountMenu(accountChip)","showAddressDialog()","quickFox(host,false)",
               "quickFox(host,true)","showGuestPermissions(host)","showDownloads()",
               "accountChip.setOnClickListener(v->toggleTools())","setFullscreen(true)",
               "back,reload,translate,fullscreen,close","showMenu(host,translate,session,geckoView)",
               "else toggleTools();","if(fullscreenMode)setFullscreen(false)"):
    assert action in ctor, action
assert "setAccountChip(selected);" in ui and "BrowserViewport.siteLabel(current)" in ui
toggle = ui.split("private void toggleTools(){",1)[1].split("private void showFrameOnly",1)[0]
fullscreen = ui.split("private void setFullscreen(boolean enabled){",1)[1].split("private void applyFullscreenWindow",1)[0]
assert "expand?View.VISIBLE:View.GONE" in toggle and "hideSoftInputFromWindow" in toggle
assert "if(child==display)continue;" in fullscreen
assert "originalChromeVisibility.put(child,child.getVisibility())" in fullscreen
assert "previous.getKey().setVisibility(previous.getValue())" in fullscreen
for forbidden in ("loadUri","reload(","releaseSession","navigateTo(","removeView(","switchTo(",
                  "AccountBrowserStore","GeckoPlaybackPermissions","GeckoLiveWindowHandoff"):
    assert forbidden not in toggle+fullscreen,forbidden
assert overlay.index('.getBoolean("tall_overlay",true)') < overlay.index("window=new WindowManager.LayoutParams(")
assert 'putBoolean("tall_overlay",tallWindow).apply()' in overlay
assert "tallWindow?.70f:.51f" in overlay
print("OMNIPAWS_COMPACT_CHROME_AND_OVERLAY_SOURCE=PASS")
print("VIVO_WEB_CONTENT_AND_GECKO_SESSION_INTERACTION=NOT_TESTED")
