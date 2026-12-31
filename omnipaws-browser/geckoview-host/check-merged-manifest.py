"""Inspect the actual temporary AGP merged manifest; no device or packaged artifact."""
import copy
import hashlib
import json
import sys
import xml.etree.ElementTree as ET

N = "{http://schemas.android.com/apk/res/android}"
P = "app.omnipaws.geckobrowser"


def canonical(node):
    children = sorted((canonical(x) for x in node), key=lambda x: json.dumps(x, sort_keys=True))
    return [node.tag, sorted(node.attrib.items()), (node.text or "").strip(), children]


def digest(node):
    return hashlib.sha256(json.dumps(canonical(node), ensure_ascii=False,
                                     separators=(",", ":")).encode()).hexdigest()


def require(ok, label):
    if not ok:
        raise ValueError(label)


def check(root, expected):
    require(root.tag == "manifest" and root.get("package") == P, "package")
    app = root.find("application")
    require(app is not None, "application")
    for k in ("allowBackup", "fullBackupContent", "usesCleartextTraffic"):
        require(app.get(N + k) == "false", k)
    require(app.get(N + "dataExtractionRules") == "@xml/no_transfer", "data extraction")
    sdk = root.find("uses-sdk")
    require(sdk.get(N + "minSdkVersion") == "28" and sdk.get(N + "targetSdkVersion") == "35", "SDK")
    uses = [x.get(N + "name") for x in root.findall("uses-permission")]
    permission = P + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
    require(len(uses) == 5 and set(uses) == {permission, "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE", "android.permission.WAKE_LOCK",
            "android.permission.MODIFY_AUDIO_SETTINGS"}, "permissions")
    declared = root.findall("permission")
    require(len(declared) == 1 and declared[0].get(N + "name") == permission and
            declared[0].get(N + "protectionLevel") == "signature", "receiver permission")
    services = app.findall("service")
    require(len(services) == 89 and len({x.get(N + "process") for x in services}) == 89
            and all(x.get(N + "exported") == "false" and x.get(N + "process", "").startswith(":")
                    for x in services)
            and sum(x.get(N + "isolatedProcess") == "true" for x in services) == 42
            and sum(x.get(N + "isolatedProcess") == "false" for x in services) == 47, "services")
    activities = {x.get(N + "name"): x for x in app.findall("activity")}
    require(set(activities) == {"app.omnipaws.browser.GeckoHostActivity",
            "com.google.android.gms.common.api.GoogleApiActivity"}, "activities")
    home = activities["app.omnipaws.browser.GeckoHostActivity"]
    require(home.get(N + "exported") == "true" and home.get(N + "launchMode") == "singleTask"
            and not home.get(N + "process") and len(home.findall("intent-filter")) == 1, "launcher")
    require(activities["com.google.android.gms.common.api.GoogleApiActivity"].get(N + "exported")
            == "false", "google api activity")
    providers = {x.get(N + "name"): x for x in app.findall("provider")}
    require(set(providers) == {"org.mozilla.gecko.GeckoClipboardContentProvider",
            "androidx.startup.InitializationProvider"}, "providers")
    for name, suffix in (("org.mozilla.gecko.GeckoClipboardContentProvider", ".clipboard"),
                         ("androidx.startup.InitializationProvider", ".androidx-startup")):
        require(providers[name].get(N + "exported") == "false"
                and providers[name].get(N + "authorities") == P + suffix, "provider boundary")
    receivers = app.findall("receiver")
    require(len(receivers) == 1 and receivers[0].get(N + "name") ==
            "androidx.profileinstaller.ProfileInstallReceiver" and receivers[0].get(N + "exported")
            == "true" and receivers[0].get(N + "permission") == "android.permission.DUMP",
            "protected profile receiver")
    require(not app.findall("activity-alias"), "activity alias")
    require(digest(root) == expected, "exact canonical manifest projection changed")


def main():
    r = ET.parse(sys.argv[1]).getroot()
    expected = sys.argv[2]
    check(r, expected)
    mutations = (
        lambda x: x.set("package", "app.omnipaws.browser"),
        lambda x: x.find("application").set(N + "allowBackup", "true"),
        lambda x: x.find("application").find("service").set(N + "exported", "true"),
        lambda x: x.find("application").find("provider").set(N + "exported", "true"),
        lambda x: x.find("application").find("receiver").attrib.pop(N + "permission"),
        lambda x: ET.SubElement(x, "uses-permission", {N + "name": "android.permission.CAMERA"}),
        lambda x: x.find("application").find("activity").set(N + "process", ":other"),
    )
    for change in mutations:
        n = copy.deepcopy(r)
        change(n)
        try:
            check(n, expected)
        except ValueError:
            continue
        raise AssertionError("negative manifest check accepted")
    print("GECKO_HOST_MERGED_MANIFEST_PASS services=89 isolated=42 providers=2 "
          "activities=2 protected_receivers=1 negative_controls=7 projection=" + expected)


if __name__ == "__main__":
    main()
