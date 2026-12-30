#!/usr/bin/env python3
"""Read-only file checks for existing OmniPaws inputs. Never authorizes release."""
import argparse
from collections import defaultdict
import hashlib
import json
from pathlib import Path
import re
import struct
import subprocess
import sys
import zipfile
import zlib

from release_preflight import MEMBERS, jar_gate

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from check_dex_integrity import check_dex
from dex_inventory import DexFormatError, final_superclass_conflicts, inventory
from verify_private_omnigate_translation_apk import CERT_SHA, EXPECTED_PACKAGE

# Reproduce the seven R5.2 local compile/test inputs. These digests are not
# Gradle resolution evidence and do not describe what belongs in a final APK.
REFERENCE = {
    "android.jar": "4566663c3876e022b4fa4ced8c8697c4ab1688267f090114fd92d027b32e619b",
    "core-for-system-modules.jar": "4279b723c69c851cea46a36d75ffd294649ec041176c0b786bafe62d1d1af1a6",
    "core.jar": "f03039a7d2ef503c930af60136635a5aa5a9986b40f53b207186194495be76cb",
    "okhttp-4.12.0.jar": "b1050081b14bb7a3a7e55a4d3ef01b5dcfabc453b4573a4fc019767191d5f4e0",
    "okio-jvm-3.6.0.jar": "67543f0736fc422ae927ed0e504b98bc5e269fda0d3500579337cb713da28412",
    "kotlin-stdlib-1.9.10.jar": "55e989c512b80907799f854309f3bc7782c5b3d13932442d0379d5c472711504",
    "json-20240303.jar": "3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed",
}
REQUIRED = (
    "Landroidx/core/app/CoreComponentFactory;",
    "Lcom/omnigate/integrated/OmniGateComponentFactory;",
    "Lorg/mozilla/geckoview/GeckoRuntime;",
    "Lkotlin/jvm/internal/Intrinsics;",
    "Lokhttp3/OkHttpClient;",
    "Lokio/Buffer;",
)
PREFIXES = ("com/omnigate/integrated", "okhttp3", "okio", "kotlin", "androidx",
            "com/google/mlkit", "org/mozilla")
CORE = "META-INF/androidx.core_core.version"
INPUT_ERRORS = (OSError, ValueError, RuntimeError, KeyError, IndexError, struct.error,
                zlib.error, zipfile.BadZipFile, subprocess.SubprocessError)


class Rejected(ValueError):
    """Fixed diagnostic safe to include in a shared report."""


def diagnostic(exc):
    if isinstance(exc, Rejected):
        return str(exc)
    if isinstance(exc, DexFormatError) and str(exc) == "Duplicate class definition in DEX":
        return "duplicate class definition within DEX"
    return type(exc).__name__


def digest(path):
    if not path.is_file() or path.is_symlink():
        raise Rejected("expected a local regular file")
    h = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            h.update(block)
    return h.hexdigest()


def identity(badging, verification, manifest):
    packages = [line for line in badging.splitlines() if line.startswith("package:")]
    if len(packages) != 1:
        raise Rejected("ambiguous package")
    # Limit this check to a single base package with a plain positive code.
    package = re.fullmatch(r"package: name='([^']+)' versionCode='([1-9][0-9]{0,9})' "
                           r"versionName='([^']+)'(?: .*)?", packages[0])
    if (not package or package[1] != EXPECTED_PACKAGE or int(package[2]) > 2147483647
            or re.search(r" (?:split|versionCodeMajor|versionCode|name)=", packages[0].split("versionName=", 1)[1])):
        raise Rejected("unexpected package or version")
    codes = re.findall(r":versionCode\(0x0101021b\)=([0-9]+)\s*$", manifest, re.M)
    if (codes != [package[2]] or ":versionCodeMajor" in manifest
            or re.search(r"^\s*A: split=", manifest, re.M)):
        raise Rejected("unsupported or inconsistent manifest version")
    lines = verification.splitlines()
    signers = [line for line in lines if line.startswith("Number of signers:")]
    certs = [line for line in lines if "certificate SHA-256 digest:" in line]
    if ("Verifies" not in lines or signers != ["Number of signers: 1"]
            or certs != ["Signer #1 certificate SHA-256 digest: " + CERT_SHA]):
        raise Rejected("unverified or unexpected signer")
    schemes = [v for v in ("v2", "v3")
               if f"Verified using {v} scheme (APK Signature Scheme {v}): true" in lines]
    if not schemes:
        raise Rejected("missing verified APK scheme")
    return {"package": package[1], "version_code": int(package[2]), "version_name": package[3],
            "signer_sha256": CERT_SHA, "verified_schemes": schemes}


def verify(path, aapt2, apksigner):
    def run(command):
        return subprocess.run([*command, str(path.absolute())], check=True, timeout=120,
                              capture_output=True, encoding="utf-8").stdout

    signer = (["java", "-jar", str(apksigner.absolute())] if apksigner.suffix == ".jar"
              else [str(apksigner.absolute())])
    try:
        verification = run([*signer, "verify", "--verbose", "--print-certs"])
    except subprocess.CalledProcessError as exc:
        raise Rejected("apksigner verification failed") from exc
    dump = [str(aapt2.absolute()), "dump"]
    return identity(run([*dump, "badging"]), verification,
                    run([*dump, "xmltree", "--file", "AndroidManifest.xml"]))


def dex_names(names):
    if len(set(names)) != len(names):
        raise Rejected("duplicate ZIP entry")
    actual = {n for n in names if n.lower().endswith(".dex")}
    expected = ["classes.dex"] + [f"classes{i}.dex" for i in range(2, len(actual) + 1)]
    if set(expected) != actual:
        raise Rejected("missing or noncanonical multidex members")
    return expected


