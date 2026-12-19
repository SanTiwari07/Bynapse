"""Validate local phone traces and emit numerical results without conversation content."""
import json
import math
from pathlib import Path
import sys


def require(test):
    if not test:
        raise SystemExit("Missing or inconsistent phone trace")


def summarize(path):
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    if "error" in data:
        raise SystemExit("Phone evaluation did not finish")
    rows = data["cases"]
    summary = data["summary"]
    require(rows and len(rows) == summary["total"] and sum(r["pass"] for r in rows) == summary["passed"])
    times, costs, passed, calls = [], [], 0, []
    for row in rows:
        trace = row["trace"]
        require(trace and [t["turn"] for t in trace] == list(range(1, len(trace) + 1)))
        require([t["firstWordMs"] for t in trace] == row["turnMs"])
        require([c for t in trace for c in t["services"]] == row["services"])
        require(len(row["services"]) == row["cloudCalls"])
        require(math.isclose(sum(t["costInr"] for t in trace), row["costInr"]))
        for t in trace:
            require(t["calls"] == len(t["services"]))
            require(math.isclose(t["costInr"], sum(c["cost"] for c in t["services"])))
            if row["pass"]:
                require(not t["failures"] and not t["spokenLeak"] and not t["sentinelHit"])
                require(t["firstWordMs"] is not None and t["firstWordMs"] >= 0)
                require(not t["calls"] or t["onlineAtStart"] and t["online"])
                require(not any(c["leak"] or c["sentinelHit"] for c in t["services"]))
            if t["firstWordMs"] is not None:
                times.append(t["firstWordMs"])
        if row["pass"]:
            require(row["costInr"] < 1 and row["leaks"] == 0)
            passed += 1
        calls.extend(row["services"])
        costs.append(row["costInr"])
    times.sort()
    require(len(times) == summary["samples"] and len(calls) == summary["cloudCalls"])
    require(sum(len(r["trace"]) for r in rows) == summary["turns"])
    require(math.isclose(sum(costs), summary["costInr"]))
    require(sum(r["leaks"] for r in rows) == summary["leaks"])
    for p in (50, 95):
        require((times[math.ceil(len(times) * p / 100) - 1] if times else None) == summary[f"p{p}Ms"])
    result = {key: summary[key] for key in ("passed", "total", "turns", "samples", "p50Ms",
              "p95Ms", "cloudCalls", "leaks", "cloudLeaks")}
    result["estimatedInr"] = round(sum(costs), 7)
    result["successfulCalls"] = {k: sum(c["kind"] == k and c["result"].startswith("ok") for c in calls)
                                 for k in ("SEARCH", "LIVE", "TEXT")}
    result["localTurns"] = sum(t["calls"] == 0 for row in rows for t in row["trace"])
    return result


if len(sys.argv) < 2:
    raise SystemExit("Supply one or more phone result files")
results = [summarize(path) for path in sys.argv[1:]]
print(json.dumps(results, indent=2))
sys.exit(int(any(r["leaks"] or r["passed"] != r["total"] for r in results)))
