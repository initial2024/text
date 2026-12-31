"""Static entry-point regression: platform labels alone cannot launch browser navigation."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/app/omnipaws/browser"

def require(ok, message):
    if not ok:
        raise ValueError(message)

def verify(home, browser):
    require("WebView" not in home.split("private void launch", 1)[1] and
            "loadUrl(" not in home and "goTo(" not in home and "openPlatformHome(" not in home,
            "lobby must not navigate")
    require(home.count("startActivity(") == 1 and
            '.putExtra(BrowserActivity.TICKET, lease.ticket)' in home,
            "lobby passes only the existing secure launch ticket")
    require(browser.count("openPlatformHome()") == 3 and
            'v -> openPlatformHome()' in browser and 'case 6: openPlatformHome(); break;' in browser,
            "only explicit button/menu can request homepage")
    require("!platform.id.equals(app.registry().category(lease))" in browser and
            "goTo(platform.home)" in browser,
            "recheck shown category under current active lease before homepage")
    require(browser.count("goTo(") == 3 and
            "private void go() { goTo(address.getText().toString()); }" in browser and
            browser.count("web.loadUrl(") == 1,
            "only original entered address and clicked homepage enter same load path")
    go=browser.split("private void goTo(String input)",1)[1].split("private void invalidatePage",1)[0]
    require("!owner()" in go and "!locallyForeground()" in go and "if (blocked)" in go and
            "WebPolicy.address(input)" in go and "web.loadUrl(target)" in go,
            "shared checked HTTPS navigation path")

def main():
    h=(JAVA/"HomeActivity.java").read_text()
    b=(JAVA/"BrowserActivity.java").read_text()
    verify(h,b)
    for x,y in [
        (h+"\n// negative mutation\nloadUrl(\"https://test.invalid/\");",b),
        (h,b.replace("super.onCreate(state);", "super.onCreate(state); openPlatformHome();",1)),
        (h,b.replace("!platform.id.equals(app.registry().category(lease))","false")),
        (h,b.replace('if (blocked) { ui.notice("请先允许新请求"); return; }',"")),
    ]:
        try: verify(x,y)
        except ValueError: continue
        raise AssertionError("negative navigation mutation accepted")
    print("PLATFORM_MANUAL_ENTRY_SOURCE_PASS negative_controls=4 engine=NOT_TESTED")

if __name__ == "__main__":
    main()
