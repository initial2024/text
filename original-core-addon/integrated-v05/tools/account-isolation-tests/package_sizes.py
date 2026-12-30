#!/usr/bin/env python3
"""Measure an existing APK or ZIP without extracting or modifying it."""
import argparse
from collections import Counter, defaultdict
import hashlib
import json
from os.path import samestat
from pathlib import Path
import re
import sys
import zipfile
import zlib


BLOCK = 64 * 1024
ABIS = {"arm64-v8a", "armeabi-v7a", "armeabi", "x86", "x86_64", "mips", "mips64", "riscv64"}
MODEL_SUFFIXES = (".tflite", ".onnx", ".gguf", ".safetensors", ".mlmodel")


def bucket(name):
    if name.endswith("/"):
        return "directory"
    if re.fullmatch(r"classes[0-9]*\.dex", name):
        return "dex"
    if name.startswith("lib/"):
        return "native"
    if name.startswith("assets/"):
        return "assets"
    if name == "resources.arsc" or name.startswith("res/"):
        return "resources"
    if name == "AndroidManifest.xml":
        return "manifest"
    if name.startswith("META-INF/"):
        return "meta_inf"
    if name.endswith((".aar", ".jar")):
        return "aar" if name.endswith(".aar") else "jar"
    return "other"


def sizes():
    return dict(entries=0, compressed_bytes=0, uncompressed_bytes=0)


def add(total, item):
    total["entries"] += 1
    total["compressed_bytes"] += item.compress_size
    total["uncompressed_bytes"] += item.file_size


def digest(stream, length):
    h = hashlib.sha256()
    count = 0
    for data in iter(lambda: stream.read(BLOCK), b""):
        h.update(data)
        count += len(data)
    if count != length:
        raise ValueError("length mismatch")
    return h.hexdigest()


def compare(archive, first, other):
    # Confirm content equality even for members stored with different compression.
    with archive.open(first) as left, archive.open(other) as right:
        while True:
            block = left.read(BLOCK)
            if block != right.read(BLOCK):
                raise ValueError("inconsistent content match")
            if not block:
                return


def inventory(archive):
    categories = defaultdict(sizes)
    abis = defaultdict(sizes)
    payload = sizes()
    models = sizes()
    matches = defaultdict(list)
    names = archive.namelist()
    if len(set(names)) != len(names):
        raise ValueError("ambiguous ZIP members")
    for item in archive.infolist():
        name = item.filename
        group = bucket(name)
        add(payload, item)
        add(categories[group], item)
        if group == "native":
            abi = name.split("/", 2)[1]
            add(abis[abi if abi in ABIS else "other"], item)
        if group in ("assets", "resources") and name.lower().endswith(MODEL_SUFFIXES):
            add(models, item)
        with archive.open(item) as stream:
            fingerprint = digest(stream, item.file_size)
        if item.file_size:
            matches[item.file_size, fingerprint].append(item)

    repeated = dict(groups=0, repeated_uncompressed_bytes=0, largest_groups=[])
    for (length, _), items in matches.items():
        if len(items) < 2:
            continue
        for item in items[1:]:
            compare(archive, items[0], item)
        repeated["groups"] += 1
        repeated["repeated_uncompressed_bytes"] += (len(items) - 1) * length
        repeated["largest_groups"].append(dict(
            categories=Counter(bucket(item.filename) for item in items),
            copies=len(items), bytes_per_copy=length,
            compressed_bytes_all_copies=sum(item.compress_size for item in items)))
    repeated["largest_groups"].sort(key=lambda row: row["bytes_per_copy"], reverse=True)
    del repeated["largest_groups"][10:]
    return dict(payload=payload, by_category=categories, native_by_abi_subset=abis,
                model_suffix_hints_subset=models, identical_nonempty_payloads=repeated)


def measure(path, expected=None):
    if path.is_symlink() or not path.is_file():
        raise ValueError("regular file required")
    before = path.stat()
    with path.open("rb") as source:
        sha = digest(source, before.st_size)
        if expected is not None and sha != expected.lower():
            raise ValueError("unexpected input")
        with zipfile.ZipFile(source, "r") as archive:
            result = inventory(archive)
    after = path.stat()
    overhead = before.st_size - result["payload"]["compressed_bytes"]
    if (not samestat(before, after) or before.st_mtime_ns != after.st_mtime_ns
            or before.st_size != after.st_size or overhead < 0):
        raise ValueError("inconsistent input")
    # The remainder includes headers, central directory, alignment padding and
    # any APK signing block. It is not a measurement of signature size alone.
    result.update(sha256=sha, file_bytes=before.st_size, non_payload_bytes=overhead,
                  scope="outer_zip_only", android_installed_bytes=None,
                  reclaimable_bytes=None, model_presence="unverified")
    return result


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("archive", type=Path)
    parser.add_argument("--expected-sha256")
    args = parser.parse_args(argv)
    try:
        result = measure(args.archive, args.expected_sha256)
    except (OSError, EOFError, ValueError, RuntimeError, zipfile.BadZipFile, zlib.error) as exc:
        # Do not include user paths or member names, even in error messages.
        print(json.dumps({"error": type(exc).__name__}))
        return 1
    print(json.dumps(result, indent=2, sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main())
