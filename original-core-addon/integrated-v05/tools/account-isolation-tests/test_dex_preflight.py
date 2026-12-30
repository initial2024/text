#!/usr/bin/env python3
"""Synthetic probe inputs. No package creation, device, signing key or SDK."""
from contextlib import redirect_stdout
import hashlib
import io
import zipfile
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import dex_preflight as gate
from release_preflight import verify_local_jar


BADGING = "package: name='com.omnigate.core' versionCode='1055' versionName='synthetic'"
MANIFEST = "    A: http://schemas.android.com/apk/res/android:versionCode(0x0101021b)=1055"
SIGNATURE = f"""Verifies
Verified using v2 scheme (APK Signature Scheme v2): true
Number of signers: 1
Signer #1 certificate SHA-256 digest: {gate.CERT_SHA}
"""


class LocalJarStreams(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name) / "synthetic.zip"
        self.members = ("example/Main.class",)
        with zipfile.ZipFile(self.path, "x") as archive:
            archive.writestr(self.members[0], b"\xca\xfe\xba\xbe" + b"a" * 131072)
        self.content = self.path.read_bytes()

    def test_streamed_digest_and_source(self):
        digest, names = verify_local_jar(self.path, self.members, io.BytesIO(self.content))
        self.assertEqual(digest, hashlib.sha256(self.content).hexdigest())
        self.assertEqual(names, list(self.members))
        self.assertEqual(verify_local_jar(self.path, self.members, None), (digest, names))

    def test_reject_short_long_and_changed_source(self):
        for source in (self.content[:-1], self.content + b"x",
                       self.content[:65536] + b"b" + self.content[65537:]):
            with self.subTest(size=len(source)), self.assertRaises(ValueError):
                verify_local_jar(self.path, self.members, io.BytesIO(source))

    def test_crc_check_reaches_end_of_class(self):
        self.path.write_bytes(self.content.replace(b"a" * 131072, b"a" * 131071 + b"x"))
        with self.assertRaises(ValueError):
            verify_local_jar(self.path, self.members, None)

    def test_reject_nonclass_payload(self):
        with zipfile.ZipFile(self.path, "w") as archive:
            archive.writestr(self.members[0], b"invalid")
        with self.assertRaises(ValueError):
            verify_local_jar(self.path, self.members, None)


