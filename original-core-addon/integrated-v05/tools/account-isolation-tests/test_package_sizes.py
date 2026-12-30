#!/usr/bin/env python3
"""Synthetic temporary ZIPs only. No Android tooling or device required."""
from contextlib import redirect_stdout
import hashlib
import io
import json
from pathlib import Path
import tempfile
import unittest
import warnings
import zipfile

import package_sizes as sizes


class PackageSizesTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.path = Path(temp.name) / "private-name.zip"

    def probe(self, code=0, *args):
        output = io.StringIO()
        with redirect_stdout(output):
            result = sizes.main([str(self.path), *args])
        self.assertEqual(result, code)
        self.assertNotIn("private", output.getvalue())
        return json.loads(output.getvalue())

    def test_accounting_and_read_only(self):
        entries = {"classes.dex": b"placeholder", "classes10.dex": b"second",
                   "lib/arm64-v8a/unit.so": b"A" * 4000, "lib/private-abi/lib.so": b"B",
                   "res/raw/data": b"c", "resources.arsc": b"d", "AndroidManifest.xml": b"e",
                   "assets/private-model.tflite": b"f", "assets/file.bin": b"g",
                   "META-INF/info": b"h", "empty/": b"", "root": b"i"}
        with zipfile.ZipFile(self.path, "x", compression=zipfile.ZIP_DEFLATED) as out:
            out.comment = b"synthetic"
            for name, data in entries.items():
                out.writestr(name, data)
        original = self.path.read_bytes()
        fingerprint = hashlib.sha256(original).hexdigest()
        result = self.probe(0, "--expected-sha256", fingerprint)
        self.assertEqual(self.path.read_bytes(), original)
        self.assertEqual(result["file_bytes"], len(original))
        self.assertEqual(result["sha256"], fingerprint)
        payload = result["payload"]
        self.assertEqual(payload["uncompressed_bytes"], sum(map(len, entries.values())))
        self.assertEqual(payload["compressed_bytes"] + result["non_payload_bytes"], len(original))
        self.assertGreater(result["non_payload_bytes"], 0)
        groups = result["by_category"]
        for key in payload:
            self.assertEqual(sum(v[key] for v in groups.values()), payload[key])
        self.assertEqual(groups["dex"]["entries"], 2)
        self.assertEqual(groups["resources"]["entries"], 2)
        self.assertEqual(groups["native"]["uncompressed_bytes"], 4001)
        self.assertLess(groups["native"]["compressed_bytes"], 4001)
        self.assertEqual(set(result["native_by_abi_subset"]), {"other", "arm64-v8a"})
        self.assertEqual(result["model_suffix_hints_subset"]["entries"], 1)
        self.assertEqual(result["model_presence"], "unverified")
        self.assertIsNone(result["android_installed_bytes"])
        self.assertIsNone(result["reclaimable_bytes"])
        self.probe(1, "--expected-sha256", "0" * 64)

    def test_exact_duplicate_content_across_methods_and_blocks(self):
        data = b"x" * (sizes.BLOCK * 2 + 3)
        with zipfile.ZipFile(self.path, "x") as out:
            out.writestr("a", data)
            out.writestr("assets/b", data, compress_type=zipfile.ZIP_DEFLATED)
            out.writestr("res/raw/c", data)
            out.writestr("d", data[:-1] + b"y")
            out.writestr("empty", b"")
            out.writestr("empty2", b"")
        result = self.probe()["identical_nonempty_payloads"]
        self.assertEqual(result["groups"], 1)
        self.assertEqual(result["repeated_uncompressed_bytes"], len(data) * 2)
        self.assertEqual(result["largest_groups"][0]["copies"], 3)

    def test_no_success_on_ambiguous_zip(self):
        with warnings.catch_warnings(), zipfile.ZipFile(self.path, "x") as out:
            warnings.simplefilter("ignore", UserWarning)
            out.writestr("private-member", b"first")
            out.writestr("private-member", b"second")
        self.assertEqual(set(self.probe(1)), {"error"})

    def test_corrupt_payload_detected(self):
        with zipfile.ZipFile(self.path, "x") as out:
            out.writestr("private-entry", b"test-content")
        self.path.write_bytes(self.path.read_bytes().replace(b"test-content", b"bad!-content"))
        self.assertEqual(set(self.probe(1)), {"error"})

    def test_missing_or_invalid_archive_does_not_disclose_path(self):
        self.probe(1)
        self.path.write_bytes(b"synthetic invalid data")
        self.probe(1)


if __name__ == "__main__":
    unittest.main()
