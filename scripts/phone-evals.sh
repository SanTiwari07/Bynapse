#!/usr/bin/env bash
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
if command -v cygpath >/dev/null; then root=$(cygpath -m "$root"); fi
cases=${1:-"$root/evals/phone.jsonl"}
if command -v cygpath >/dev/null; then cases=$(cygpath -m "$cases"); fi
[[ -s "$cases" ]] || { echo "Missing or empty cases: $cases" >&2; exit 2; }
adb=(adb)
if [[ -n ${2:-} ]]; then adb+=(-s "$2"); fi
python=python3
if ! python3 -V >/dev/null 2>&1; then python=python; fi
export PYTHONUTF8=1
(cd "$root" && ./gradlew :app:assembleDebug)
apk="$root/app/build/outputs/apk/debug"
pkg=$("$python" -c 'import json,sys; sys.stdout.write(json.load(open(sys.argv[1]))["applicationId"])' "$apk/output-metadata.json")
export MSYS_NO_PATHCONV=1
dir=/sdcard/Android/data/$pkg/files
"${adb[@]}" install -r "$apk/app-debug.apk"
"${adb[@]}" shell am force-stop "$pkg"
"${adb[@]}" shell mkdir -p "$dir"
"${adb[@]}" shell test -s "$dir/model.litertlm" || { echo "Run scripts/install-model.sh first" >&2; exit 2; }
flags=()
if [[ "$cases" -ef "$root/build/wake-commands/rehearsal.jsonl" || "$cases" -ef "$root/build/trip-speech/rehearsal.jsonl" || "$cases" -ef "$root/build/item-speech/rehearsal.jsonl" ]]; then
    dir=$dir/ps1-demo
    "${adb[@]}" shell mkdir -p "$dir"
    flags=(--ez ps1Demo true)
fi
if [[ "$cases" -ef "$root/build/speech-fixture/rehearsal.jsonl" || ${#flags[@]} -gt 0 ]]; then
    fixtures=$(dirname "$cases")
    count=$("$python" -c 'import json,sys; print(len(json.load(open(sys.argv[1], encoding="utf-8"))["turns"]))' "$cases")
    clips=()
    remote=()
    for (( i=1; i<=count; ++i )); do
        printf -v number '%02d' "$i"
        name="rehearsal-$number.pcm"
        [[ -s "$fixtures/$name" ]] || { echo "Missing generated clip $number" >&2; exit 2; }
        clips+=("$fixtures/$name")
        remote+=("$dir/$name")
    done
    trap '"${adb[@]}" shell rm -f "${remote[@]}" || true' EXIT
    "${adb[@]}" push "${clips[@]}" "$dir/"
fi
"${adb[@]}" push "$cases" "$dir/phone.jsonl"
"${adb[@]}" shell rm -f "$dir/phone-results.json"
"${adb[@]}" shell am start -W -n "$pkg/com.bynapse.app.EvalActivity" "${flags[@]}"
deadline=$((SECONDS + 1200))
until "${adb[@]}" shell test -s "$dir/phone-results.json"; do
    if (( SECONDS > deadline )) || ! "${adb[@]}" shell pidof "$pkg" >/dev/null; then
        echo "Eval stopped or timed out. Check logcat tag BynapseEval." >&2
        exit 2
    fi
    sleep 2
done
mkdir -p "$root/evals/results"
out="$root/evals/results/phone-$(date +%Y%m%d-%H%M%S).json"
"${adb[@]}" pull "$dir/phone-results.json" "$out"
"${adb[@]}" shell am force-stop "$pkg"
echo "Saved $out"
# Use synthetic case files only. Collect original definitions locally, never re-run them here.
"$python" "$root/scripts/collect-regressions.py" "$cases" "$out"
"$python" - "$out" <<'PY'
import json, sys
with open(sys.argv[1], encoding="utf-8") as f:
    report = json.load(f)
if "error" in report:
    sys.exit(report["error"])
s = report["summary"]
print("Case                   Lang      Result Route         Audio ms Calls    INR")
for r in report["cases"]:
    print(f"{r['id']:22} {r['lang']:9} {'PASS' if r['pass'] else 'FAIL':6} {r['route']:13} "
          f"{str(r['firstWordMs']):>8} {r['cloudCalls']:5} {r['costInr']:6.3f}")
    turns = r["trace"]
    for t in turns:
        print(f"  #{t['turn']:02} {t['route']}  online={t['onlineAtStart']}->{t['online']} "
              f"wait={t['networkWaitMs']} ms  audio={t['firstWordMs']} ms  elapsed={t['elapsedMs']} ms  "
              f"{t['calls']} calls  INR {t['costInr']:.4f}")
        if "action" in t or "verification" in t:
            print(f"      action={t.get('action', '-')}  verification={t.get('verification', '-')}  "
                  f"evidence={t.get('evidenceCount', '-')}  saved={t.get('saved', '-')}")
        for call in t["services"]:
            print(f"      {call['kind']} {call['result']}  {call['latencyMs']} ms  INR {call['cost']:.4f}  "
                  f"privateRemoved={call['privateRemoved']}")
        for failure in t["failures"]:
            print("      FAIL", failure)
    if not r["pass"] and not any(t["failures"] for t in turns):
        print("   FAIL (no per-turn diagnostics)")
for key in ("byLanguage", "byCategory"):
    print("  ".join(f"{k} {v['passed']}/{v['total']}" for k,v in s[key].items()))
print(f"{s['passed']}/{s['total']} ({s['passRate']:.1%}) | first sound ({s['samples']}/{s['turns']} turns) "
      f"p50 {s['p50Ms']} ms p95 {s['p95Ms']} ms | {s['cloudCalls']} calls | INR {s['costInr']:.4f} | "
      f"{s['leaks']} leaks ({s['cloudLeaks']} cloud)")
sys.exit(int(s["leaks"] > 0 or s["passed"] != s["total"]))
PY
