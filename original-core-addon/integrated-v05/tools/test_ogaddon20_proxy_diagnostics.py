#!/usr/bin/env python3
"""Native host controls and real-tab source checks. Not a proxy connectivity test."""
from pathlib import Path
p=Path(__file__).resolve().parents[1]/"library/src/main/java/com/omnigate/integrated"
d=(p/"FoxyProxyDiagnostics.java").read_text()
s=(p/"CompatSettingsActivity.java").read_text()
b=(p/"IsolatedGeckoBrowser.java").read_text()
o=(p/"ClaudeFloatingOverlay.java").read_text()
f=(p/"GeckoPageFailureUi.java").read_text()
for x in ('ERROR_PROXY_CONNECTION_REFUSED','ERROR_UNKNOWN_PROXY_HOST','ERROR_NET_TIMEOUT','ERROR_SECURITY_BAD_CERT','getMethod("setTabActive"', 'getMethod("loadUri",String.class)', 'api.ipify.org', 'GeckoPageFailureUi.detail'):
    assert x in d,x
assert 'FoxyProxyDiagnostics.checkIp(this,session)' in s
assert 'content/options.html?log' in s
assert 'FoxyProxyDiagnostics.install(this,session,diagnostic)' in s
assert 'FoxyProxyDiagnostics.tabActive(session,true)' in s
assert 'FoxyProxyDiagnostics.tabActive(timezoneAddonSession,false)' in s
assert 'FoxyProxyDiagnostics.tabActive(created,true)' in b
assert 'FoxyProxyDiagnostics.tabActive(prior,false)' in b
assert 'session==owner&&ownsLiveSession(owner))navigateTo(FoxyProxyDiagnostics.IP_TEST)' in b
assert 'FoxyProxyDiagnostics.tabActive(session,!value)' in o
assert 'FoxyProxyDiagnostics.tabActive(old,false)' in o
assert 'FoxyProxyDiagnostics.explanation(failure)' in f
for x in ('OkHttp','HttpURLConnection','getCookies(', 'setProxyOverride(', 'evaluateJavascript(', 'TrustManager','HostnameVerifier'):
    assert x not in d,x
assert 'PAC 在此 Android 内核不受支持' in s
assert '容器规则尚未验证与 OmniPaws 空间对应' in s
print("OGADDON20_NATIVE_IP_LOG_AND_REAL_TAB_SOURCE=PASS")
print("OGADDON20_ACTUAL_PROXY_ROUTING_AND_CONTAINER_PERSISTENCE=NOT_TESTED")
