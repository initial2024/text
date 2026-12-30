#!/usr/bin/env python3
"""Validate synthetic probe observations offline. No ADB, device or network access."""
import argparse
import json
from pathlib import Path
import sys

STEPS = {
    "A-blank": ("A", "blank"), "A-seed": ("A", "seed"),
    "B-blank": ("B", "blank"), "B-seed": ("B", "seed"),
    "A-return": ("A", "check"), "B-return": ("B", "check"),
    "G-blank": ("G", "blank"), "G-seed": ("G", "seed"), "G-replaced": ("G", "blank"),
    "A-restarted": ("A", "check"), "B-restarted": ("B", "check"),
    "A-upgraded": ("A", "check"), "B-upgraded": ("B", "check"),
}
ATTESTATIONS = ("authorized", "disposable_device_or_emulator", "synthetic_profiles_only",
                "same_loopback_fixture", "external_network_blocked")
ACTIONS = ("blank", "seed", "check")
ROWS = ("EMPTY", "MATCH", "FOREIGN", "UNEXPECTED", "MISSING", "UNKNOWN")
SYSTEM_CASES = ("handoff", "revocation", "picker", "ime_clipboard", "vault_auth",
                "extension_scope", "offline_reconnect", "crash_recovery")


def require(condition, label):
    if not condition:
        raise ValueError(label)


def fields(obj, names, label):
    require(isinstance(obj, dict) and set(obj) == set(names), label)


def validate_probe(probe, role, action):
    fields(probe, ("action", "role", "status", "rows", "counts"), "unexpected probe fields")
    require(role in ("A", "B", "G") and action in ACTIONS, "invalid step")
    require((probe["role"], probe["action"]) == (role, action), "role or action mismatch")
    rows = probe["rows"]
    require(isinstance(rows, list) and len(rows) == 8 and all(r in ROWS for r in rows),
            "expected eight known observations")
    reads = probe["counts"]
    require(isinstance(reads, list) and len(reads) <= (3 if action == "seed" else 1),
            "unexpected HTTP counter count")
    changes = []
    last = 0
    for item in reads:
        fields(item, ("before", "after", "kind"), "invalid HTTP counter")
        lo, hi, kind = item["before"], item["after"], item["kind"]
        require(type(lo) is int and type(hi) is int and 0 <= last <= lo <= hi <= 2**53 - 1
                and kind in ("read", "write"), "invalid HTTP counter bounds or kind")
        changes.append((kind, hi - lo))
        last = hi
    status = probe["status"]
    expected = "EMPTY" if action == "blank" else "MATCH"
    positive = rows == [expected] * 8
    proof = {"blank": [("read", 1)], "check": [("read", 0)],
             "seed": [("read", 1), ("write", 1), ("read", 0)]}
    if status == "OK":
        require(positive and changes == proof[action], "positive result lacks HTTP hit/miss evidence")
        return "PASS"
    if status == "REFUSED":
        require(action == "seed" and any(r != "EMPTY" for r in rows)
                and all(kind == "read" for kind, _ in changes), "invalid write refusal")
    elif status == "INCOMPLETE":
        require(action == "seed", "only a seed can be incomplete")
    else:
        require(status == "CHECK" and not positive, "contradictory probe status")
    if "FOREIGN" in rows or "UNEXPECTED" in rows:
        return "FAIL"
    return "INCOMPLETE"


def template():
    return {
        "schema": 1, "environment": "android-geckoview",
        "attest": dict.fromkeys(ATTESTATIONS, False),
        "storage": dict.fromkeys(STEPS),
        "system": dict.fromkeys(SYSTEM_CASES, "NOT_RUN"),
    }


def summarize(report):
    fields(report, template(), "unexpected report fields")
    require(type(report["schema"]) is int and report["schema"] == 1
            and report["environment"] == "android-geckoview", "expected Android report schema 1")
    attest, storage, system = (report[k] for k in ("attest", "storage", "system"))
    fields(attest, ATTESTATIONS, "invalid attestations")
    fields(storage, STEPS, "invalid storage steps")
    fields(system, SYSTEM_CASES, "invalid system cases")
    require(all(type(v) is bool for v in attest.values()), "attestations must be booleans")
    require(all(v in ("PASS", "FAIL", "UNKNOWN", "NOT_RUN") for v in system.values()),
            "invalid system status")
    if any(value is not None for value in storage.values()) or any(v != "NOT_RUN" for v in system.values()):
        require(all(attest.values()), "confirm every test-environment prerequisite first")
    results = {step: ("NOT_RUN" if storage[step] is None else validate_probe(storage[step], *spec))
               for step, spec in STEPS.items()}
    # A blank report alone cannot establish isolation. Retain the isolated
    # read-back sequence in the result even when an operator skipped a step.
    core = list(STEPS)[:9]
    result = "PASS" if all(results[k] == "PASS" for k in core) else "INCOMPLETE"
    if "FAIL" in results.values() or "FAIL" in system.values():
        result = "FAIL"
    return {"record_kind": "operator_supplied", "storage_controls": result,
            "storage": results, "system": system, "device_connected_by_tool": False}


def distinct_pairs(pairs):
    result = dict(pairs)
    require(len(result) == len(pairs), "duplicate JSON field")
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", nargs="?", type=Path)
    args = parser.parse_args()
    try:
        if args.report is None:
            result = template()
        else:
            with args.report.open("rb") as inp:
                data = inp.read(65537)
            require(len(data) <= 65536, "report exceeds 64 KiB")
            result = summarize(json.loads(data, object_pairs_hook=distinct_pairs))
    except (OSError, ValueError) as exc:
        sys.exit("REPORT INVALID " + str(exc))
    print(json.dumps(result, ensure_ascii=False, indent=2))
    if result.get("storage_controls") == "FAIL":
        sys.exit(1)


if __name__ == "__main__":
    main()
