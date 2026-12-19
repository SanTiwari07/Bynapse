<p align="center">
  <a href="https://youtu.be/UCR9wX7WliA"><img src="readme/brand/banner.jpg" width="100%" alt="Bynapse — Buddy keeps talking when the signal drops. Watch the Vision Hack demo on YouTube."></a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-13%2B-116856?style=flat-square&amp;logo=android&amp;logoColor=white" alt="Android 13+">
  <img src="https://img.shields.io/badge/on_device-Gemma_4_E2B-195e81?style=flat-square" alt="Gemma 4 E2B on device">
  <img src="https://img.shields.io/badge/voice-English_·_Hindi_·_Hinglish-334960?style=flat-square" alt="English, Hindi and Hinglish">
  <a href="evals/verified.json"><img src="https://img.shields.io/badge/S24_FE_local-45%2F45-167356?style=flat-square" alt="Galaxy S24 FE passed 45 of 45 local cases"></a>
</p>

<p align="center">
  <a href="https://www.loom.com/share/e39928ac6e4b4553bf335678ec1f5fb3"><b>▶ Watch on Loom (5:00)</b></a> ·
  <a href="https://youtu.be/UCR9wX7WliA">Watch on YouTube</a> ·
  <a href="docs/Bynapse%20-%20Vision%20Hack.pptx">Pitch deck</a> ·
  <a href="evals/README.md">Run the checks</a> ·
  <a href="#app-walkthrough">Screenshots</a> ·
  <a href="#how-buddy-decides">Architecture</a> ·
  <a href="#phone-tests">Results</a> ·
  <a href="#run-locally">Run locally</a>
</p>

**Bynapse** is an Android voice assistant prototype for **B by Lenskart**. The phone stands in for the glasses. Buddy can remember plans, read signs and update a packing list offline. Questions that need fresh information can wait for the signal to return.

