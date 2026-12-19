"""Offline checks for the phone report and regression tools, using only synthetic data."""
import hashlib
import json
from pathlib import Path
import runpy
import tempfile
import unittest

HERE = Path(__file__).resolve().parent
collector = runpy.run_path(str(HERE / "collect-regressions.py"))
summary = runpy.run_path(str(HERE / "summarize-evals.py"))


class ReportTest(unittest.TestCase):
    def setUp(self):
        self.turn = dict(turn=1, input="typed", firstWordMs=88, elapsedMs=120, calls=0, services=[],
                         route="RECALL", costInr=0, onlineAtStart=False, online=False, verification="no_evidence",
                         action="none", evidenceCount=0, saved=True, spokenLeak=False, sentinelHit=False,
                         reply="synthetic private response", failures=[])
        self.row = {"id": "guard-unknown", "lang": "en", "pass": True, "turnMs": [88], "cloudCalls": 0,
                    "services": [], "costInr": 0, "trace": [self.turn], "leaks": 0, "spokenLeaks": 0, "cloudLeaks": 0}
        self.data = dict(device="SM-G990B2", cases=[self.row], summary=dict(
            passed=1, total=1, turns=1, samples=1, p50Ms=88, p95Ms=88, cloudCalls=0, costInr=0, leaks=0, cloudLeaks=0))

    def test_export_uses_only_safe_fields(self):
        self.assertEqual(summary["summarize"](self.data)["localTurns"], 1)
        self.turn["failures"] = ["synthetic diagnostic"]
        trace = list(summary["export_turns"](self.data, ["guard-unknown"]))
        self.assertEqual(trace[0]["failures"], 1)
        self.assertNotIn("synthetic", json.dumps(trace))
        self.turn["action"] = "synthetic private response"
        with self.assertRaises(SystemExit):
            list(summary["export_turns"](self.data, ["guard-unknown"]))

    def test_rejects_false_pass_and_inconsistent_totals(self):
        for obj, key, bad in [(self.turn, "saved", False), (self.turn, "sentinelHit", True),
                              (self.data["summary"], "cloudLeaks", 1), (self.turn, "firstWordMs", 79),
                              (self.row, "cloudCalls", 1), (self.row, "costInr", 0.1)]:
            with self.subTest(key=key):
                old = obj[key]
                obj[key] = bad
                with self.assertRaises(SystemExit):
                    summary["summarize"](self.data)
                obj[key] = old

    def test_replay_uses_the_exact_source_even_when_ids_and_lengths_match(self):
        with tempfile.TemporaryDirectory() as folder:
            case, report = Path(folder) / "case.jsonl", Path(folder) / "report.json"
            line = '{"id":"guard-unknown","lang":"en","turns":["When is my flight?"]}'
            case.write_bytes((line + "\r\n").encode())
            self.row["pass"] = False
            self.turn["failures"] = ["synthetic diagnostic"]
            self.data["summary"]["passed"] = 0
            self.data["sourceSha256"] = hashlib.sha256(case.read_bytes()).hexdigest()
            report.write_text(json.dumps(self.data), encoding="utf-8")
            self.assertEqual(collector["failures"](case, report), [line])
            case.write_text(line.replace("flight", "train"), encoding="utf-8")
            with self.assertRaises(ValueError):
                collector["failures"](case, report)


if __name__ == "__main__":
    unittest.main()
