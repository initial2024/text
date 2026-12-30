#!/usr/bin/env python3
"""Dependency-free regression tests for the DEX gate.

Synthetic fixtures exercise string ordering, class tables and ZIP entries.
They contain no executable code.
"""
import hashlib
import io
import pathlib
import struct
import sys
import unittest
import zipfile
import zlib

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from check_dex_integrity import check_archive, check_dex


def fixture(strings):
    data = bytearray(112 + len(strings) * 4)
    data[:8] = b"dex\n035\0"
    struct.pack_into("<I", data, 0x38, len(strings))
    struct.pack_into("<I", data, 0x3C, 112)
    for i, value in enumerate(strings):
        encoded = value.encode("utf-8")
        if len(value) >= 128:
            raise ValueError("test fixture strings must be short")
        pos = len(data)
        data += bytes((len(value), len(encoded))) + encoded + b"\0"
        # DEX string_data_item has UTF-16 length (ULEB128), then MUTF8.
        # Fixture here uses ASCII where lengths coincide; one byte is enough.
        # The first byte is length; second is first content byte, so rebuild:
        data[pos:] = bytes((len(value),)) + encoded + b"\0"
        struct.pack_into("<I", data, 112 + i * 4, pos)
    struct.pack_into("<I", data, 0x20, len(data))
    data[12:32] = hashlib.sha1(data[32:]).digest()
    struct.pack_into("<I", data, 8, zlib.adler32(data[12:]) & 0xffffffff)
    return bytes(data)


def class_fixture(name, parent=None, flags=1, bad_parent=False):
    """Small tables for the reader. No executable bytecode."""
    strings = sorted({name} | ({parent} if parent is not None else set()))
    data = bytearray(fixture(strings))
    data.extend(b"\x00" * (-len(data) % 4))
    struct.pack_into("<II", data, 36, 112, 0x12345678)
    struct.pack_into("<II", data, 64, len(strings), len(data))
    for index in range(len(strings)):
        data.extend(struct.pack("<I", index))
    struct.pack_into("<II", data, 96, 1, len(data))
    parent_index = 0xffffffff if parent is None else strings.index(parent)
    if bad_parent:
        parent_index = len(strings)
    data.extend(struct.pack("<8I", strings.index(name), flags, parent_index,
                            0, 0xffffffff, 0, 0, 0))
    struct.pack_into("<I", data, 32, len(data))
    data[12:32] = hashlib.sha1(data[32:]).digest()
    struct.pack_into("<I", data, 8, zlib.adler32(data[12:]) & 0xffffffff)
    return bytes(data)


class InheritanceTests(unittest.TestCase):
    def check(self, *dexes):
        buf = io.BytesIO()
        with zipfile.ZipFile(buf, "w") as archive:
            for index, dex in enumerate(dexes, 1):
                archive.writestr("classes" + (str(index) if index > 1 else "") + ".dex", dex)
        return check_archive(buf)

    def test_secondary_without_primary_dex(self):
        buf = io.BytesIO()
        with zipfile.ZipFile(buf, "w") as archive:
            archive.writestr("classes2.dex", class_fixture("Lapp/Main;"))
        with self.assertRaisesRegex(ValueError, "Missing classes.dex"):
            check_archive(buf)

    def test_duplicate_entry_cannot_hide_another_class(self):
        buf = io.BytesIO()
        with zipfile.ZipFile(buf, "w") as archive:
            archive.writestr("classes.dex", class_fixture("Lapp/First;"))
            with self.assertWarns(UserWarning):
                archive.writestr("classes.dex", class_fixture("Lapp/Second;"))
        with self.assertRaisesRegex(ValueError, "Duplicate DEX entry"):
            check_archive(buf)

    def test_later_final_parent_and_reversed_archive_order(self):
        child = class_fixture("Lapp/Child;", "Llib/Base;")
        parent = class_fixture("Llib/Base;", "Ljava/lang/Object;", flags=0x11)
        for pair in ((child, parent), (parent, child)):
            with self.subTest(child_first=pair[0] == child):
                with self.assertRaisesRegex(ValueError, "Subclass of final class"):
                    self.check(*pair)

    def test_nonfinal_parent_and_final_child(self):
        child = class_fixture("Lapp/Child;", "Llib/Base;", flags=0x11)
        parent = class_fixture("Llib/Base;", "Ljava/lang/Object;", flags=0x401)
        self.assertEqual(self.check(child, parent)["status"], "PASS_DEX_INTEGRITY")

    def test_external_and_unrelated_classes_do_not_conflict(self):
        self.check(class_fixture("Lapp/View;", "Landroid/view/View;"),
                   class_fixture("Lother/View;", flags=0x11))

    def test_bad_parent_index_rejected(self):
        with self.assertRaisesRegex(ValueError, "Superclass type index"):
            self.check(class_fixture("Lapp/Child;", bad_parent=True))

    def test_duplicate_class_cannot_hide_flags(self):
        with self.assertRaisesRegex(ValueError, "Duplicate DEX class"):
            self.check(class_fixture("Llib/Base;"), class_fixture("Llib/Base;", flags=0x11))


class DexSortingTests(unittest.TestCase):
    def test_good_dex(self):
        result = check_dex(fixture(["com.example", "com.omnigate.core.action.TOGGLE_OVERLAY"]))
        self.assertEqual(result["string_order"], "PASS")

    def test_reordered_string_ids_with_correct_hashes_must_fail(self):
        # Reproduces real v0.5.3 failure sequence, independent of signing.
        bad = fixture(["com.omnigate.core.action.TOGGLE_OVERLAY", "com.example"])
        with self.assertRaisesRegex(ValueError, "Out-of-order string_ids"):
            check_dex(bad)

    def test_modified_dex_without_matching_hash_must_fail(self):
        bad = bytearray(fixture(["alpha", "bravo"]))
        bad[-3] ^= 1
        with self.assertRaisesRegex(ValueError, "SHA-1"):
            check_dex(bytes(bad))

    def test_truncated_dex_must_fail(self):
        with self.assertRaises(ValueError):
            check_dex(b"not a dex")


if __name__ == "__main__":
    unittest.main(verbosity=2)
