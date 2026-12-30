#!/usr/bin/env python3
"""Playwright Firefox desktop controls. No existing browser or profile accepted."""
import json
import tempfile
import threading
from contextlib import ExitStack, closing
from http.client import HTTPConnection
from pathlib import Path
from playwright.sync_api import sync_playwright
from server import Lab
from device_report import validate_probe

NAMES = ("cookie", "localStorage", "indexedDB", "cacheStorage", "registration", "controller", "message", "httpCache")
# Do not intercept page requests with Playwright routing. Routing disables
# HTTP caching. Instead deny external HTTP(S) via an unused loopback proxy.
PREFS = {
    # Exercise disk cache explicitly in both synthetic persistent profiles.
    "browser.cache.disk.enable": True, "browser.cache.disk.smart_size.enabled": False,
    "browser.cache.disk.capacity": 32768,
    "network.proxy.type": 1, "network.proxy.http": "127.0.0.1", "network.proxy.http_port": 9,
    "network.proxy.ssl": "127.0.0.1", "network.proxy.ssl_port": 9,
    "network.proxy.no_proxies_on": "127.0.0.1", "network.dns.disablePrefetch": True,
    "network.prefetch-next": False, "network.captive-portal-service.enabled": False,
    "network.connectivity-service.enabled": False, "app.update.auto": False,
    "datareporting.healthreport.uploadEnabled": False,
}


def fixture_checks(lab):
    for method, path, headers, status in [
        ("GET", "/", {}, 403),
        ("GET", lab.prefix, {"Host": "other.invalid"}, 403),
        ("GET", lab.prefix, {"Sec-Fetch-Site": "cross-site"}, 403),
        ("GET", lab.prefix + "../server.py", {}, 404),
        ("POST", lab.prefix + "cookie", {"X-Probe-Seed": "A"}, 403),
        ("POST", lab.prefix + "cookie", {"Origin": lab.origin, "X-Probe-Seed": "X"}, 403),
        ("GET", lab.prefix + "http-item", {}, 200),
    ]:
        with closing(HTTPConnection("127.0.0.1", lab.server_port, timeout=5)) as conn:
            conn.request(method, path, headers=headers)
            response = conn.getresponse()
            if response.status != status or response.getheader("Set-Cookie"):
                raise AssertionError("unexpected fixture response")
            if status == 200 and response.read() != b"empty":
                raise AssertionError("network miss must not fabricate a cache hit")
    print("FIXTURE PASS checks=7")


