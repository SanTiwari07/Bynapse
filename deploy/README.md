# Bynapse on AWS

[Open the Vision Hack demo](https://main.d1i1uo91g4vze7.amplifyapp.com/). Amplify Hosting serves a static site and a signed Android APK in `us-east-1`. The event account has limited access time. This is a manual deployment. Pushing code to Git does not update it.

## What runs where

- The browser runs the app’s Kotlin core in a web worker compiled with TeaVM. The worker has no storage, model or network transports. Once loaded, the examples, typed questions, evidence and reset work offline. Reloading or closing the tab clears the conversation. Use fictional details.
- The non-debuggable Android variant uses `com.bynapse.app.demo`, separate from the USB build. It supports local commands before downloading a model. The optional Gemma 4 E2B download comes directly from a pinned Hugging Face revision and is checked against the published file size and SHA-256 before activation. It can be paused and resumed. Use Wi-Fi and keep the app open while downloading.
- The hosted APK includes no paid service keys or debug credential provider. The Android app can use the existing keyless weather and headline services when online. Camera, microphone and on-device inference belong to the native app.

## Rebuild

Use the Android and Java prerequisites in the main README, Android SDK Build Tools 37.0.0, Python 3 and AWS CLI v2. Run these commands from the repository root on Windows. The browser checks use Playwright with Chromium.

```powershell
python -m pip install requests "qrcode[pil]" playwright
python -m playwright install chromium
$url = 'https://main.d1i1uo91g4vze7.amplifyapp.com/'
.\gradlew.bat :app:assembleDemo :core:test :core:eval :app:lintDemo
.\gradlew.bat -p deploy\web generateJavaScript
.\deploy\sign-demo.ps1
python deploy\package_site.py $url
python deploy\check_site.py
```

The signing helper keeps the demo key and its Windows user-protected password under `%USERPROFILE%\.android\bynapse-demo`, outside the checkout. Retain both under that Windows profile for updates. The packaged files live in the ignored `build/deploy` directory. Only the explicit public file list in `package_site.py` goes into the ZIP.

## Update the existing site

Use an active MFA session in the intended AWS account. Supply the expected 12-digit account ID separately so the publishing script can check it. The branch is `main` and the Amplify app ID is `d1i1uo91g4vze7`.

```powershell
$expectedAccountId = Read-Host 'Expected AWS account ID'
python deploy\publish.py $expectedAccountId d1i1uo91g4vze7
python deploy\check_site.py $url --download
```

The second command downloads the public APK, compares the full file and published checksum with the local build, then tests the real browser UI at four widths. Preserve a verified ZIP locally to redeploy that version if needed.
