"""Check the actual merged release manifest, compiled entry points and offline tool inputs."""
import hashlib
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "app.omnipaws.browser"
ANDROID = "{http://schemas.android.com/apk/res/android}"
APP = ROOT / "app"
BUILD = APP / "build/intermediates"
CLASSES = BUILD / "javac/release/compileReleaseJavaWithJavac/classes"


def require(ok, why):
    if not ok:
        raise ValueError(why)


def check_manifest(doc):
    require(doc.get("package") == PACKAGE and doc.get(ANDROID + "versionCode") == "1", "wrong identity")
    sdk = doc.find("uses-sdk")
    require(sdk.get(ANDROID + "minSdkVersion") == "28" and
            sdk.get(ANDROID + "targetSdkVersion") == "35", "unexpected platform range")
    permissions = {item.get(ANDROID + "name") for item in doc if item.tag.startswith("uses-permission")}
    require(permissions == {"android.permission." + p for p in
                            ("INTERNET", "CAMERA", "RECORD_AUDIO", "ACCESS_COARSE_LOCATION", "USE_BIOMETRIC")}, "permission change")
    app = doc.find("application")
    require(app.get(ANDROID + "name") == PACKAGE + ".PawsApp", "missing process initializer")
    require(all(app.get(ANDROID + key) == "false" for key in
                ("allowBackup", "fullBackupContent", "usesCleartextTraffic")), "privacy flags")
    require(app.get(ANDROID + "dataExtractionRules") == "@xml/no_transfer", "transfer exclusions")
    require(all(item.tag == "activity" for item in app) and len(app) == 9, "unexpected component")
    activities = {item.get(ANDROID + "name"): item for item in app}
    home = activities.get(PACKAGE + ".HomeActivity")
    require(home is not None and home.get(ANDROID + "exported") == "true" and
            home.get(ANDROID + "process") is None, "launcher process")
    require(home.find("intent-filter/action").get(ANDROID + "name") == "android.intent.action.MAIN" and
            home.find("intent-filter/category").get(ANDROID + "name") == "android.intent.category.LAUNCHER",
            "launcher contract")
    for i in range(1, 9):
        entry = activities.get(PACKAGE + ".BrowserActivity$Space" + str(i))
        require(entry is not None and entry.get(ANDROID + "process") == ":space" + str(i)
                and entry.get(ANDROID + "exported") == "false" and not list(entry), "slot " + str(i))
    return sorted([*activities, app.get(ANDROID + "name")])


def check_palette():
    # Source color pairs only. This cannot establish measured layout or TalkBack behavior.
    text = (APP / "src/main/java/app/omnipaws/browser/Ui.java").read_text()
    values = re.findall(r"(\w+) = dark \? 0xff([a-f0-9]{6}) : 0xff([a-f0-9]{6});", text)
    pairs = [("ink", "bg"), ("muted", "bg"), ("ink", "surface"), ("muted", "surface"),
             ("teal", "bg"), ("teal", "mint"), ("teal", "surface"), ("onPrimary", "teal")]

    def luminance(rgb):
        channels = [v / 255 for v in bytes.fromhex(rgb)]
        linear = [c / 12.92 if c <= .04045 else ((c + .055) / 1.055) ** 2.4 for c in channels]
        return sum(a * b for a, b in zip(linear, (.2126, .7152, .0722)))

    ratios = []
    for dark, folder in ((True, "values-night"), (False, "values")):
        colors = {name: night if dark else day for name, night, day in values}
        style = ET.parse(APP / "src/main/res" / folder / "styles.xml").find("style")
        xml = {item.get("name"): item.text for item in style}
        require(xml["android:windowBackground"].lower() == "#" + colors["bg"], "background")
        require(xml["android:windowLightStatusBar"] == str(not dark).lower(), "status bar")
        for fg, bg in pairs:
            lo, hi = sorted([luminance(colors[fg]), luminance(colors[bg])])
            ratios.append((hi + .05) / (lo + .05))
    require(min(ratios) >= 4.5, "insufficient foreground contrast")
    print("PALETTE_PASS pairs=%d minimum=%.2f layout=NOT_TESTED" % (len(ratios), min(ratios)))


def main():
    check_palette()
    raw = (BUILD / "merged_manifests/release/processReleaseManifest/AndroidManifest.xml").read_bytes()
    names = check_manifest(ET.fromstring(raw))
    for name in names:
        path = CLASSES / (name.replace(".", "/") + ".class")
        require(path.is_file() and path.read_bytes()[:4] == bytes.fromhex("cafebabe"), name)
    for selector, prop, value in (("application", "allowBackup", "true"),
                                  ("application", "usesCleartextTraffic", "true"),
                                  ("application/activity[last()]", "process", ":space1"),
                                  ("application/activity[last()]", "exported", "true")):
        bad = ET.fromstring(raw)
        bad.find(selector).set(ANDROID + prop, value)
        try:
            check_manifest(bad)
        except ValueError:
            continue
        raise AssertionError("manifest mutation escaped: " + prop)
    bad = ET.fromstring(raw)
    ET.SubElement(bad, "uses-permission", {ANDROID + "name": "android.permission.READ_CONTACTS"})
    try:
        check_manifest(bad)
    except ValueError:
        pass
    else:
        raise AssertionError("unexpected permission escaped")
    print("MERGED_MANIFEST_PASS launcher=1 private_processes=8 mutation_rejections=5")
    graph = ET.parse(ROOT / "gradle/verification-metadata.xml")
    covered = {":".join(c.get(k) for k in ("group", "name", "version"))
               for c in graph.findall(".//{*}component")}
    locked = {l.partition("=")[0] for l in (ROOT / "buildscript-gradle.lockfile").read_text().splitlines()
              if l.endswith("=classpath")}
    require("com.android.tools.build:gradle:8.7.3" in locked and locked <= covered, "unverified build plugin")
    artifacts = graph.findall(".//{*}artifact")
    require(len(artifacts) >= len(locked) and all(any(re.fullmatch("[a-f0-9]{64}", e.get("value", ""))
                for e in a.findall("{*}sha256")) for a in artifacts), "unverified artifact")
    print("BUILD_INPUTS_PASS locked=%d metadata_components=%d artifacts=%d" %
          (len(locked), len(covered), len(artifacts)))
    digest = hashlib.sha256()
    classes = sorted(CLASSES.rglob("*.class"))
    for file in classes:
        digest.update(file.relative_to(CLASSES).as_posix().encode() + b"\0")
        digest.update(hashlib.sha256(file.read_bytes()).digest())
    for pattern in ("*.apk", "*.aab", "*.aar", "*.dex"):
        require(not list((APP / "build").rglob(pattern)), "unexpected binary output " + pattern)
    print("JAVA_OUTPUT files=%d classes=%d bytes=%d sha256=%s" %
          (len(list((APP / "src/main/java").rglob("*.java"))), len(classes),
           sum(p.stat().st_size for p in classes), digest.hexdigest()))
    print("SOURCE_VERIFY_PASS APK=NOT_BUILT DEVICE=NOT_TESTED MODEL=NOT_TESTED PROXY=DISABLED")


if __name__ == "__main__":
    main()
