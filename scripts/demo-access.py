"""Provision one local, debug-only demo phone over authorized USB. Never print secrets."""
import argparse
import json
from pathlib import Path
import secrets
import subprocess
import time

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("serial", help="USB device serial from adb devices")
parser.add_argument("--clear", action="store_true", help="Erase the device's demo credentials")
args = parser.parse_args()
adb = ["adb", "-s", args.serial]
uri = "content://com.bynapse.app.demo"


def run(*command, data=None):
    return subprocess.run(adb + list(command), input=data, capture_output=True, timeout=12, check=True).stdout


if (":" in args.serial or "adb-tls" in args.serial or
        run("shell", "getprop", "ro.serialno").decode().strip() != args.serial or
        b"adb" not in run("shell", "getprop", "sys.usb.state").strip().split(b",")):
    raise SystemExit("Connect the demo phone over USB.")
payload = {}
if args.clear:
    payload["clear"] = True
else:
    for line in (Path(__file__).resolve().parents[1] / ".env").read_text(encoding="utf-8-sig").splitlines():
        name, _, value = line.partition("=")
        name, value = name.strip(), value.strip().strip("\"'")
        if name in {"GEMINI_API_KEY", "SERPER_API_KEY", "ZENSERP_API_KEY", "BRAVE_API_KEY"} and value:
            payload[name] = value
    if not payload:
        raise SystemExit("No configured keys in the local .env.")
token = secrets.token_hex(16)
run("shell", "am", "force-stop", "com.bynapse.app")
run("shell", "-T", "content", "write", "--uri", f"{uri}/{token}", data=json.dumps(payload).encode())
for _ in range(10):
    if token.encode() in run("shell", "content", "call", "--uri", uri, "--method", "receipt"):
        print("Demo credentials cleared." if args.clear else "Demo credentials provisioned.")
        break
    time.sleep(0.25)
else:
    raise SystemExit("No receipt. Check the USB connection and install the latest debug build.")