def definitions(data, *, hierarchy=None):
    check_dex(data)
    classes = set(inventory(data, hierarchy=hierarchy))
    if not classes or any(not re.fullmatch(r"L[^\ufffd;\x00]+;", c) for c in classes):
        raise Rejected("empty or unsupported DEX definitions")
    return classes


def summarize(files):
    owners = defaultdict(list)
    for source, names in files.items():
        for name in names:
            owners[name].append(source)
    groups = defaultdict(list)
    for name, sources in owners.items():
        if len(sources) > 1:
            scope = next((p for p in PREFIXES if name.startswith("L" + p + "/")), "other")
            groups[tuple(sources), scope].append(name)
    return {
        "definitions": {k: len(v) for k, v in files.items()},
        "unique_classes": len(owners),
        "duplicate_descriptors": sum(map(len, groups.values())),
        "conflicts": [{"sources": sources, "namespace": scope, "count": len(names),
                       "example": min(names)} for (sources, scope), names in sorted(groups.items())],
        "required_owners": {name: owners.get(name, []) for name in REQUIRED},
    }


def inspect_apk(path, role, args):
    before = digest(path)
    record = verify(path, args.aapt2, args.apksigner)
    with zipfile.ZipFile(path) as archive:
        names = dex_names(archive.namelist())
        hierarchies = {n: {} for n in names}
        files = {role + "/" + n: definitions(archive.read(n), hierarchy=hierarchies[n])
                 for n in names}
        record["final_superclass_conflicts"] = final_superclass_conflicts(hierarchies)
        core = archive.read(CORE).decode().strip() if CORE in archive.namelist() else None
    if digest(path) != before:
        raise Rejected("input changed during checks")
    record.update(sha256=before, core_metadata=core, **summarize(files))
    return record, files


def jar_overlap(entries, host):
    """Name matches only. Classpath entries are not appended to the host."""
    names = {"L" + n[:-6] + ";" for n in entries if n.endswith(".class")
             and not n.startswith("META-INF/") and n != "module-info.class"}
    return {"classes": len(names),
            "host_matches": {k: len(names & v) for k, v in host.items() if names & v}}


def inspect_deps(deps, host):
    missing = [name for name in MEMBERS if not (deps / name).is_file()]
    if missing:
        return {"missing": missing}
    hashes, entries = jar_gate(deps, emit=lambda _: None)
    changed = sorted(name for name in set(REFERENCE) | set(hashes)
                     if hashes.get(name) != REFERENCE.get(name))
    report = {"sha256": hashes, "different_from_reference": changed}
    if host and not changed:
        report["classpath_name_overlap_only"] = {
            name: jar_overlap(entries[name], host) for name in (
                "core.jar", "kotlin-stdlib-1.9.10.jar", "okhttp-4.12.0.jar", "okio-jvm-3.6.0.jar")
        }
    return report


def audit(args):
    errors = []
    result = {"scope": "offline_files_only", "release_ready": False,
              "unverified": ["gradle_resolution", "installed_version", "android_upgrade",
                             "runtime_linkage", "device_data_retention"],
              "file_errors": errors}
    host = {}
    for role, path in (("host", args.host), ("candidate", args.candidate)):
        if path is None:
            errors.append(role + ": not supplied")
            continue
        try:
            record, files = inspect_apk(path, role, args)
        except INPUT_ERRORS as exc:
            errors.append(role + ": identity or DEX check failed: " + diagnostic(exc))
            continue
        result[role] = record
        if record["duplicate_descriptors"]:
            errors.append(role + ": duplicate class definitions")
        if not all(record["required_owners"].values()):
            errors.append(role + ": missing required class")
        # Keep the signed baseline available for comparison with a corrected
        # candidate. The historical graph must never mask a candidate error.
        if role == "candidate" and record.get("final_superclass_conflicts"):
            errors.append("candidate: subclass of final class")
        if role == "host":
            host = files
        elif host and record["version_code"] <= result["host"]["version_code"]:
            errors.append("candidate: versionCode must increase over supplied host")

    try:
        deps = result["local_jars"] = inspect_deps(args.deps, host)
        if deps.get("missing") or deps.get("different_from_reference"):
            errors.append("local_jars: missing or different from R5.2")
    except INPUT_ERRORS as exc:
        errors.append("local_jars: invalid input: " + diagnostic(exc))

    # Only compare a proposed append against the existing host. A complete
    # candidate is a separate class space, never part of the append scenario.
    if args.append_dex and host:
        combined = host.copy()
        hashes = {}
        for i, path in enumerate(args.append_dex, 1):
            label = f"append/{i}"
            try:
                before = digest(path)
                data = path.read_bytes()
                if hashlib.sha256(data).hexdigest() != before:
                    raise Rejected("input changed")
                combined[label] = definitions(data)
                hashes[label] = before
            except INPUT_ERRORS as exc:
                errors.append(label + ": invalid input: " + diagnostic(exc))
        if len(hashes) == len(args.append_dex):
            scenario = result["hypothetical_append"] = summarize(combined)
            scenario["append_sha256"] = hashes
            if scenario["duplicate_descriptors"]:
                errors.append("hypothetical_append: duplicate class definitions")
    return result


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    for flag in ("host", "deps", "aapt2", "apksigner"):
        parser.add_argument("--" + flag, type=Path, required=True)
    parser.add_argument("--candidate", type=Path, help="existing signed candidate, separate from host")
    parser.add_argument("--append-dex", type=Path, action="append", default=[],
                        help="existing standalone DEX for hypothetical append only (repeatable)")
    result = audit(parser.parse_args(argv))
    print(json.dumps(result, sort_keys=True, indent=2))
    return 1 if result["file_errors"] else 0


if __name__ == "__main__":
    sys.exit(main())
