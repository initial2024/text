"""Browser source + compiled boundary checks. No emulator, socket or APK required."""
from pathlib import Path
import sys
import tempfile
import subprocess
import unittest
from xml.etree import ElementTree as ET

from profile_sources import ROOT, PACKAGE, JAVA, reviewed, sources

ANDROID = "{http://schemas.android.com/apk/res/android}"
MANIFEST = ROOT / "browser/src/main/AndroidManifest.xml"
GENERATED = ROOT / "browser/build/generated/browser/java"
FORBIDDEN = (
    "SidecarService", "SidecarProxyServer", "GatewayApp", "AutoStartRuntime", "LocalProxyRuntime",
    "RelayRuntime", "CloudflareRelayClient", "NativeRelayPanel", "RelayQuickSettings", "ApiQuickPanel",
    "MainAccountRequestGuard", "NativeModelSwitch", "AttachmentApiBridge", "OverlayDocumentPickerActivity",
    "OverlayTextClient", "OverlayUploadClient", "OriginalCoreBridge", "LocalHourlyApiQuota", "ApiServer",
    "java/net/ServerSocket", "java/nio/channels/ServerSocketChannel", "java/net/DatagramSocket",
    "java/net/Socket", "android/net/LocalServerSocket", "startService", "startForegroundService",
    "bindService", "okhttp3/", "okio/", "WebSocket", "/v1/chat/completions", "127.0.0.1:8787",
    "127.0.0.1:1601", "requestNativeTarget", "toggleAutomaticBudget", "voluntaryBrowserSwitchPermitted",
)


def reject_gateway(data):
    for token in FORBIDDEN:
        if token.encode() in data:
            raise ValueError("Browser code references " + token)


def components(root):
    return sorted((c.tag, sorted(c.attrib.items())) for c in root.find("application"))


def manifest_gate(root):
    # Compare the library contracts only. Do not substitute for the real host.
    old = ET.parse(ROOT.parent / "library/src/main/AndroidManifest.xml").getroot()
    app = old.find("application")
    for node in list(app):
        if node.get(ANDROID+"name") in {"com.omnigate.integrated.SidecarService",
                                        "com.omnigate.integrated.OverlayDocumentPickerActivity"}:
            app.remove(node)
    if components(root) != components(old) or root.find("application").attrib != app.attrib:
        raise ValueError("Unexpected manifest components")
    if root.findall(".//service") or root.findall(".//intent-filter"):
        raise ValueError("Unexpected service or intent filter")
    if [p.get(ANDROID+"name") for p in root.findall("uses-permission")] != ["android.permission.INTERNET"]:
        raise ValueError("Unexpected permissions")


class BrowserChecks(unittest.TestCase):
    def test_manifest(self):
        manifest_gate(ET.parse(MANIFEST).getroot())

    def test_reject_service_and_permission(self):
        for kind in ("service", "uses-permission", "intent-filter"):
            root = ET.parse(MANIFEST).getroot()
            parent = root if kind == "uses-permission" else root.find("application")
            ET.SubElement(parent, kind, {ANDROID+"name": "probe"})
            with self.assertRaises(ValueError):
                manifest_gate(root)

    def test_mixed_source_drift_rejected(self):
        for name in ("OmniGateHomeActivity", "CompatBootstrapProvider",
                     "CompatSettingsActivity", "IsolatedGeckoBrowser"):
            with self.assertRaises(ValueError):
                reviewed(name, (JAVA/(name+".java")).read_text(encoding="utf-8") + "\n")

    def test_no_stale_or_extra_generated_code(self):
        self.assertEqual({PACKAGE/(n+".java"): data for n, data in sources().items()},
                         {p.relative_to(GENERATED): p.read_bytes() for p in GENERATED.rglob("*.java")})

    def test_extra_source_stops_sdk_entry(self):
        with tempfile.TemporaryDirectory() as tmp:
            check = [sys.executable, "-B", ROOT/"profile_sources.py"]
            generated = Path(tmp)/"java"
            subprocess.run([*check, generated], check=True, capture_output=True)
            subprocess.run([*check, "--check", generated], check=True)
            (generated/"OldListener.java").write_text("class OldListener {}")
            stale = subprocess.run([*check, "--check", generated], capture_output=True)
            self.assertNotEqual(stale.returncode, 0)
            self.assertIn(b"Stale or unexpected Java inputs", stale.stderr)

    def test_shared_security_files_unchanged(self):
        for name in ("AccountBrowserStore AccountBrowserSlots AccountMetadataStore AccountStorageCleaner "
                     "GuestFileLease NativePrimaryContextHook LocalPasswordCenter GeckoBrowserDownloads "
                     "GeckoVaultFormHint GeckoSelectionControls GeckoScopedPermissionGate GeckoFilePickerActivity "
                     "GeckoUploadStaging GeckoPageTranslate OfflineMlKitBridge").split():
            file = name + ".java"
            self.assertEqual((JAVA/file).read_bytes(), (GENERATED/PACKAGE/file).read_bytes())

    def test_reject_compiled_gateway_markers(self):
        for token in FORBIDDEN:
            with self.assertRaises(ValueError):
                reject_gateway(b"\xca\xfe\xba\xbe\x00" + token.encode() + b"\x00")

    def test_all_compiled_browser_classes(self):
        classes = list(CLASSES.rglob("*.class"))
        self.assertEqual(set(sources()), {p.stem.split("$")[0] for p in classes})
        for path in classes:
            self.assertEqual(path.parent, CLASSES/PACKAGE)
            code = path.read_bytes()
            self.assertTrue(code.startswith(b"\xca\xfe\xba\xbe"))
            reject_gateway(code)

    def test_browser_and_translation_entrypoints(self):
        for name, tokens in {
            "CompatBootstrapProvider": "AccountBrowserStore GuestFileLease registerActivityLifecycleCallbacks",
            "OmniGateSplashActivity": "OmniGateHomeActivity",
            "OmniGateHomeActivity": "IsolatedGeckoBrowser showPicker AccountManagerUi LocalPasswordCenter",
            "CompatSettingsActivity": "openPasswordMode requestVaultAuthentication openTimezoneAddonActivityMode",
            "IsolatedGeckoBrowser": "GeckoPageTranslate showMenu GeckoScopedPermissionGate contextId "
                                    "GeckoUploadStaging GeckoBrowserDownloads GeckoWindowScope GeckoVaultFormHint",
            "GeckoPageTranslate": "OfflineMlKitBridge isAuthorized isPackaged",
            "OfflineMlKitBridge": "offlinemlkit.MlKitTranslationRuntime translate",
        }.items():
            code = (CLASSES/PACKAGE/(name+".class")).read_bytes()
            # Include only this owner's callbacks, including the splash Runnable.
            code += b"".join(p.read_bytes() for p in (CLASSES/PACKAGE).glob(name+"$*.class"))
            for token in tokens.split():
                self.assertTrue(token.encode() in code, name+" missing "+token)


if __name__ == "__main__":
    CLASSES = Path(sys.argv.pop(1))
    unittest.main(verbosity=2)
