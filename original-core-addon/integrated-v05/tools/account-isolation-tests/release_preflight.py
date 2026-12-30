#!/usr/bin/env python3
"""R5.2 source-only release preflight. Reads the checkout and local dependencies."""
import argparse
import hashlib
from contextlib import ExitStack
import os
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


def verify_local_jar(path, expected, reference):
    # Hash and check the same open file. Compare the SDK/AAR entry as a stream
    # so that even the largest platform stub never needs a second full copy.
    digest = hashlib.sha256()
    with path.open("rb") as raw:
        before = os.fstat(raw.fileno())
        with zipfile.ZipFile(raw) as jar:
            names = jar.namelist()
            if len(names) != len(set(names)) or jar.testzip() is not None:
                raise ValueError(f"invalid archive members: {path.name}")
            for entry in expected:
                with jar.open(entry) as member:
                    if member.read(4) != b"\xca\xfe\xba\xbe":
                        raise ValueError(f"invalid class entry in {path.name}: {entry}")
        raw.seek(0)
        for block in iter(lambda: raw.read(65536), b""):
            if reference is not None and reference.read(len(block)) != block:
                raise ValueError(f"{path.name} differs from source archive")
            digest.update(block)
        if reference is not None and reference.read(1):
            raise ValueError(f"{path.name} shorter than source archive")
        after = path.stat()
        if (not os.path.samestat(before, after) or before.st_size != after.st_size
                or before.st_mtime_ns != after.st_mtime_ns or before.st_ctime_ns != after.st_ctime_ns):
            raise ValueError(f"{path.name} changed during verification")
    return digest.hexdigest(), names


def jar_gate(deps, emit=print):
    hashes, entries = {}, {}
    with ExitStack() as stack:
        references = {}
        platform = deps / "platform.zip"
        if platform.exists():
            sdk = stack.enter_context(zipfile.ZipFile(platform))
            properties = sdk.read("android-35/source.properties").decode()
            if "AndroidVersion.ApiLevel=35" not in properties.splitlines():
                raise ValueError("unexpected SDK platform")
            for name in ("android.jar", "core-for-system-modules.jar"):
                references[name] = stack.enter_context(sdk.open("android-35/" + name))
        core = deps / "core.aar"
        if core.exists():
            aar = stack.enter_context(zipfile.ZipFile(core))
            references["core.jar"] = stack.enter_context(aar.open("classes.jar"))
        for name, expected in MEMBERS.items():
            hashes[name], entries[name] = verify_local_jar(deps / name, expected, references.get(name))
            emit(f"DEPENDENCY_SHA256 {name} {hashes[name]}")
    emit("ANDROID_PLATFORM_ARCHIVE_MATCH API=35" if "android.jar" in references
         else "ANDROID_PLATFORM_ARCHIVE NOT_SUPPLIED")
    emit("ANDROIDX_CORE_ARCHIVE_MATCH" if "core.jar" in references else "ANDROIDX_CORE_ARCHIVE NOT_SUPPLIED")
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
