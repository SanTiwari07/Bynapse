"""Update an existing, explicitly named AWS Amplify Hosting manual branch."""
import argparse
import json
from pathlib import Path
import subprocess
import time
from zipfile import ZipFile

import requests

HERE = Path(__file__).resolve().parent


def aws(*args):
    command = ["aws", "--region", "us-east-1", "--no-cli-pager", "--output", "json", *args]
    return json.loads(subprocess.check_output(command, cwd=HERE))


def publish(account, app_id, branch, archive_name):
    archive_path = HERE.parent / "build/deploy" / archive_name
    if aws("sts", "get-caller-identity")["Account"] != account:
        raise SystemExit("Unexpected AWS account")
    app = aws("amplify", "get-app", "--app-id", app_id)["app"]
    if app["platform"] != "WEB" or app.get("repository") or not app["name"].startswith("bynapse-"):
        raise SystemExit("Expected a Bynapse static app without a Git connection")
    url = f"https://{branch}.{app['defaultDomain']}/"
    with ZipFile(archive_path) as archive:
        if url.encode() not in archive.read("index.html") or archive.testzip() is not None:
            raise SystemExit("Rebuild the package for this branch")
    if app.get("customHeaders", "").strip() != (HERE / "headers.yml").read_text().strip():
        aws("amplify", "update-app", "--app-id", app_id, "--custom-headers", "file://headers.yml")
    target = ["--app-id", app_id, "--branch-name", branch]
    deployment = aws("amplify", "create-deployment", *target)
    job = deployment["jobId"]
    print(f"Uploading {archive_path.stat().st_size:,} bytes to Amplify job {job}", flush=True)
    for attempt in range(3):
        try:
            with archive_path.open("rb") as stream:
                response = requests.put(deployment["zipUploadUrl"], data=stream,
                                        timeout=(15, 240), allow_redirects=False)
            if response.status_code == 200:
                break
            print(f"Upload returned HTTP {response.status_code}", flush=True)
        except requests.RequestException as error:
            # The temporary upload URL is a credential. Never print the request or an exception containing it.
            print(type(error).__name__, flush=True)
        time.sleep(2 ** attempt)
    else:
        raise SystemExit("Upload failed")
    target += ["--job-id", job]
    aws("amplify", "start-deployment", *target)
    last = None
    while True:
        info = aws("amplify", "get-job", *target)["job"]
        status = info["summary"]["status"]
        if status != last:
            print(f"Job {job} {status}", flush=True)
            last = status
        if status == "SUCCEED":
            print(url)
            return
        if status in ("FAILED", "CANCELLED"):
            for step in info["steps"]:
                print(step["stepName"], step["status"])
            raise SystemExit("Deployment unsuccessful")
        time.sleep(4)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("account")
    parser.add_argument("app_id")
    parser.add_argument("--branch", default="main")
    parser.add_argument("--archive", default="bynapse.zip", type=lambda value: Path(value).name)
    params = parser.parse_args()
    publish(params.account, params.app_id, params.branch, params.archive)
