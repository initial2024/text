#!/usr/bin/env python3
"""R5.2 source-only release preflight. Reads the checkout and local dependencies."""
import argparse
import hashlib
import io
from pathlib import Path
import re
import subprocess
import sys
import zipfile

BASELINE = "020c85c720666a654ce8ef76e0b9c4bfe91c67c0"
ROOT = Path(__file__).resolve().parents[4]
ADDON = "original-core-addon"
COMPAT = f"{ADDON}/integrated-v05"
JAVA = f"{COMPAT}/library/src/main/java/com/omnigate/integrated"
PROTECTED = (
    ".github/workflows", "build.gradle", "settings.gradle", "app/build.gradle",
    "app/src/main/AndroidManifest.xml",
    *(f"{ADDON}/{name}" for name in (
        "BASELINE_LOCK.json", "SIGNING_POLICY.md", "verify_fixed_signing.sh",
        "build_from_frozen_baseline.sh",
    )),
    *(f"{COMPAT}/{name}" for name in (
        "build.gradle", "settings.gradle", "gradle.properties", "library/build.gradle",
        "offline-translation/build.gradle", "library/src/main/AndroidManifest.xml",
    )),
    *(f"{JAVA}/{name}.java" for name in (
        "AccountBrowserSlots", "AccountBrowserStore", "AccountMetadataStore",
        "AccountStorageCleaner", "GeckoUploadStaging", "GeckoBrowserDownloads",
        "LocalPasswordCenter", "IsolatedGeckoBrowser", "NativePrimaryContextHook",
    )),
)
MEMBERS = {
    "android.jar": ("android/os/Build.class", "android/content/Context.class"),
    "core-for-system-modules.jar": ("java/lang/Object.class", "java/lang/String.class"),
    "core.jar": ("androidx/core/app/CoreComponentFactory.class",),
    "okhttp-4.12.0.jar": ("okhttp3/OkHttpClient.class",),
    "okio-jvm-3.6.0.jar": ("okio/Buffer.class",),
    "kotlin-stdlib-1.9.10.jar": ("kotlin/jvm/internal/Intrinsics.class",),
    "json-20240303.jar": ("org/json/JSONObject.class",),
}
ROOT_CONSTRUCTORS = re.compile(r'new File\(c\.(getNoBackupFilesDir|getCacheDir)\(\),"([a-z0-9_-]+)"\)')


def git(root, *args):
    return subprocess.check_output(["git", "-C", str(root), *args], text=True,
                                   timeout=30).splitlines()


def source_gate(root):
    git(root, "rev-parse", "--verify", BASELINE + "^{commit}")
    changed = git(root, "diff", "--name-only", "--no-ext-diff", BASELINE, "--", *PROTECTED)
    changed += git(root, "diff", "--cached", "--name-only", "--no-ext-diff", BASELINE, "--", *PROTECTED)
    changed += git(root, "ls-files", "--others", "--exclude-standard", "--", *PROTECTED)
    if changed:
        raise ValueError("protected source differs from R5.1: " + ", ".join(sorted(set(changed))))
    path = f"{JAVA}/GuestFileLease.java"
    before = ROOT_CONSTRUCTORS.findall("\n".join(git(root, "show", BASELINE + ":" + path)))
    after = ROOT_CONSTRUCTORS.findall((root / path).read_text(encoding="utf-8"))
    if len(before) != 5 or before != after:
        raise ValueError("guest file path declarations differ from R5.1")
    print(f"PROTECTED_SOURCE PASS paths={len(PROTECTED)} guest_path_declarations={len(after)}")


def jar_gate(deps, emit=print):
    hashes = {}
    entries = {}
    files = {}
    for name, expected in MEMBERS.items():
        path = deps / name
        data = path.read_bytes()
        with zipfile.ZipFile(io.BytesIO(data)) as jar:
            entries[name] = jar.namelist()
            if len(entries[name]) != len(set(entries[name])) or jar.testzip() is not None:
                raise ValueError(f"invalid archive members: {name}")
            for entry in expected:
                if not jar.read(entry).startswith(b"\xca\xfe\xba\xbe"):
                    raise ValueError(f"invalid class entry in {name}: {entry}")
        files[name] = data
        hashes[name] = hashlib.sha256(data).hexdigest()
        emit(f"DEPENDENCY_SHA256 {name} {hashes[name]}")
    # Cross-check origin of the flattened files when the local input archives
    # are supplied. The strict SDK compile accepts the documented JARs alone.
    platform = deps / "platform.zip"
    if platform.exists():
        with zipfile.ZipFile(platform) as archive:
            properties = archive.read("android-35/source.properties").decode()
            if "AndroidVersion.ApiLevel=35" not in properties.splitlines():
                raise ValueError("unexpected SDK platform")
            for name in ("android.jar", "core-for-system-modules.jar"):
                if archive.read("android-35/" + name) != files[name]:
                    raise ValueError(f"{name} differs from platform.zip")
        emit("ANDROID_PLATFORM_ARCHIVE_MATCH API=35")
    else:
        emit("ANDROID_PLATFORM_ARCHIVE NOT_SUPPLIED")
    core = deps / "core.aar"
    if core.exists():
        with zipfile.ZipFile(core) as aar:
            if aar.read("classes.jar") != files["core.jar"]:
                raise ValueError("core.jar differs from core.aar")
        emit("ANDROIDX_CORE_ARCHIVE_MATCH")
    else:
        emit("ANDROIDX_CORE_ARCHIVE NOT_SUPPLIED")
    emit(f"LOCAL_JARS PASS files={len(MEMBERS)}")
    return hashes, entries


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--deps", required=True, type=Path)
    args = parser.parse_args()
    try:
        source_gate(ROOT)
        jar_gate(args.deps)
    except (OSError, ValueError, RuntimeError, KeyError, subprocess.SubprocessError, zipfile.BadZipFile) as exc:
        sys.exit(f"SOURCE_PREFLIGHT FAILED {exc}")
    print("SOURCE_PREFLIGHT PASS SIGNER_RUNTIME=NOT_TESTED MERGED_MANIFEST=NOT_TESTED APK_BUILD=NOT_RUN")


if __name__ == "__main__":
    main()
