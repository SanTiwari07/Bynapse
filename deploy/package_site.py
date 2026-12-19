"""Prepare only the files meant for public distribution."""
import argparse
import hashlib
import io
from pathlib import Path
import re
from zipfile import ZipFile, ZIP_DEFLATED

import qrcode

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
OUT = ROOT / "build" / "deploy"
APK = OUT / "bynapse-demo.apk"
JS = HERE / "web/build/generated/teavm/js/buddy.js"
FILES = ("index.html", "style.css", "app.js", "worker.js", "metro.png")


def guard(content, label):
    if re.search(rb"(?:AKIA|ASIA)[0-9A-Z]{16}|AIza[\w-]{35}|-----BEGIN (?:RSA |EC )?PRIVATE KEY-----", content):
        raise SystemExit(f"Possible embedded credential in {label}")


def package(url, archive_name):
    if not re.fullmatch(r"https://[a-z0-9-]+\.d[a-z0-9]+\.amplifyapp\.com/", url):
        raise ValueError("Expected the HTTPS Amplify branch URL with a final slash")
    sha = hashlib.sha256(APK.read_bytes()).hexdigest()
    with ZipFile(APK) as app:
        if "META-INF/com/android/build/gradle/app-metadata.properties" not in app.namelist():
            raise SystemExit("Not an Android release artifact")
        for name in app.namelist():
            if name.endswith((".env", ".jks", ".pem", ".p12", ".litertlm", "credentials.json", "local.properties")):
                raise SystemExit("Unexpected file in APK")
            if name.endswith(".dex"):
                dex = app.read(name)
                guard(dex, name)
                if any(b"com/bynapse/app/" + component in dex for component in
                       (b"DemoAccessProvider", b"EvalActivity", b"BenchActivity", b"WakeActivity", b"UiSampleActivity")):
                    raise SystemExit("Debug component in APK")
    data = {name: (HERE / "site" / name).read_bytes() for name in FILES}
    data["icon.svg"] = (ROOT / "logo/Icon.svg").read_bytes()
    data["buddy.js"] = JS.read_bytes()
    if b"askBuddy" not in data["buddy.js"]:
        raise SystemExit("Build the browser project first")
    data["index.html"] = (data["index.html"].decode().replace("__URL__", url)
                          .replace("__SIZE__", str(round(APK.stat().st_size / 1_000_000)))
                          .replace("__SHA256__", sha).encode())
    data[APK.name + ".sha256"] = f"{sha}  {APK.name}\n".encode()
    buffer = io.BytesIO()
    qrcode.make(url, box_size=12, border=4, error_correction=qrcode.constants.ERROR_CORRECT_M).save(buffer, format="PNG")
    data["qr.png"] = buffer.getvalue()
    site = OUT / "site"
    site.mkdir(exist_ok=True)
    with ZipFile(OUT / archive_name, "w", ZIP_DEFLATED, compresslevel=6) as bundle:
        for name, content in data.items():
            guard(content, name)
            (site / name).write_bytes(content)
            bundle.writestr(name, content)
        # The signed APK contains large uncompressed native libraries. Compress
        # the outer archive for the upload without changing any signed bytes.
        bundle.write(APK, APK.name)
    print("Contents:", *sorted(data), APK.name)
    print("APK SHA-256:", sha)
    print("HTTPS URL:", url)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("url")
    parser.add_argument("--archive", default="bynapse.zip", type=lambda value: Path(value).name)
    args = parser.parse_args()
    package(args.url, args.archive)
