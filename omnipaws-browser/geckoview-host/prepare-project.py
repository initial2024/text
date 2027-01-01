#!/usr/bin/env python3
"""Prepare or verify the exact independent Gecko source project, without running Gradle or downloading."""
from pathlib import Path
import argparse
import hashlib
import re

SHARED = (
    "Spaces", "WebPolicy", "Ui", "ClockPanel", "LocalTools", "EmailNote",
    "VaultKey", "DeviceTranslation", "PlatformGroup", "Ledger", "LedgerPanel", "DownloadStore", "ExportOutcome",
)
BACKEND = ("GeckoBrowserBackend", "GeckoBrowserState", "GeckoDownloadGate", "GeckoPermissionSnapshot", "GeckoEntryState", "GeckoLoadFeedback")
HOST = (
    "GeckoHostActivity", "GeckoHostLifecycle", "GeckoLobby", "GeckoLobbyGate",
    "GeckoManualTranslationPanel", "GeckoRouteGate", "GeckoRoutePreferences",
    "GeckoTranslationRequests", "GeckoPrivateDownload", "GeckoExportPlan", "GeckoFileExport", "GeckoHomePage", "GeckoHomePreferences", "GeckoToolGate",
)
RESOURCES = (
    "drawable/omnipaws_launcher_mark.xml", "drawable/omnipaws_launcher_mono.xml",
    "drawable/paw.xml", "mipmap-anydpi/ic_launcher.xml", "values-night/styles.xml",
    "values/launcher_icon.xml", "values/platform_strings.xml", "values/styles.xml",
    "xml/no_transfer.xml",
)
RECEIPT = "SOURCE_RECEIPT.tsv"

def fail(message):
    raise ValueError(message)

def safe_file(root, rel):
    path = root / rel
    if not path.is_file() or path.resolve() != path or path.is_symlink():
        fail("Missing or unsafe source input: " + rel)
    return path.read_bytes()

def require_exact(root, prefix, names):
    directory = root / prefix
    if not directory.is_dir() or directory.resolve() != directory:
        fail("Missing or unsafe source directory: " + prefix)
    seen = set()
    for item in directory.rglob("*"):
        if item.is_symlink():
            fail("Unexpected source symlink: " + str(item))
        if item.is_file():
            seen.add(item.relative_to(directory).as_posix())
    if seen != set(names):
        fail("Unreviewed source set change: " + prefix + " extra=" +
             str(sorted(seen - set(names))) + " missing=" + str(sorted(set(names) - seen)))

