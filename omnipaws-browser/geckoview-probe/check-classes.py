#!/usr/bin/env python3
"""Fail on missing, extra, or misplaced project classes (not merely a count)."""
from pathlib import Path
import sys

def expected_classes(stage):
    if stage not in ("probe", "backend", "host"):
        raise ValueError("Unknown Gecko source stage: " + stage)
    names = set()
    for line in Path(__file__).with_name("expected-classes.tsv").read_text(encoding="utf-8").splitlines():
        if line and not line.startswith("#"):
            stages, name = line.split("\t")
            if stage in stages.split(","):
                if name in names:
                    raise ValueError("Duplicate class inventory row: " + name)
                names.add(name)
    if not names:
        raise ValueError("Empty class inventory")
    return names

def compare(stage, root):
    expected = expected_classes(stage)
    actual = {p.relative_to(root).as_posix() for p in root.rglob("*.class") if p.is_file()}
    if actual != expected:
        raise ValueError("Class inventory mismatch: missing=%s extra=%s" %
                         (sorted(expected - actual), sorted(actual - expected)))
    return len(expected)

if __name__ == "__main__":
    if len(sys.argv) != 3:
        raise SystemExit("usage: check-classes.py <probe|backend|host> <classes-root>")
    try:
        print(compare(sys.argv[1], Path(sys.argv[2])))
    except ValueError as err:
        raise SystemExit(str(err))