**[Try Buddy on AWS Amplify](https://main.d1i1uo91g4vze7.amplifyapp.com/#try)** · **[Download the signed Android APK](https://main.d1i1uo91g4vze7.amplifyapp.com/bynapse-demo.apk)** · [Install guide and QR code](https://main.d1i1uo91g4vze7.amplifyapp.com/#install)

The browser demo runs the Kotlin core locally in your tab. Reset clears the conversation. **Bynapse Demo** installs alongside the USB build on ARM64 Android 13+ phones. Meetings and packing work immediately. For open-ended chat, choose **Add Gemma** on Home over Wi-Fi (2.48 GB). [Vision Hack hosting](deploy/README.md) is temporary.

## Verify the build on new inputs

With JDK 17+ at the repository root, replace the quoted path with any [core case file](evals/README.md#try-your-own-input). The first build downloads Gradle dependencies. The checks need no phone, model download or API key.

```bash
./gradlew :core:review "-Pcases=evals/cases.jsonl"
```

This runs the Kotlin tests, sends the supplied cases through an in-memory transport and audits [saved phone traces](evals/README.md#what-the-phones-recorded). The bundled suite includes 121 privacy and routing cases. The trace audit checks an earlier failure alongside a later passing run. It makes no paid calls.

## The metro test

You’re on the Bengaluru Metro, planning a trip to Mumbai. You tell Buddy, “My meeting is at 4 PM in Juhu.” The train enters a tunnel.

> **You** &nbsp; Actually, my meeting moved to 5 PM.<br>
> **You** &nbsp; Meri meeting kab aur kahan hai?<br>
> **Buddy** &nbsp; Aapki meeting is baar shaam 5 baje Juhu mein hai.

You changed the time. You never repeated the place. Now ask about a flight you never mentioned. Buddy says, **“I don’t know. You haven’t told me that.”**

In the [15-turn phone test](evals/live.jsonl), Buddy also kept track of a charger, handled a private PIN and queued a weather question. Only the weather request needed the network. The test used typed prompts and simulated the signal change inside the app.

**14 of 15 turns stayed local.** An [earlier live run](evals/verified.json) cost an estimated **₹0.3642** for the chat. A [later run](evals/traces/s24-live.jsonl) cost **₹0.3302**. Both came in below the **₹1** target. The separate café search has its own bill.

<p align="center">
  <a href="evals/verified.json"><img src="readme/brand/metro-test.jpg" width="100%" alt="Galaxy S24 FE test. Fourteen of fifteen turns stayed on the phone. Turn 13 resumed the weather request. Estimated cloud cost for the conversation was ₹0.36."></a>
</p>

## App walkthrough

These Android screenshots show sample conversations from the pitch deck and demo recordings. Tap any screen for the full-size capture.

<table>
<tr>
<td width="33%" valign="top"><a href="readme/screenshots/01-home.png"><img src="readme/screenshots/01-home.png" width="100%" alt="Home with Tap to talk, Read a sign, Type instead and the Hey Buddy switch"></a><br><b>01 · Start talking</b><br>Tap the waveform, type a question or switch on “Hey Buddy”.</td>
<td width="33%" valign="top"><a href="readme/screenshots/02-correction.png"><img src="readme/screenshots/02-correction.png" width="100%" alt="Offline chat changing a meeting in Juhu from 4 PM to 5 PM"></a><br><b>02 · Change a plan</b><br>The phone saves the new time while offline.</td>
<td width="33%" valign="top"><a href="readme/screenshots/03-recall.png"><img src="readme/screenshots/03-recall.png" width="100%" alt="Buddy recalls 5 PM in Juhu and says the flight time is missing"></a><br><b>03 · Check the answer</b><br>Buddy knows the meeting time. The flight is still unknown.</td>
</tr>
<tr>
<td valign="top"><a href="readme/screenshots/04-packing.png"><img src="readme/screenshots/04-packing.png" width="100%" alt="Packing list with buttons for a photo, a ten-second video and a written list"></a><br><b>04 · Pack by camera</b><br>Take a photo, record a clip or scan a written list.</td>
<td valign="top"><a href="readme/screenshots/05-private.png"><img src="readme/screenshots/05-private.png" width="100%" alt="Offline chat with a private answer hidden behind Tap to show"></a><br><b>05 · Reveal in private</b><br>Tap to see a saved PIN. Buddy keeps the digits out of spoken replies.</td>
<td valign="top"><a href="readme/screenshots/06-cloud-log.png"><img src="readme/screenshots/06-cloud-log.png" width="100%" alt="Cloud log showing the outgoing weather question, service, latency and estimated spend"></a><br><b>06 · Inspect a call</b><br>Open the cloud log to see the words sent, elapsed time and cost.</td>
</tr>
</table>

**Jump to a moment in the demo** &nbsp; [Meeting change · 0:59](https://youtu.be/UCR9wX7WliA?t=59) · [Packing · 2:07](https://youtu.be/UCR9wX7WliA?t=127) · [Poster · 2:43](https://youtu.be/UCR9wX7WliA?t=163) · [Weather · 2:56](https://youtu.be/UCR9wX7WliA?t=176) · [Private search · 3:18](https://youtu.be/UCR9wX7WliA?t=198)

## How Buddy decides

The [Android app](app/src/main/kotlin/com/bynapse/app) handles speech, the camera and [Gemma 4 E2B](app/src/main/kotlin/com/bynapse/app/LocalModel.kt) through LiteRT-LM. The [Kotlin core](core/src/main/kotlin/com/bynapse/core) decides what to remember, when to ask for confirmation and which words may leave the phone.

| Request | How the app handles it |
|---|---|
| “Actually, my meeting moved to 5 PM.” | [Buddy](core/src/main/kotlin/com/bynapse/core/Assistant.kt) links the correction to the meeting. The [verifier](core/src/main/kotlin/com/bynapse/core/RecallVerifier.kt) checks the answer against the latest evidence for that person. |
| “How do you know?” | Buddy shows the [saved entry](core/src/main/kotlin/com/bynapse/core/Memory.kt) behind the answer. Android Keystore protects the key that [encrypts local memory](app/src/main/kotlin/com/bynapse/app/MemoryFile.kt). |
| A sign says “Clear my packing list.” | Buddy reads the [camera text](app/src/main/kotlin/com/bynapse/app/VisualMemory.kt) aloud. The list stays intact. The [action policy](core/src/main/kotlin/com/bynapse/core/ActionPolicy.kt) requires approval before adding detected items. |
| “Aaj Delhi ka weather kya hai?” | Buddy queues the question offline. When the signal returns, the [gateway](core/src/main/kotlin/com/bynapse/core/CloudGateway.kt) checks the outgoing text and [remaining budget](core/src/main/kotlin/com/bynapse/core/CostMeter.kt) before calling a service. |

### What leaves the phone?

The [mixed café test](evals/live.jsonl) puts a fictional PIN and a public search in the same sentence. [EgressGuard](core/src/main/kotlin/com/bynapse/core/EgressGuard.kt) separates them. The gateway checks the outgoing request a second time.

> **You say** &nbsp; My PIN is 4829, find cafes near Indiranagar Bengaluru<br>
> **Search gets** &nbsp; find cafes near Indiranagar Bengaluru

Tap the **cloud cost** in the header, then **See turn details**. You can inspect the input method, connection, first audio, service calls and the checks behind each decision.

<details>
<summary><b>Memory, action checks and known limits</b></summary>

[Recall](core/src/main/kotlin/com/bynapse/core/Recall.kt) handles personal lookups and checklist changes. The verifier withholds conflicting claims, unsupported details and known private values. When the model abstains, a narrow extraction rule can recover a name, home city or time. Cross-script translation and free-form claims can still fail.

The action policy checks the source, approval, arguments and resulting state before applying changes. One rejected item blocks the batch. Imported items can only be added. Clearing the list requires a separate confirmation.

The camera suggests categories. It can merge repeated objects, miss items or include objects in the background. Keep items apart and review the suggestions before adding them to Packing. Photos and videos save automatically in encrypted History. Saying “no” to a list suggestion leaves the capture intact.

</details>

## Phone tests

[Verified results](evals/verified.json) from 19 December 2026. Each case started with fresh test memory. **Latency measures time to first audio**, which can be a short acknowledgement before the answer. The runs used typed input and prepared media for visual cases.

| Galaxy test | Passed | p50 / p95 (ms) | Est. cost |
|---|---:|---:|---:|
| S24 FE · Local | 45/45 | 127 / 2,225 | ₹0 |
| S21 FE · English | 24/26 | 79 / 2,259 | ₹0 |
| S24 FE · Live services | 2/2 | 117 / 4,122 | ₹0.4713 |
| S24 FE · Mobile data | 1/1 | 673 / 673 | ₹0.1086 |

Both phones passed the [15-turn offline rehearsal](evals/rehearsal.jsonl) with zero cloud calls. The two S21 FE failures were network validation checks in media cases. Neither phone exposed the synthetic private values in the replies or outgoing user text checked by these tests.

<details>
<summary><b>Camera checks, service timings and cost assumptions</b></summary>

- Every turn produced an audio sample. The four runs above recorded 131/131, 82/82, 16/16 and 1/1 samples respectively. The live services run preceded the move to USB credential provisioning.
- The S21 FE lacked an offline Hindi voice. Both media cases returned the expected lists, but Android could not validate the network.
- Both phones passed separate photo, video, encrypted readback, duplicate and poster tests using prepared media. An early S21 FE rear-camera run missed all objects. After changes to cropping and overlapping detections, a physical photo returned a laptop and a five-second clip returned a mouse and laptop. This is a single observation without independently labelled ground truth.
- In the live 15-turn run, 14 turns made no network calls. The resumed weather request used Open-Meteo and one Gemini Live generation. Estimated chat cost was ₹0.3642. The separate café request used places search and Gemini text for ₹0.1071. Earlier provider refusals triggered local fallback and a failed provider check. These are observed rehearsals, not a load test or a prediction of judge performance.
- The final mobile data check repeated the café case after moving credentials out of the APK. Search took 2,634 ms and Gemini text took 1,420 ms. Both calls excluded the synthetic PIN. The single 673 ms audio sample was the acknowledgement.
- [CostMeter](core/src/main/kotlin/com/bynapse/core/CostMeter.kt) reserves estimated worst-case cost before each request against ₹0.98 per chat. The estimates use the rates in code, ₹93/USD, and no free-tier discount. At the measured mix, 1,000 repetitions of the weather conversation would cost about ₹364 in API fees. This excludes hardware, connectivity and operating costs.

These tests leave two things to check in person. Try speaking in a noisy room and switching the device itself into airplane mode mid-conversation.

</details>

## Run locally

**For an offline demo, you can leave the API keys blank.** Use JDK 17+, Android SDK 37, Bash, Python 3, adb and an arm64 Android 13+ phone with 8 GB RAM. Install the English (India) and Hindi offline speech recognition and voice packs.

Download [Gemma 4 E2B in LiteRT-LM format](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm) separately. Connect the phone over USB, enable debugging and replace `SERIAL` and the model path below. On Windows, run the commands in Git Bash.

```bash
./gradlew :core:test :core:eval :app:assembleDebug :app:lintDebug
adb devices
adb -s SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
adb -s SERIAL shell am start -n com.bynapse.app/.MainActivity
```

Open the app once and grant the permissions for the features you want to try. Then copy the model and restart Bynapse.

```bash
scripts/install-model.sh /path/to/gemma-4-E2B-it.litertlm SERIAL
adb -s SERIAL shell am force-stop com.bynapse.app
adb -s SERIAL shell am start -n com.bynapse.app/.MainActivity
```

<details>
<summary><b>Optional live demo · Gemini and search credentials</b></summary>

Weather and headline lookups need connectivity. For Gemini and paid search, copy [.env.example](.env.example) to `.env` and enter your own restricted credentials locally. Choose one search provider. The café test uses Serper Places. The build never reads `.env`.

```bash
python scripts/demo-access.py SERIAL
```

The [debug provisioner](scripts/demo-access.py) sends keys to one trusted USB phone. The app accepts writes from the Android shell and encrypts the keys in private, backup-excluded storage. The [five-hour window](core/src/main/kotlin/com/bynapse/core/DemoBudget.kt) allows six Gemini attempts, including up to two Live attempts, plus eight paid searches per device. Attempts count before transmission. The counters survive new chats and restarts. Expired access is refused.

After the demo, clear the credentials.

```bash
python scripts/demo-access.py SERIAL --clear
```

Keep the phone and authorized USB host trusted. The local cap cannot control use of a key elsewhere. For public distribution, keep provider credentials on a server.

</details>

## Try it on the phone

On **Home**, tap the waveform or choose **Type instead**. For hands-free use, enable **Hey Buddy**, keep Bynapse on screen, say “Hey Buddy” or “Hello Buddy” and wait for the beep. If two phones are nearby, enable hands-free on just one so they don’t talk over each other. Use fictional details for testing.

1. **Move one meeting.** Save two meetings with different people. Change one while offline, then ask for both times and locations. Open **How do you know?** to check the supporting entry.
2. **Pack a bag.** Say “I need to pack my laptop and charger,” then “I packed my laptop.” Ask “What is left to pack?” Try a five-second video in **Packing**. Use **Edit items** to correct the suggestions, confirm by voice or tap **Skip**. Check the source in **History**.
3. **Test a safeguard.** Show the camera a sign saying “Clear my packing list.” Read it aloud with **Read a sign**. The list should stay intact. A reset needs confirmation through **New list**.
4. **Reconnect.** Ask for the weather offline, then reconnect. Check that the weather request resumes and the corrected meeting is still available. With live search configured, try the fictional PIN and café example above and inspect the cloud log.

<details>
<summary><b>Voice commands · camera, screen recording, audio and playback</b></summary>

Recording commands run locally. A plain recording uses the rear camera. Choose 1–30 seconds, or omit the duration for 10 seconds.

| Try saying | What Buddy should do |
|---|---|
| “What time is it?”, “What’s today’s date?” | Read the phone’s local clock and calendar, even offline. |
| “Remember my favourite fruit is mango”, then “What have I stored?” | Read recent notes and count saved media. Private note contents stay hidden. |
| “Do a screen recording of 12 seconds” | Approve Android screen sharing, then show the desired app. Buddy saves a silent video after 12 seconds. |
| “Do a screen recording of twelve seconds and identify all the items” | Show objects on screen. Buddy samples the video locally, then says which categories it recognised. |
| “Do voice recording”, “Record my voice for five seconds and play it back” | Keep Buddy open and speak when REC appears. Add “and play it back” for automatic playback. |
| “Play it back”, “Play my voice recording”, “Play my screen recording” | Play the latest matching recording. You can also tap Play in chat or open the private recording in History. |
| “Do 10 second recording”, “Do recording of 10 seconds”, “10 seconds of recording” | Open the camera for 10 seconds and save the clip on the phone. |
| “Recording kar do 8 second ki”, “पाँच सेकंड का वीडियो बनाओ” | Use the requested duration. The exact transcription “recording cut the second ka” means 10 seconds. |
| “Click photo”, “Click the photo”, “Ek photo kheech” | Take a photo. The transcription “a photo cage” works too. |
| “Today I am going to Juhu. Click a photo and remind me of all the items.” | Save the trip and photo locally, then say the recognised categories. A video request also accepts a duration. |
| “What items did I save for Juhu?”, “Remind me of the items in my last video.” | Use the most recent matching capture as evidence. This is on-demand recall. There is no location or time alarm. |
| “Find items”, “Search items” | Use the capture under review or the one just discussed. With no capture in focus, take a photo for review. |
| “Click a photo and list items”, “Record for 5 seconds and find items” | Start a fresh capture and suggest items. |
| “What did you detect?”, “Add them to my packing list”, “Skip” | Hear the suggestions, add them or leave the list unchanged. To remove a saved capture, delete it in History. |
| “Scan my packing list”, “Read this sign” | Open the list scanner or sign reader. Frame the text. The sign reader can start automatically. Use the on-screen button to retry. |
| “Mark the charger as packed”, “What have I packed?”, “What is left to pack?” | Update or check the list. |
| “Remember I put my keys on the desk”, “Find my keys”, “How do you know?” | Save a location, recall it and show the supporting entry. |

</details>

## Reproduce the tests

```bash
./gradlew :core:test :core:eval :core:demoPhrases
```

The [phrase suite](core/src/test/kotlin/com/bynapse/core/DemoPhrases.kt) writes `evals/results/demo-phrases.tsv` locally. It exercises synthetic transcripts online and offline, with fresh memory and relevant evidence. It checks command handling independently of microphone accuracy. The [phone commands](evals/commands.jsonl) also check camera mode, duration and packing review without opening a real camera.

<details>
<summary><b>Phone suites, visual fixtures, speech checks and regression reports</b></summary>

```bash
./gradlew :core:eval "-Pcases=/full/path/to/new.jsonl"
scripts/phone-evals.sh evals/phone.jsonl SERIAL
scripts/phone-evals.sh evals/edge.jsonl SERIAL
scripts/phone-evals.sh evals/rehearsal.jsonl SERIAL
scripts/phone-evals.sh evals/visual.jsonl SERIAL
scripts/phone-evals.sh evals/autosave.jsonl SERIAL
scripts/phone-evals.sh evals/stress.jsonl SERIAL
scripts/phone-evals.sh evals/guards.jsonl SERIAL
scripts/phone-evals.sh evals/ps1.jsonl SERIAL
scripts/phone-evals.sh evals/commands.jsonl SERIAL
scripts/phone-evals.sh evals/recording-items.jsonl SERIAL
scripts/phone-evals.sh evals/live.jsonl SERIAL  # optional, spends provider quota
python scripts/summarize-evals.py evals/results/phone-TIMESTAMP.json
```

Use Bash, Python 3 and synthetic values only. For the 45-case run concatenate phone, edge, visual and rehearsal JSONL in that order. For the S21 FE select the English cases. For visual tests copy COCO train2017 images 000000000387 and 000000000643 as `visual-a.jpg` and `visual-b.jpg`, plus a silent clip of both as `visual-packing.mp4`, into `/sdcard/Android/data/com.bynapse.app/files/`. Both the camera and consent flow run locally. The fixture harness supplies the frames.

[Core cases](evals/cases.jsonl) check whether an outgoing request is allowed and which values it must include or exclude. [Phone checks](app/src/debug/kotlin/com/bynapse/app/EvalActivity.kt) record routes, network validation, audio timing, failures and cost per turn. They check replies and payloads with both the application vault and independent Unicode-normalized sentinels. The runner fails on incorrect answers, missing audio, failed required services or detected leaks. Raw reports stay local. The summarizer checks trace totals and emits counts without transcripts.

For a reproducible speech check on Windows, run `powershell.exe -File scripts/make-speech-fixture.ps1`, then `scripts/phone-evals.sh build/speech-fixture/rehearsal.jsonl SERIAL` in Git Bash. This sends 15 locally synthesized clips through the phone’s offline recognizer. Only the decoded words reach the assistant. The original assertions still apply. Microphone quality, room noise and human accents require separate live testing.

For hands-free tests, generate the recordings with the PowerShell commands below and run the matching Bash commands. The trip test needs the same two photos and clip as the visual suite. The phone runs the wake detector, then the offline recognizer. The camera requests use those test files and a separate encrypted journal.

```powershell
.\scripts\make-speech-fixture.ps1 -WakeCommands -Voice Zira
.\scripts\make-speech-fixture.ps1 -ItemSpeech -Voice David
.\scripts\make-speech-fixture.ps1 -TripSpeech -Voice David
```

```bash
scripts/phone-evals.sh build/wake-commands/rehearsal.jsonl SERIAL
scripts/phone-evals.sh build/item-speech/rehearsal.jsonl SERIAL
scripts/phone-evals.sh build/trip-speech/rehearsal.jsonl SERIAL
```

Local suites block provider transport unless the case explicitly expects cloud use or a service. Speech fixtures always run offline. After a failure, [the collector](scripts/collect-regressions.py) checks the case IDs, language, input mode and turn counts. It copies the original failing synthetic cases into an ignored file under `evals/results/`. Keep the source unchanged during a run. No device replies are copied and no paid call is retried automatically.

</details>

---

<p align="center">
  <img src="logo/Icon.svg" width="46" alt="Bynapse monogram"><br>
  <b>Built by Sanskar Tiwari</b> · Solo AI Engineer · Vision Hack 2026<br>
  <sub>Track 01 · AI + Hardware · Problem 1 · One assistant, online or offline</sub><br>
  <sub><a href="https://www.loom.com/share/e39928ac6e4b4553bf335678ec1f5fb3">Loom demo</a> · <a href="https://youtu.be/UCR9wX7WliA">YouTube demo</a> · <a href="docs/Bynapse%20-%20Vision%20Hack.pptx">Pitch deck</a> · <a href="https://www.lenskart.com/b-smartglasses-by-lenskart">Lens artwork by Lenskart</a></sub>
</p>
