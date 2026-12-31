#!/usr/bin/env python3
"""Materialize only the browser library's reviewed Java sources into a new directory.

The original source gate protects the integrated version, including mixed UI
classes. Keep those files intact. A changed mixed class needs an explicit review
of every retained region before updating its pin. No fallback to a full build.
"""
from hashlib import sha256
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parent
PACKAGE = Path("com/omnigate/integrated")
JAVA = ROOT.parent / "library/src/main/java" / PACKAGE
SHARED = (ROOT / "shared.txt").read_text(encoding="utf-8").split()
PINS = {
    "CompatBootstrapProvider": "3cf333378f446a3db78865d9714364e3791f689a59f6c6fe6526c5a7d1ac57c7",
    "CompatSettingsActivity": "b682edf79599d6aaff3b7b05b87c505b88510d1e8ab231e73625627f8bbd0561",
    "IsolatedGeckoBrowser": "7233e7f353c61ecbd55e0c8a94433d1aca60ecaaaca4d71001bcd5545ad3839f",
    "OmniGateHomeActivity": "e18d3fb067948d7749ac8ef371cb4da7ca871890a732c9ef11494f9d89793408",
}


def reviewed(name, text):
    if sha256(text.encode()).hexdigest() != PINS[name]:
        raise ValueError("Review browser boundaries before changing " + name)
    return text


def omit(text, start, stop, replacement=""):
    """Remove a reviewed, non-empty interval. Keep the stop anchor."""
    if text.count(start) != 1:
        raise ValueError("Missing or ambiguous start " + start)
    left = text.index(start)
    right = text.index(stop, left + len(start)) if stop else len(text)
    return text[:left] + replacement + text[right:]


def provider(s):
    # Keep space protection, guest leases and language synchronization.
    s = omit(s, "/**", "public final class CompatBootstrapProvider")
    s = omit(s, "        GatewayApp.initialize(", "        AccountBrowserStore.")
    s = omit(s, "        // App-process only:", "        if(!(app instanceof")
    s = omit(s, "                        AutoStartRuntime.", "                        // A user")
    s = omit(s, "                    if(!isOriginalUi(a))return;", "                @Override public void onActivityCreated",
             """                }
                @Override public void onActivityPaused(Activity a) {}
                @Override public void onActivityDestroyed(Activity a) {}
""")
    return s


def home(s):
    s = omit(s, "/**", "public final class OmniGateHomeActivity")
    s = omit(s, "    private TextView localStatus", "    private int dp(",
             "    private TextView accountStatus;\n")
    s = omit(s, "        LinearLayout mode=", '        button(main,"应用界面语言',
             """        LinearLayout main=card(page);
        add(main,txt("浏览器与翻译",19,INK,true),7);
        add(main,txt("在网页工具菜单选择翻译。首次下载离线模型需要你的确认。",13,MUTED,false),12);
""")
    s = omit(s, "        // Browser and account controls", "        if(b!=null)")
    s = omit(s, "        network.setAlpha", "    }\n    @Override protected void onSaveInstanceState")
    s = omit(s, "        AutoStartRuntime.onActivityVisible", "        if(accountStatus!=null)")
    return omit(s, '            accountStatus.setText("独立账号："', None,
                """            accountStatus.setText("独立账号："+label);
        }
    }
}
""")


def settings(s):
    # Keep the original secure vault, extension window, IME and result guard.
    s = omit(s, "import org.json.JSONArray;", "public final class CompatSettingsActivity")
    s = omit(s, "    private static final String LOCAL_URL", "    static final String EXTRA_TIMEZONE")
    s = omit(s, "    private static final int PICK_DOCUMENT", "    private boolean timezoneAddonMode")
    s = omit(s, "    private EditText upstreamKey", "    private int dp(")
    s = omit(s, "    private LinearLayout rowButtons", "    private void toast(")
    s = omit(s, "        GatewayApp.initialize(", "        if(openTimezoneAddonActivityMode())")
    s = omit(s, '        margin(hero, text("网关', "        Button accountEntry=")
    s = omit(s, '        margin(page,text("DeepSeek /', "        Button addonEntry=")
    s = omit(s, "        Button advancedEntry=", "    @Override protected void onDestroy", "    }\n\n")
    s = omit(s, "        pendingPicker=null;\n        selectedOwner=null;", "        if(timezoneAddonMode)")
    s = omit(s, "        if(selectedOwner!=null", "        OmniGateBrowserLanguage.syncIfExisting")
    s = omit(s, "        if (localBadge != null", "    @Override protected void onActivityResult", "    }\n\n")
    return omit(s, "        if(passwordMode||requestCode != PICK_DOCUMENT", None, "    }\n}\n")


def browser(s):
    # No model handoff or automatic switching without the gateway's permission
    # circuit. Remove the coupled controls and actions together. Never stub the
    # permission check, change stored budgets or rewrite session ownership.
    s = s.replace("    private final Button autoToggle;\n", "")
    s = s.replace("隔离账号空间 · 与原版 8787 主执行登录独立", "独立网页空间 · 手动选择账号")
    s = omit(s, '            : "次数仅来自手动确认', "        instructions.setTextColor",
             '            : "仅在你选择时打开网页，不自动切换或发送消息。");\n')
    s = omit(s, '        autoToggle=button(', '        budgetActions.addView(configure,')
    s = omit(s, "        budgetActions.addView(autoToggle,", "        details.addView(budgetActions);")
    s = omit(s, "        Button mainTarget=", "        display=new FrameLayout")
    s = omit(s, "        boolean enabled=AccountBrowserStore.autoBudgetSwitch(host,provider);\n        int current",
             "        long now=System.currentTimeMillis();")
    s = omit(s, "        int apiAttempts=", "        StringBuilder counts=")
    s = omit(s, '            "\\n本地网关 API', "    }\n    private void configureBudget",
             '            "\\n仅展示本地历史记录。浏览版不记网关次数，也不自动切换账号。");\n')
    return omit(s, "    private void toggleAutomaticBudget()", "    private void renderTabs()")


def sources():
    if SHARED != sorted(set(SHARED)) or any(not item.isidentifier() for item in SHARED):
        raise ValueError("Invalid shared source list")
    if PINS.keys() & set(SHARED):
        raise ValueError("Mixed sources cannot be copied wholesale")
    files = {n: (JAVA / (n + ".java")).read_bytes() for n in SHARED}
    for name, select in (("CompatBootstrapProvider", provider), ("OmniGateHomeActivity", home),
                         ("CompatSettingsActivity", settings), ("IsolatedGeckoBrowser", browser)):
        data = (JAVA / (name + ".java")).read_text(encoding="utf-8")
        files[name] = select(reviewed(name, data)).encode()
    return files


if __name__ == "__main__":
    files = sources()
    if len(sys.argv) == 3 and sys.argv[1] == "--check":
        root = Path(sys.argv[2])
        expected = {PACKAGE / (n + ".java"): body for n, body in files.items()}
        if expected != {p.relative_to(root): p.read_bytes() for p in root.rglob("*.java")}:
            raise ValueError("Stale or unexpected Java inputs, rerun browser-only/verify.sh")
        sys.exit(0)
    if len(sys.argv) != 2:
        raise SystemExit("Usage: profile_sources.py [--check] directory")
    output = Path(sys.argv[1])
    output.mkdir(parents=True, exist_ok=False)
    (output / PACKAGE).mkdir(parents=True)
    for name, data in files.items():
        (output / PACKAGE / (name + ".java")).write_bytes(data)
    print("BROWSER_SOURCES shared=%d reviewed=%d" % (len(SHARED), len(PINS)))
