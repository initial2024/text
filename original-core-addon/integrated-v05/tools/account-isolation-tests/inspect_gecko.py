#!/usr/bin/env python3
"""Verify the locked original package without installing, extracting or executing it."""
import hashlib
import io
import json
from pathlib import Path
import re
import struct
import sys
import zipfile


def require(condition, label):
    if not condition:
        raise SystemExit("Unverified baseline: " + label)


def constants(dex):
    # DEX header tables point to field names and encoded static values.
    # Parse only the known BuildConfig string fields in the hash-locked input.
    def word(at):
        return struct.unpack_from("<I", dex, at)[0]

    def uleb(at):
        number = 0
        for shift in range(0, 35, 7):
            b = dex[at]
            at += 1
            number |= (b & 127) << shift
            if b < 128:
                return number, at
        raise ValueError("bad DEX value")

    def string(index):
        _, start = uleb(word(word(60) + 4 * index))
        return dex[start:dex.index(0, start)].decode("utf-8", errors="replace")

    for i in range(word(96)):
        entry = word(100) + i * 32
        name = string(word(word(68) + 4 * word(entry)))
        if name != "Lorg/mozilla/geckoview/BuildConfig;":
            continue
        position, values = word(entry + 24), word(entry + 28)
        field_count, position = uleb(position)
        for _ in range(3):
            _, position = uleb(position)
        fields = []
        field = 0
        for _ in range(field_count):
            delta, position = uleb(position)
            field += delta
            _, position = uleb(position)
            fields.append(string(word(word(84) + 8 * field + 4)))
        count, values = uleb(values)
        result = {}
        for key in fields[:count]:
            tag = dex[values]
            values += 1
            kind = tag & 31
            require(kind not in (28, 29), "unexpected complex static value")
            size = (tag >> 5) + 1 if kind < 30 else 0
            if kind == 23:
                result[key] = string(int.from_bytes(dex[values:values+size], "little"))
            values += size
        return result
    raise SystemExit("Missing GeckoView BuildConfig")


def inspect(path):
    lock = Path(__file__).resolve().parents[3] / "BASELINE_LOCK.json"
    expected = json.loads(lock.read_text(encoding="utf8"))["baseline_apk"]["sha256"]
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(block)
        require(digest.hexdigest() == expected, "SHA-256 mismatch")
        print("BASELINE_SHA256", expected)
        handle.seek(0)
        with zipfile.ZipFile(handle) as package:
            dex = package.read("classes3.dex")
            data = constants(dex)
            for name, wanted in (("MOZILLA_VERSION", "153.0.4"), ("MOZ_APP_VERSION", "153.0.4"),
                                 ("MOZ_APP_BUILDID", "20260810162159"), ("MOZ_UPDATE_CHANNEL", "release")):
                require(data.get(name) == wanted, name)
                print(name, wanted)
            require(b"Only one GeckoRuntime instance is allowed" in dex, "runtime guard string")
            print("RUNTIME_GUARD_STRING present")
            archive = io.BytesIO(package.read("assets/omni.ja"))
    with zipfile.ZipFile(archive) as gecko:
        info = gecko.read("modules/AppConstants.sys.mjs").decode()
        revision = re.search(r'SOURCE_REVISION_URL: "https://hg\.mozilla\.org/releases/mozilla-release/rev/([a-f0-9]{40})"', info)
        require(revision and revision[1].encode() in gecko.read("chrome/toolkit/content/global/buildconfig.html"),
                "source revision")
        print("MOZILLA_RELEASE_REVISION", revision[1])
        require('MOZ_APP_VERSION: "153.0.4"' in info and 'MOZ_BUILDID: "20260810162159"' in info, "omni.ja")
        for entry in ("chrome/geckoview/content/geckoview.js", "modules/GeckoViewNavigation.sys.mjs",
                      "modules/GeckoViewPermission.sys.mjs", "modules/GeckoViewStorageController.sys.mjs"):
            require(b"geckoViewSessionContextId" in gecko.read(entry), entry)
            print("CONTEXT_ATTRIBUTE", entry)
    print("LOCKED_PACKAGE_METADATA PASS RUNTIME_EXECUTION=NOT_TESTED")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("usage: inspect_gecko.py <locked original package>")
    inspect(Path(sys.argv[1]))
