"""Copy failed synthetic definitions locally. No replies, payloads or automatic replays."""
import hashlib
import json
from pathlib import Path
import sys
import tempfile


def require(condition):
    if not condition:
        raise ValueError("Incomplete or mismatched evaluation")


def failures(source, report):
    # Keep original JSONL lines so no field from a phone report can enter the replay file.
    original = source.read_bytes()
    lines = [s for s in original.decode("utf-8-sig").splitlines() if s.strip()]
    data = json.loads(report.read_text(encoding="utf-8-sig"))
    require("error" not in data)
    # Earlier reports lack this field. New ones bind the replay to the exact file the phone read.
    if "sourceSha256" in data:
        require(data["sourceSha256"] == hashlib.sha256(original).hexdigest())
    rows, summary = data["cases"], data["summary"]
    require(lines and len(lines) == len(rows) == summary["total"])
    seen, failed, turns = set(), [], 0
    for line, row in zip(lines, rows):
        case = json.loads(line)
        key, prompts, trace = case["id"], case["turns"], row["trace"]
        require(isinstance(key, str) and key.strip() and key not in seen and row["id"] == key)
        seen.add(key)
        require(case["lang"] == row["lang"] and isinstance(row["pass"], bool))
        require(isinstance(prompts, list) and prompts and all(isinstance(t, str) and t.strip() for t in prompts))
        require(len(prompts) == len(trace) == len(row["turnMs"]))
        mode = "speech_fixture" if case.get("speechFixture") else "typed"
        for number, turn in enumerate(trace, 1):
            require(turn["turn"] == number and turn.get("input", "typed") == mode)
            require(isinstance(turn["failures"], list))
            require(not row["pass"] or not turn["failures"])
        turns += len(prompts)
        if not row["pass"]:
            failed.append(line)
    require(turns == summary["turns"] and summary["passed"] == len(rows) - len(failed))
    return failed


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit("Usage: collect-regressions.py SYNTHETIC_INPUT.jsonl REPORT.json")
    try:
        failed = failures(Path(sys.argv[1]), Path(sys.argv[2]))
    except (OSError, KeyError, TypeError, ValueError, AttributeError):
        sys.exit("Incomplete or mismatched evaluation. No regression file written.")
    if failed:
        folder = Path(__file__).resolve().parents[1] / "evals" / "results"
        folder.mkdir(parents=True, exist_ok=True)
        with tempfile.NamedTemporaryFile("w", encoding="utf-8", newline="\n", dir=folder,
                                         prefix="regressions-", suffix=".jsonl", delete=False) as out:
            out.writelines(line + "\n" for line in failed)
        print(f"Saved {len(failed)} failing input cases to {out.name}")
        print("Review cloud settings before manual replay. No cases rerun.")
