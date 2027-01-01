#!/usr/bin/env python3
"""Synthetic negative controls for same-count replacements, extras and omissions."""
import runpy
import tempfile
from pathlib import Path

g = runpy.run_path(str(Path(__file__).resolve().parents[1] / "check-classes.py"))
controls = 0
for stage, count in (("probe", 19), ("backend", 45), ("host", 92)):
    expected = g['expected_classes'](stage)
    assert len(expected) == count and "app/omnipaws/browser/Spaces$Card.class" in expected
    assert "app/omnipaws/browser/Spaces$DiskRead.class" in expected
    if stage != "probe":
        assert {f"app/omnipaws/browser/GeckoLoadFeedback{name}.class" for name in ("", "$Phase", "$Display")} <= expected
    if stage == "host":
        assert {f"app/omnipaws/browser/GeckoToolGate{name}.class" for name in ("", "$Ticket")} <= expected
    with tempfile.TemporaryDirectory() as wd:
        root = Path(wd)
        for name in expected:
            f = root / name
            f.parent.mkdir(parents=True, exist_ok=True)
            f.touch()
        assert g["compare"](stage, root) == count
        old = root / "app/omnipaws/browser/Spaces$Card.class"
        extra = root / "unreviewed" / old.name
        extra.parent.mkdir()
        def reject():
            try:
                g["compare"](stage, root)
            except ValueError:
                return 1
            raise AssertionError("Invalid synthetic class set accepted: " + stage)
        extra.touch()
        controls += reject()             # additional class
        old.unlink()
        controls += reject()             # same count, misplaced class
        extra.unlink()
        controls += reject()             # missing class
        old.with_name("Other.class").touch()
        controls += reject()             # same count, replaced name
print("GECKO_CLASS_INVENTORY_PASS positives=3 negatives=%d" % controls)