class Evidence(unittest.TestCase):
    def test_exact_signed_identity(self):
        self.assertEqual(gate.identity(BADGING, SIGNATURE, MANIFEST)["version_code"], 1055)

    def test_wrong_or_ambiguous_package_and_code(self):
        for text in ("", BADGING + "\n" + BADGING, BADGING.replace("core", "sidecar"),
                     BADGING.replace("1055", "0"), BADGING.replace("1055", "2147483648"),
                     BADGING.replace("1055", ""), BADGING.replace("synthetic", "")):
            with self.subTest(text=text), self.assertRaises(ValueError):
                gate.identity(text, SIGNATURE, MANIFEST)

    def test_missing_major_split_or_different_manifest(self):
        for xml in ("", MANIFEST + "\n A: split=\"feature\"", MANIFEST + "\n:versionCodeMajor",
                    MANIFEST.replace("1055", "1056")):
            with self.subTest(xml=xml), self.assertRaises(ValueError):
                gate.identity(BADGING, SIGNATURE, xml)

    def test_missing_mismatched_or_ambiguous_signer(self):
        for text in ("", SIGNATURE.replace("true", "false"), SIGNATURE.replace("Verifies", ""),
                     SIGNATURE.replace(gate.CERT_SHA, "0" * 64), SIGNATURE.replace(": 1", ": 2"),
                     SIGNATURE + "Signer #2 certificate SHA-256 digest: " + gate.CERT_SHA):
            with self.subTest(text=text), self.assertRaises(ValueError):
                gate.identity(BADGING, text, MANIFEST)

    def test_signer_failure_never_accepts_stdout(self):
        failure = subprocess.CalledProcessError(1, "apksigner", output=SIGNATURE)
        with patch.object(subprocess, "run", side_effect=failure) as run:
            with self.assertRaisesRegex(ValueError, "apksigner"):
                gate.verify(Path("host"), Path("aapt2"), Path("apksigner.jar"))
            self.assertTrue(run.call_args.kwargs["check"])
            self.assertEqual(run.call_count, 1)

    def test_multiple_dex_numerical_order(self):
        names = ["classes.dex"] + [f"classes{i}.dex" for i in range(2, 12)]
        self.assertEqual(gate.dex_names(names[::-1] + ["manifest"]), names)

    def test_reject_ambiguous_zip(self):
        for names in ([], ["classes2.dex"], ["classes.dex"] * 2,
                      ["classes.dex", "other", "other"], ["classes.dex", "classes3.dex"],
                      ["classes.dex", "classes02.dex"], ["classes.dex", "assets/code.DEX"]):
            with self.subTest(names=names), self.assertRaises(ValueError):
                gate.dex_names(names)

    def test_integrity_precedes_inventory(self):
        with patch.object(gate, "inventory") as inventory:
            with self.assertRaises(ValueError):
                gate.definitions(b"invalid input")
            inventory.assert_not_called()

    def test_invalid_or_ambiguous_definitions(self):
        with patch.object(gate, "check_dex"):
            for names in ([], ["L\ufffd;"], [""]):
                with patch.object(gate, "inventory", return_value=names), self.assertRaises(ValueError):
                    gate.definitions(b"")
            with patch.object(gate, "inventory", side_effect=gate.DexFormatError("duplicate")):
                with self.assertRaises(gate.DexFormatError):
                    gate.definitions(b"")

    def test_distinct_names_and_triple_collision(self):
        summary = gate.summarize({"host/a": {"Lokio/X;", "Lother/X;"},
                                  "append/1": {"Lokio/X;"}, "append/2": {"Lokio/X;"}})
        self.assertEqual(summary["unique_classes"], 2)
        self.assertEqual(summary["duplicate_descriptors"], 1)
        self.assertEqual(summary["conflicts"][0]["sources"], ("host/a", "append/1", "append/2"))

    def test_classpath_matches_do_not_add_definitions(self):
        host = {"host/classes.dex": {"Lokio/A;"}}
        entries = ["META-INF/versions/9/okio/A.class", "module-info.class", "okio/A.class",
                   "okio/B.class", "META-INF/MANIFEST.MF"]
        self.assertEqual(gate.jar_overlap(entries, host),
                         {"classes": 2, "host_matches": {"host/classes.dex": 1}})
        self.assertEqual(gate.summarize(host)["duplicate_descriptors"], 0)

    def test_host_changed_mid_inspection(self):
        with patch.object(gate, "digest", side_effect=["before", "after"]), \
                patch.object(gate, "verify", return_value={}), \
                patch.object(gate.zipfile, "ZipFile") as archive, \
                patch.object(gate, "definitions", return_value=set(gate.REQUIRED)):
            archive.return_value.__enter__.return_value.namelist.return_value = ["classes.dex"]
            args = gate.argparse.Namespace(aapt2=None, apksigner=None)
            with self.assertRaisesRegex(gate.Rejected, "changed"):
                gate.inspect_apk(Path("host"), "host", args)

    def test_dependency_pins_cover_all_inputs(self):
        self.assertEqual(set(gate.MEMBERS), set(gate.REFERENCE))
        with tempfile.TemporaryDirectory() as tmp:
            self.assertEqual(set(gate.inspect_deps(Path(tmp), {})["missing"]), set(gate.MEMBERS))


