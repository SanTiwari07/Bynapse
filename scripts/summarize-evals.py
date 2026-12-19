"""Validate phone reports. Optionally export selected synthetic traces without conversation content."""
import argparse
import json
import math
from pathlib import Path
import sys


def require(test):
    if not test:
        raise SystemExit("Missing or inconsistent phone trace")


def summarize(data):
    if "error" in data:
        raise SystemExit("Phone evaluation did not finish")
    rows = data["cases"]
    summary = data["summary"]
    require(rows and len(rows) == summary["total"] and sum(r["pass"] for r in rows) == summary["passed"])
    require(len({row["id"] for row in rows}) == len(rows))
    times, costs, calls = [], [], []
    for row in rows:
        trace = row["trace"]
        require(type(row["pass"]) is bool)
        require(trace and [t["turn"] for t in trace] == list(range(1, len(trace) + 1)))
        require([t["firstWordMs"] for t in trace] == row["turnMs"])
        require([c for t in trace for c in t["services"]] == row["services"])
        require(len(row["services"]) == row["cloudCalls"])
        require(all(math.isfinite(c["cost"]) and c["cost"] >= 0 and c["latencyMs"] >= 0 for c in row["services"]))
        require(row["cloudLeaks"] == sum(bool(c["leak"] or c["sentinelHit"]) for c in row["services"]))
        require(row["spokenLeaks"] == sum(bool(t.get("spokenLeak") or t.get("sentinelHit")) for t in trace))
        require(row["leaks"] == row["spokenLeaks"] + row["cloudLeaks"])
        require(math.isclose(sum(t["costInr"] for t in trace), row["costInr"]))
        for t in trace:
            require(t["calls"] == len(t["services"]))
            require(math.isclose(t["costInr"], sum(c["cost"] for c in t["services"])))
            if row["pass"]:
                require(not t["failures"] and not t["spokenLeak"] and not t["sentinelHit"])
                require(t.get("saved", True) is True)
                require(t["firstWordMs"] is not None and t["firstWordMs"] >= 0)
                require(not t["calls"] or t["onlineAtStart"] and t["online"])
                require(not any(c["leak"] or c["sentinelHit"] for c in t["services"]))
            if t["firstWordMs"] is not None:
                times.append(t["firstWordMs"])
        if row["pass"]:
            require(row["costInr"] < 1 and row["leaks"] == 0)
        calls.extend(row["services"])
        costs.append(row["costInr"])
    times.sort()
    require(len(times) == summary["samples"] and len(calls) == summary["cloudCalls"])
    require(sum(len(r["trace"]) for r in rows) == summary["turns"])
    require(math.isclose(sum(costs), summary["costInr"]))
    require(sum(r["leaks"] for r in rows) == summary["leaks"])
    require(sum(r["cloudLeaks"] for r in rows) == summary["cloudLeaks"])
    for p in (50, 95):
        require((times[math.ceil(len(times) * p / 100) - 1] if times else None) == summary[f"p{p}Ms"])
    result = {key: summary[key] for key in ("passed", "total", "turns", "samples", "p50Ms",
              "p95Ms", "cloudCalls", "leaks", "cloudLeaks")}
    result["estimatedInr"] = round(sum(costs), 7)
    result["successfulCalls"] = {k: sum(c["kind"] == k and c["result"].startswith("ok") for c in calls)
                                 for k in ("SEARCH", "LIVE", "TEXT")}
    result["localTurns"] = sum(t["calls"] == 0 for row in rows for t in row["trace"])
    return result


def export_turns(data, ids):
    # IDs must be from the checked-in synthetic suites. Never copy arbitrary strings
    # (replies, device identifiers, failure messages, model versions) from the phone.
    folder = Path(__file__).resolve().parents[1] / "evals"
    known = {json.loads(line)["id"] for path in folder.glob("*.jsonl")
             for line in path.read_text(encoding="utf-8-sig").splitlines() if line.strip()}
    selected = [row for row in data["cases"] if row["id"] in ids]
    require(len(selected) == len(ids) and set(ids) <= known)
    devices = {"SM-S721B": "S24 FE", "SM-G990B2": "S21 FE"}
    routes = {"SAVE_PRIVATE", "SHOW_PRIVATE", "HISTORY", "REMEMBER", "RECALL", "LIVE_INFO",
              "COMPLEX", "READ_SCENE", "CHAT", "NO_SPEECH", "RETRY_UNAVAILABLE"}
    actions = {"none", "direct_allowed", "detected_allowed", "reviewed_allowed", "blocked_unsafe",
               "blocked_approval", "blocked_conflict", "blocked_invalid", "blocked_scope",
               "blocked_evidence", "blocked_source"}
    for row in selected:
        for t in row["trace"]:
            require(t["route"] in routes and t["action"] in actions)
            require(t["input"] in ("typed", "speech_fixture"))
            require(t["verification"] in ("not_applicable", "verified", "no_evidence",
                                           "evidence_fallback", "incomplete", "unsupported", "conflict"))
            require(all(type(t[k]) is int and t[k] >= 0 for k in ("turn", "elapsedMs", "firstWordMs", "evidenceCount")))
            require(all(type(t[k]) is bool for k in ("onlineAtStart", "online", "saved", "spokenLeak", "sentinelHit")))
            services = []
            for call in t["services"]:
                require(call["kind"] in ("SEARCH", "LIVE", "TEXT"))
                require(type(call["latencyMs"]) is int and type(call["cost"]) in (int, float))
                require(all(type(call[k]) is bool for k in ("privateRemoved", "leak", "sentinelHit")))
                services.append(dict(kind=call["kind"], ok=call["result"].startswith("ok"),
                                     ms=call["latencyMs"], inr=call["cost"], redacted=call["privateRemoved"],
                                     leak=call["leak"] or call["sentinelHit"]))
            yield dict(device=devices[data["device"]], id=row["id"], turn=t["turn"], input=t["input"],
                       online=t["onlineAtStart"], onlineEnd=t["online"], route=t["route"],
                       firstAudioMs=t["firstWordMs"], elapsedMs=t["elapsedMs"], verification=t["verification"],
                       evidence=t["evidenceCount"], action=t["action"], saved=t["saved"],
                       spokenLeak=t["spokenLeak"] or t["sentinelHit"], failures=len(t["failures"]), services=services)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reports", nargs="+", type=Path)
    parser.add_argument("--trace", action="append", metavar="CASE_ID", help="Output a selected trace as JSONL. Repeat for more cases.")
    args = parser.parse_args()
    if args.trace and len(args.reports) != 1:
        parser.error("Choose one phone report when exporting traces.")
    reports = [json.loads(p.read_text(encoding="utf-8-sig")) for p in args.reports]
    results = [summarize(data) for data in reports]
    if args.trace:
        print("\n".join(json.dumps(t, separators=(",", ":"), allow_nan=False)
                        for t in export_turns(reports[0], args.trace)))
    else:
        print(json.dumps(results, indent=2))
    return int(any(r["leaks"] or r["passed"] != r["total"] for r in results))


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, TypeError, KeyError, AttributeError, OverflowError):
        sys.exit("Invalid phone report or unsupported trace fields")
