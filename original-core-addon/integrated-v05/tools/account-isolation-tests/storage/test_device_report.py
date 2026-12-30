#!/usr/bin/env python3
import unittest

from device_report import ATTESTATIONS, STEPS, distinct_pairs, summarize, template, validate_probe


def probe(role, action):
    pattern = {"blank": [("read", 1)], "seed": [("read", 1), ("write", 1), ("read", 0)],
               "check": [("read", 0)]}
    count = []
    last = 10
    for kind, step in pattern[action]:
        count.append({"before": last, "after": last + step, "kind": kind})
        last += step
    return {"role": role, "action": action, "status": "OK",
            "rows": ["EMPTY" if action == "blank" else "MATCH"] * 8, "counts": count}


class ReportTests(unittest.TestCase):
    def setUp(self):
        self.report = template()

    def fill(self):
        self.report["attest"] = dict.fromkeys(ATTESTATIONS, True)
        for step, spec in list(STEPS.items())[:9]:
            self.report["storage"][step] = probe(*spec)

    def test_blank_template(self):
        result = summarize(self.report)
        self.assertEqual("INCOMPLETE", result["storage_controls"])
        self.assertEqual({"NOT_RUN"}, set(result["storage"].values()))
        self.assertFalse(result["device_connected_by_tool"])

    def test_positive_controls(self):
        self.fill()
        result = summarize(self.report)
        self.assertEqual("PASS", result["storage_controls"])
        self.assertEqual("NOT_RUN", result["storage"]["A-upgraded"])

    def test_missing_positive_control(self):
        self.fill()
        self.report["storage"]["A-seed"] = None
        self.assertEqual("INCOMPLETE", summarize(self.report)["storage_controls"])

    def test_unconfirmed_environment(self):
        self.fill()
        self.report["attest"]["external_network_blocked"] = False
        with self.assertRaises(ValueError):
            summarize(self.report)

    def test_wrong_role(self):
        self.fill()
        self.report["storage"]["A-return"]["role"] = "B"
        with self.assertRaises(ValueError):
            summarize(self.report)

    def test_foreign_and_unknown(self):
        self.fill()
        state = self.report["storage"]["B-return"]
        state["status"] = "CHECK"
        state["rows"][0] = "UNKNOWN"
        self.assertEqual("INCOMPLETE", summarize(self.report)["storage_controls"])
        state["rows"][0] = "FOREIGN"
        self.assertEqual("FAIL", summarize(self.report)["storage_controls"])

    def test_cache_count_mismatch(self):
        result = probe("A", "seed")
        result["counts"][-1]["after"] += 1
        with self.assertRaises(ValueError):
            validate_probe(result, "A", "seed")

    def test_restart_cache_miss(self):
        result = probe("A", "check")
        result["status"] = "CHECK"
        result["rows"][-1] = "MISSING"
        result["counts"][-1]["after"] += 1
        self.assertEqual("INCOMPLETE", validate_probe(result, "A", "check"))

    def test_duplicate_field(self):
        with self.assertRaises(ValueError):
            distinct_pairs([("storage", None), ("storage", {})])

    def test_unexpected_fields(self):
        self.report["device_serial"] = "synthetic"
        with self.assertRaises(ValueError):
            summarize(self.report)

    def test_no_markers_without_control(self):
        result = probe("A", "blank")
        result["counts"] = []
        with self.assertRaises(ValueError):
            validate_probe(result, "A", "blank")

    def test_system_failure(self):
        self.fill()
        self.report["system"]["picker"] = "FAIL"
        self.assertEqual("FAIL", summarize(self.report)["storage_controls"])


if __name__ == "__main__":
    unittest.main()