def exercise(lab, firefox, profiles):
    observations, outside = [], []

    def open_page(context):
        page = context.new_page()
        page.on("request", lambda request: outside.append(True) if not request.url.startswith(lab.url) else None)
        page.on("response", lambda response: print("Fixture response", response.status) if response.status >= 400 else None)
        page.goto(lab.url, wait_until="load")
        return page

    def run(page, role, action, expected, step):
        page.select_option("#role", role)
        page.click("#" + action)
        page.locator("#report:not(:empty)").wait_for(state="attached", timeout=55000)
        result = json.loads(page.locator("#report").text_content())
        verdict = validate_probe(result, role, action)
        rows = result["rows"]
        status = "OK" if expected in {"MATCH", "EMPTY"} else "REFUSED" if action == "seed" else "CHECK"
        counts = result["counts"]
        delta = [v["after"] - v["before"] for v in counts]
        print(step, role, action, result["status"], *rows, "HTTP_NETWORK", delta, flush=True)
        required = [1, 1, 0] if action == "seed" and expected == "MATCH" else [int(expected == "EMPTY")]
        if (step == "process-restart" and rows == ["MATCH"] * 7 + ["MISSING"] and delta == [1]
                and result == {"action": action, "role": role, "status": "CHECK", "rows": rows, "counts": counts}):
            print("RESTART HTTP CACHE MISS — persistence not demonstrated", role, flush=True)
            observations.extend(rows)
            return
        if expected in {"EMPTY", "MATCH"} and verdict != "PASS":
            raise AssertionError("positive probe evidence missing at " + step)
        if delta != required:
            raise AssertionError("HTTP cache control failed at " + step)
        if (result["action"] != action or result["role"] != role or result["status"] != status
                or rows != [expected] * len(NAMES)):
            raise AssertionError("unexpected storage results at " + step)
        observations.extend(rows)

    def profile(name):
        return firefox.launch_persistent_context(str(profiles / name), headless=True,
                                                firefox_user_prefs=PREFS)

    print("ORDER", *NAMES)
    with ExitStack() as stack:
        a = profile("A")
        stack.callback(a.close)
        b = profile("B")
        stack.callback(b.close)
        print("DESKTOP Firefox", a.browser.version if a.browser else "persistent")
        pa, pb = open_page(a), open_page(b)
        run(pa, "A", "blank", "EMPTY", "fresh")
        run(pa, "A", "seed", "MATCH", "initialize")
        run(pb, "B", "blank", "EMPTY", "after-A")
        run(pb, "B", "seed", "MATCH", "initialize")
        # Negative controls deliberately mislabel an existing test profile.
        run(pa, "B", "check", "FOREIGN", "same-profile-control")
        run(pa, "B", "seed", "FOREIGN", "refuse-foreign-write")
        run(pa, "A", "seed", "UNEXPECTED", "refuse-repeat-write")
        run(pa, "A", "check", "MATCH", "unchanged")
        with firefox.launch(headless=True, firefox_user_prefs=PREFS) as browser:
            guest = browser.new_context()
            pg = open_page(guest)
            run(pg, "G", "blank", "EMPTY", "guest-new")
            run(pg, "G", "seed", "MATCH", "guest-initialize")
            run(pg, "A", "check", "FOREIGN", "guest-control")
            run(pg, "G", "check", "MATCH", "guest-return")
            for role, context, page in [("A", a, pa), ("B", b, pb)]:
                tab = open_page(context)
                page.close()
                run(tab, role, "check", "MATCH", "new-tab")
                tab.reload()
                run(tab, role, "check", "MATCH", "reload")
            guest.close()
            with browser.new_context() as other:
                run(open_page(other), "G", "blank", "EMPTY", "guest-replaced")
    for role in ("A", "B"):
        with profile(role) as context:
            run(open_page(context), role, "check", "MATCH", "process-restart")
    # A separate comparison using contexts within one desktop Firefox instance.
    # Playwright contexts are not Android guest sessions or GeckoView contextIds.
    with firefox.launch(headless=True, firefox_user_prefs=PREFS) as browser:
        with browser.new_context() as ca, browser.new_context() as cb:
            left, right = open_page(ca), open_page(cb)
            run(left, "A", "seed", "MATCH", "shared-browser-A")
            run(right, "B", "blank", "EMPTY", "shared-browser-after-A")
            run(right, "B", "seed", "MATCH", "shared-browser-B")
            with browser.new_context() as visitor:
                transient = open_page(visitor)
                run(transient, "G", "blank", "EMPTY", "shared-browser-guest")
                run(transient, "G", "seed", "MATCH", "shared-browser-guest")
            run(left, "A", "check", "MATCH", "shared-browser-A-return")
            run(right, "B", "check", "MATCH", "shared-browser-B-return")
    # Negative controls for blocked APIs and deliberately uncacheable HTTP.
    with firefox.launch(headless=True, firefox_user_prefs={**PREFS, "dom.serviceWorkers.enabled": False}) as browser:
        with browser.new_context() as context:
            page = open_page(context)
            page.select_option("#role", "A")
            page.click("#seed")
            page.locator("#report:not(:empty)").wait_for(state="attached")
            result = json.loads(page.locator("#report").text_content())
            if result["status"] != "REFUSED" or result["rows"][4:7] != ["UNKNOWN"] * 3:
                raise AssertionError("unavailable worker APIs must not pass")
            print("BLOCKED API CONTROL — write refused, three UNKNOWN results")
    lab.cacheable = False
    try:
        with firefox.launch(headless=True, firefox_user_prefs=PREFS) as browser:
            with browser.new_context() as context:
                page = open_page(context)
                page.select_option("#role", "A")
                page.click("#seed")
                page.locator("#report:not(:empty)").wait_for(state="attached")
                result = json.loads(page.locator("#report").text_content())
                delta = [x["after"] - x["before"] for x in result["counts"]]
                if result["status"] != "CHECK" or result["rows"] != ["MATCH"] * 7 + ["MISSING"] or delta != [1, 1, 1]:
                    raise AssertionError("a cold cache must not pass")
                print("NO-STORE CONTROL — MISSING, HTTP_NETWORK", delta)
    finally:
        lab.cacheable = True
    if outside:
        raise AssertionError("out-of-fixture page request")
    if len(observations) != 208 or observations.count("FOREIGN") != 24:
        raise AssertionError("incomplete matrix")
    print("DESKTOP observations=%d expected_foreign=%d restart_cache_misses=%d page_requests_outside=0 ANDROID=NOT_TESTED"
          % (len(observations), observations.count("FOREIGN"), observations.count("MISSING")))


if __name__ == "__main__":
    with Lab() as lab, tempfile.TemporaryDirectory(prefix="omnipaws-lab-") as folder:
        thread = threading.Thread(target=lab.serve_forever, daemon=True)
        thread.start()
        try:
            fixture_checks(lab)
            with sync_playwright() as driver:
                exercise(lab, driver.firefox, Path(folder))
        finally:
            lab.shutdown()
            thread.join(timeout=5)
