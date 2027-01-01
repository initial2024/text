"""Validate the actual AGP source-stage merged Android manifest, never an APK."""
import copy
import sys
import xml.etree.ElementTree as ET

NS = "{http://schemas.android.com/apk/res/android}"
PACKAGE = "app.omnipaws.browser"


def require(value, description):
    if not value:
        raise ValueError(description)


def verify(root):
    require(root.tag == "manifest" and root.get("package") == PACKAGE, "package")
    sdk = root.findall("uses-sdk")
    require(len(sdk) == 1 and sdk[0].get(NS + "minSdkVersion") == "28"
            and sdk[0].get(NS + "targetSdkVersion") == "35", "SDK")
    perms = [e.get(NS + "name") for e in root.findall("uses-permission")]
    require(len(perms) == 5 and set(perms) == {"android.permission." + x for x in
            ("INTERNET", "CAMERA", "RECORD_AUDIO", "ACCESS_COARSE_LOCATION", "USE_BIOMETRIC")},
            "permissions")
    require(not root.findall("uses-permission-sdk-23") and not root.findall("uses-permission-sdk-m"),
            "alternate permission grants")
    apps = root.findall("application")
    require(len(apps) == 1, "application count")
    app = apps[0]
    require(app.get(NS + "name") == PACKAGE + ".PawsApp", "application class")
    for name in ("allowBackup", "fullBackupContent", "usesCleartextTraffic"):
        require(app.get(NS + name) == "false", name)
    require(app.get(NS + "dataExtractionRules") == "@xml/no_transfer", "backup rules")
    activities = app.findall("activity")
    require(len(activities) == 10 and len(list(app)) == 10, "unexpected application component")
    byname = {a.get(NS + "name"): a for a in activities}
    home = byname.get(PACKAGE + ".HomeActivity")
    require(home is not None and home.get(NS + "exported") == "true"
            and home.get(NS + "launchMode") == "singleTask" and not home.get(NS + "process"),
            "launcher ownership")
    require(len(home.findall("intent-filter")) == 1, "launcher filter count")
    fil = home.find("intent-filter")
    require(len(list(fil)) == 2 and fil.find("action").get(NS + "name") == "android.intent.action.MAIN"
            and fil.find("category").get(NS + "name") == "android.intent.category.LAUNCHER",
            "launcher filter")
    for slot in range(1, 9):
        a = byname.get(PACKAGE + ".BrowserActivity$Space" + str(slot))
        require(a is not None and a.get(NS + "exported") == "false"
                and a.get(NS + "process") == ":space" + str(slot) and len(list(a)) == 0,
                "space component " + str(slot))
        require(a.get(NS + "supportsPictureInPicture") != "true", "webpage must never enter PiP")
    card = byname.get(PACKAGE + ".ReturnCardActivity")
    require(card is not None and card.get(NS + "exported") == "false" and
            not card.get(NS + "process") and len(list(card)) == 0 and
            card.get(NS + "supportsPictureInPicture") == "true" and
            card.get(NS + "resizeableActivity") == "true" and
            card.get(NS + "showWhenLocked") == "false" and
            card.get(NS + "turnScreenOn") == "false", "private native return card")
    require(app.get(NS + "supportsPictureInPicture") != "true" and
            home.get(NS + "supportsPictureInPicture") != "true", "PiP not inherited")


def main():
    root = ET.parse(sys.argv[1]).getroot()
    verify(root)
    mutations = [
        lambda r: r.set("package", "different.package"),
        lambda r: r.find("application").set(NS + "usesCleartextTraffic", "true"),
        lambda r: r.find("application").set(NS + "allowBackup", "true"),
        lambda r: r.find("application").findall("activity")[1].set(NS + "exported", "true"),
        lambda r: r.find("application").findall("activity")[2].set(NS + "process", ":space1"),
        lambda r: ET.SubElement(r.find("application"), "service"),
        lambda r: ET.SubElement(r, "uses-permission", {NS + "name": "android.permission.READ_CONTACTS"}),
        lambda r: r.find("application").findall("activity")[-1].set(NS + "exported", "true"),
        lambda r: r.find("application").findall("activity")[-1].set(NS + "showWhenLocked", "true"),
        lambda r: r.find("application").findall("activity")[1].set(NS + "supportsPictureInPicture", "true"),
        lambda r: r.find("application").findall("activity")[-1].set(NS + "supportsPictureInPicture", "false"),
        lambda r: r.find("application").set(NS + "supportsPictureInPicture", "true"),
    ]
    for mutate in mutations:
        changed = copy.deepcopy(root)
        mutate(changed)
        try:
            verify(changed)
        except ValueError:
            continue
        raise AssertionError("negative manifest control accepted")
    print("WEBVIEW_MERGED_MANIFEST_PASS activities=10 private_spaces=8 return_card=1 negative_controls=12")


if __name__ == "__main__":
    main()