def project(root):
    root = root.resolve()
    files = {}
    origins = {}
    def put(target, source, replace=None):
        if target in files: fail("Duplicate generated path: " + target)
        data = safe_file(root, source)
        if replace:
            for old, new in replace:
                if data.count(old) != 1:
                    fail("Build identity template unexpectedly changed")
                data = data.replace(old, new)
        files[target] = data
        origins[target] = source

    graph = "geckoview-probe/gradle-check/"
    for name in ("settings.gradle", "gradle.properties", "probe/gradle.lockfile"):
        put(name, graph + name)
    put("probe/build.gradle", graph + "probe/build.gradle", (
        (b"applicationId='app.omnipaws.compileprobe'", b"applicationId='app.omnipaws.geckobrowser'"),
        (b"namespace='app.omnipaws.compileprobe'", b"namespace='app.omnipaws.browser'"),
        (b"versionName='0-source-only' }", b"versionName='0-source-only'; ndk { abiFilters 'arm64-v8a' } }"),
        (b"  compileOptions {", b"  packaging { jniLibs { useLegacyPackaging = false } }\n  compileOptions {"),
    ))
    files["probe/build.gradle"] += b"""
// Configuration policy only; final binary alignment/manifest and hashes require artifact checks.
tasks.register('checkPreparedNativePolicy') {
  doLast {
    if ((android.defaultConfig.ndk.abiFilters as Set) != (['arm64-v8a'] as Set))
      throw new GradleException('Unexpected standalone ABI set')
    if (android.packaging.jniLibs.useLegacyPackaging != false)
      throw new GradleException('Unexpected legacy native extraction policy')
    println('GECKO_NATIVE_CONFIG_PASS abi=arm64-v8a legacy=false packaging=NONE')
  }
}
"""
    put("probe/src/main/AndroidManifest.xml", "geckoview-host/AndroidManifest.source-check.xml")
    for prefix, names in (("geckoview-backend/src", BACKEND), ("geckoview-host/src", HOST)):
        require_exact(root, prefix, [n + ".java" for n in names])
    require_exact(root, "app/src/main/res", RESOURCES)
    java = "probe/src/main/java/app/omnipaws/browser/"
    for prefix, names in (
        ("app/src/main/java/app/omnipaws/browser", SHARED),
        ("geckoview-probe/src", ("GeckoProbeOwnership",)),
        ("geckoview-backend/src", BACKEND),
        ("geckoview-host/src", HOST),
    ):
        for n in names:
            put(java + n + ".java", prefix + "/" + n + ".java")
    for n in RESOURCES:
        put("probe/src/main/res/" + n, "app/src/main/res/" + n)
    for name, source in (
        ("dependency-graph.tsv", graph + "expected-graph.tsv"),
        ("expected-classes.tsv", "geckoview-probe/expected-classes.tsv"),
        ("manifest-projection.sha256", "geckoview-host/manifest-projection.sha256"),
        ("dependency-notices.tsv", "geckoview-host/dependency-notices.tsv"),
        ("NOTICE_BOUNDARY.md", "geckoview-host/NOTICE_BOUNDARY.md"),
    ):
        put("evidence/" + name, source)
    components = {r.split("\t")[2] for r in files["evidence/dependency-graph.tsv"].decode().splitlines()
                  if r.startswith("COMPONENT\t") and not r.endswith("project ':probe'")}
    rows = [r.split("\t") for r in files["evidence/dependency-notices.tsv"].decode().splitlines()
            if r and not r.startswith("#")]
    if (len(rows) != len(components) or {r[0] for r in rows} != components or
            any(len(r) != 7 or not re.fullmatch("[a-f0-9]{64}", r[1]) for r in rows)):
        fail("Notice record does not cover the fixed dependency graph")
    if sum(n.endswith(".java") for n in files) != 34: fail("Unexpected Java input count")
    receipt = "# generated_path\tsource_path\tbytes\tsha256\n"
    receipt += "".join(f"{name}\t{origins[name]}\t{len(data)}\t{hashlib.sha256(data).hexdigest()}\n"
                       for name, data in sorted(files.items()))
    files[RECEIPT] = receipt.encode()
    return files

def destination(root, dest):
    if dest.is_symlink(): fail("Destination must not be a symlink")
    dst = dest.resolve()
    src = root.resolve()
    if dst == src or dst in src.parents or src in dst.parents:
        fail("Destination must be outside both the checkout and its ancestors")
    return dst

def prepare(root, dest):
    dst = destination(root, dest)
    if dst.exists() and (not dst.is_dir() or any(dst.iterdir())):
        fail("Destination must be new or empty")
    files = project(root)
    dst.mkdir(parents=True, exist_ok=True)
    for rel, data in files.items():
        out = dst / rel
        out.parent.mkdir(parents=True, exist_ok=True)
        with out.open("xb") as f:
            f.write(data)
    return verify(root, dst)

def verify(root, dest):
    dst = destination(root, dest)
    if not dst.is_dir(): fail("Prepared project is missing")
    files = project(root)
    actual = {}
    for f in dst.rglob("*"):
        if f.is_symlink(): fail("Unexpected prepared-project symlink")
        if f.is_file(): actual[f.relative_to(dst).as_posix()] = f
    if set(actual) != set(files):
        fail("Prepared project contains missing or unreviewed files")
    for rel, data in files.items():
        if actual[rel].read_bytes() != data:
            fail("Prepared source or receipt differs: " + rel)
    return len(files)

def main():
    p = argparse.ArgumentParser()
    p.add_argument("action", choices=("prepare", "verify"))
    p.add_argument("destination", type=Path)
    args = p.parse_args()
    root = Path(__file__).resolve().parents[1]
    try:
        count = (prepare if args.action == "prepare" else verify)(root, args.destination)
    except (ValueError, OSError, UnicodeError) as err:
        raise SystemExit(str(err))
    print(f"GECKO_PREPARED_PROJECT_PASS action={args.action} files={count} java=34 resources=9 packaging=NONE")

if __name__ == "__main__":
    main()