class FileGate(unittest.TestCase):
    """Exercise CLI logic with in-memory class definitions and verifier responses."""

    def setUp(self):
        self.issues = {"host": [], "candidate": []}
        self.names = {"host": [set(gate.REQUIRED)], "candidate": [set(gate.REQUIRED)]}
        self.codes = {"host": 1055, "candidate": 1056}
        self.argv = ["--host", "host", "--candidate", "candidate", "--deps", "deps",
                     "--aapt2", "aapt2", "--apksigner", "apksigner"]
        self.jars = self.mock(gate, "jar_gate", return_value=(gate.REFERENCE, dict.fromkeys(gate.MEMBERS, ())))
        self.mock(Path, "is_file", return_value=True)
        self.mock(gate, "digest", return_value="synthetic")
        self.mock(gate, "inspect_apk", side_effect=self.inspect)

    def mock(self, obj, name, **kwargs):
        m = patch.object(obj, name, **kwargs)
        self.addCleanup(m.stop)
        return m.start()

    def inspect(self, path, role, args):
        files = {f"{role}/{i}": names for i, names in enumerate(self.names[role])}
        return dict(gate.summarize(files), version_code=self.codes[role],
                    final_superclass_conflicts=self.issues[role]), files

    def probe(self, expected=1):
        out = io.StringIO()
        with redirect_stdout(out):
            code = gate.main(self.argv)
        result = json.loads(out.getvalue())
        self.assertEqual(code, expected, result)
        self.assertIs(result["release_ready"], False)
        self.assertIn("gradle_resolution", result["unverified"])
        return result

    def test_host_conflict_reported_independently_of_candidate(self):
        self.issues["host"] = [{"subclass": "Lold/Child;", "final_superclass": "Lold/Base;"}]
        result = self.probe(0)
        self.assertEqual(result["host"]["final_superclass_conflicts"], self.issues["host"])
        self.assertEqual(result["candidate"]["final_superclass_conflicts"], [])

    def test_candidate_cannot_inherit_final_class_even_if_host_did(self):
        self.issues["candidate"] = [{"subclass": "Lold/Child;", "final_superclass": "Lold/Base;"}]
        for historical in ([], self.issues["candidate"]):
            self.issues["host"] = historical
            self.assertIn("candidate: subclass of final class", self.probe()["file_errors"])

    def test_complete_files_are_never_release_approval(self):
        self.assertEqual(self.probe(0)["file_errors"], [])

    def test_absent_candidate(self):
        del self.argv[2:4]
        self.assertIn("candidate: not supplied", self.probe()["file_errors"])

    def test_equal_and_older_versions(self):
        for code in (1055, 1054):
            self.codes["candidate"] = code
            self.assertIn("versionCode", self.probe()["file_errors"][0])

    def test_missing_runtime_class(self):
        self.names["candidate"][0].remove(gate.REQUIRED[0])
        self.assertIn("candidate: missing required class", self.probe()["file_errors"])

    def test_host_and_candidate_duplicates_are_independent(self):
        self.names["host"].append({gate.REQUIRED[1]})
        self.names["candidate"].append({gate.REQUIRED[2]})
        self.assertEqual(len(self.probe()["file_errors"]), 2)

    def test_wrong_jar_and_missing_jar(self):
        self.jars.return_value = (dict(gate.REFERENCE, **{"core.jar": "unexpected"}), {})
        self.assertEqual(self.probe()["local_jars"]["different_from_reference"], ["core.jar"])
        self.jars.side_effect = FileNotFoundError("private path")
        self.assertNotIn("private path", str(self.probe()))

    def test_partial_append_is_not_reported_as_clean(self):
        self.argv += ["--append-dex", "one", "--append-dex", "two"]
        self.mock(Path, "read_bytes", side_effect=OSError("unreadable"))
        self.assertNotIn("hypothetical_append", self.probe())

    def test_append_collision_does_not_pollute_candidate(self):
        self.argv += ["--append-dex", "one"]
        self.mock(Path, "read_bytes", return_value=b"sample")
        self.mock(gate, "digest", return_value=gate.hashlib.sha256(b"sample").hexdigest())
        self.mock(gate, "definitions", return_value={"Lokhttp3/OkHttpClient;"})
        result = self.probe()
        self.assertEqual(result["candidate"]["duplicate_descriptors"], 0)
        self.assertEqual(result["hypothetical_append"]["duplicate_descriptors"], 1)


if __name__ == "__main__":
    unittest.main(verbosity=2)
