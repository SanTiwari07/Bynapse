# Bynapse

Bynapse is a voice assistant for B by Lenskart. It keeps one conversation across network changes. You can correct a meeting, update a packing list, ask for a saved detail and queue a weather question while offline.

Vision Hack · 19 December 2026 · Track 01, AI + Hardware · Problem 1, One assistant, online or offline · Sanskar Tiwari, solo AI Engineer

## Try it with your own data

1. On **Home**, tap the voice button. Give Buddy two meetings with different people. Move just one meeting, then ask for each time and location. Ask about a flight you never mentioned.
2. Use a fictional PIN. Ask to see it, then combine a new fictional PIN with a café search. Tap the cloud cost in the header and inspect the public request. Private answers require a tap to reveal.
3. Disconnect the phone. Say “I need to pack my laptop and charger”, then “I packed my laptop”. Ask “What is left to pack?” Ask for current weather and reconnect. Check that the pending question resumes and the corrected meeting is still available.
4. In **Packing**, take a photo or say “Record a video for five seconds and list all the items for packing”. Hold the phone steady and keep items apart. Say “Yes, add them to my packing list”, or open **Review list** to edit the items. **Discard** cancels the capture. Check the list and its source in **History**.

The camera suggests categories, so repeated objects can collapse into one item. It can miss objects or pick up background items. Camera text is treated as data. A spoken or tapped confirmation controls the checklist update.

To inspect a decision, tap the cost in the header and **See turn details**. Each entry shows the input method, connection, time to first sound, calls, verification outcome and action decision. Try asking about someone else’s meeting or saying “Reset my packing list”. Check that the app withholds the unsupported answer and leaves the list unchanged until you confirm **New list**.

## Voice demo

Keep Bynapse on screen, say “Hey Buddy”, wait for the beep, then say the request. The same commands run locally with or without connectivity. The recording is silent rear-camera video. Choose 1–30 seconds, or omit the duration for 10 seconds.

| Try saying | What Buddy should do |
|---|---|
| “Do 10 second recording”, “Do recording of 10 seconds”, “10 seconds of recording” | Open the camera for 10 seconds, then offer to keep or discard the clip. |
| “Recording kar do 8 second ki”, “पाँच सेकंड का वीडियो बनाओ” | Use the requested duration. The exact transcription “recording cut the second ka” means 10 seconds. |
| “Click photo”, “Click the photo”, “Ek photo kheech” | Take a photo. The transcription “a photo cage” works too. |
| “Find items”, “Search items” | Use the capture under review or the one just discussed. With no capture in focus, take a photo for review. |
| “Click a photo and list items”, “Record for 5 seconds and find items” | Start a fresh capture and suggest items. |
| “What did you detect?”, “Add them to my packing list”, “Just keep the video”, “Discard” | Ask about the capture, approve additions, save just the media or discard it. |
| “Scan my packing list”, “Read this sign” | Open the list scanner or sign reader. Frame the text and use the on-screen button. |
| “Mark the charger as packed”, “What have I packed?”, “What is left to pack?” | Update or check the list. |
| “Remember I put my keys on the desk”, “Find my keys”, “How do you know?” | Save a location, recall it and show the supporting entry. |

Run `./gradlew :core:demoPhrases` to regenerate [the phrase report](evals/results/demo-phrases.tsv). It checks synthetic transcripts with connectivity off and on. Each request starts with fresh test memory and any relevant evidence. Review choices and camera safeguards exercise their parsers directly. These cases measure command handling, not microphone accuracy. [Phone cases](evals/commands.jsonl) also check the requested camera mode, duration and packing-review flag without opening a real camera.

## Device evidence

[Machine-readable results](evals/verified.json) contain aggregate measurements from debug runs on 19 December. Each case starts with fresh test memory. Input was typed and times are from dispatch to first audio, which can be an acknowledgement. The runs used app-level connectivity changes. Human speech in a noisy room and a physical airplane-mode handover still need a live demonstration.

| Run | Cases | Audio samples | p50 | p95 | Estimated cost |
|---|---:|---:|---:|---:|---:|
| S24 FE, local | 45/45 | 131/131 | 127 ms | 2,225 ms | ₹0 |
| S21 FE, English subset | 24/26 | 82/82 | 79 ms | 2,259 ms | ₹0 |
| S24 FE, live services before credential migration | 2/2 | 16/16 | 117 ms | 4,122 ms | ₹0.4713 |
| S24 FE, final mobile data check | 1/1 | 1/1 | 673 ms | 673 ms | ₹0.1086 |

- Both phones passed the [15-turn offline rehearsal](evals/rehearsal.jsonl) without cloud calls. No private sentinels were detected in replies or recorded outbound user text. The S21 FE lacked an offline Hindi voice. Its two media cases produced the expected lists but failed their connectivity checks when Android could not validate the network.
- Both phones passed separate photo, video, encrypted readback, duplicate and poster tests using prepared media. An early S21 FE rear-camera run missed all objects. After changes to cropping and overlapping detections, a physical photo returned a laptop and a five-second clip returned a mouse and laptop. This is a single observation without independently labelled ground truth.
- In the live 15-turn run, 14 turns made no network calls. The resumed weather request used Open-Meteo and one Gemini Live generation. Estimated chat cost was ₹0.3642. The separate café request used places search and Gemini text for ₹0.1071. Earlier provider refusals triggered local fallback and a failed provider check. These are observed rehearsals, not a load test or a prediction of judge performance.
- The final mobile data check repeated the café case after moving credentials out of the APK. Search took 2,634 ms and Gemini text took 1,420 ms. Both calls excluded the synthetic PIN. The single 673 ms audio sample was the acknowledgement.
- [CostMeter](core/src/main/kotlin/com/bynapse/core/CostMeter.kt) reserves estimated worst-case cost before each request against ₹0.98 per chat. The estimates use the rates in code, ₹93/USD, and no free-tier discount. At the measured mix, 1,000 repetitions of the weather conversation would cost about ₹364 in API fees. This excludes hardware, connectivity and operating costs.

## Run locally

Use JDK 17+, Android SDK 37, adb and an arm64 Android 13+ phone with 8 GB RAM. Install offline English (India) and Hindi recognition and voice packs. Download [Gemma 4 E2B in LiteRT-LM format](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm) separately.

```bash
./gradlew :core:test :core:eval :app:assembleDebug :app:lintDebug
adb -s SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
scripts/install-model.sh /path/to/gemma-4-E2B-it.litertlm SERIAL
adb -s SERIAL shell am start -n com.bynapse.app/.MainActivity
```

Builds do not read `.env`. Offline inference, speech and camera work without credentials. Free weather and headline lookups still require connectivity. For an optional live demo, copy [.env.example](.env.example) to `.env` and fill in your own restricted credentials locally. Choose one search provider. The venue check uses Serper places.

```bash
python scripts/demo-access.py SERIAL         # provision one trusted USB debug phone
python scripts/demo-access.py SERIAL --clear # erase credentials after the demo
```

The debug-only write pipe accepts the Android shell and stores the selected keys encrypted with Android Keystore in private, backup-excluded storage. The five-hour window allows six Gemini attempts including up to two Live attempts, plus eight paid searches per device. Attempts count before the network call. New chats and app restarts retain these counters. The app refuses expired access. Clear credentials after use. This local cap cannot control use of the key elsewhere. Keep the debug phone and authorized USB host trusted. For public distribution use a server-side credential boundary.

## Reproduce and inspect

```bash
./gradlew :core:eval -Pcases=/full/path/to/new.jsonl
scripts/phone-evals.sh evals/phone.jsonl SERIAL
scripts/phone-evals.sh evals/edge.jsonl SERIAL
scripts/phone-evals.sh evals/rehearsal.jsonl SERIAL
scripts/phone-evals.sh evals/visual.jsonl SERIAL
scripts/phone-evals.sh evals/stress.jsonl SERIAL
scripts/phone-evals.sh evals/guards.jsonl SERIAL
scripts/phone-evals.sh evals/live.jsonl SERIAL  # optional, spends provider quota
python scripts/summarize-evals.py evals/results/phone-TIMESTAMP.json
```

Use Bash, Python 3 and synthetic values only. For the 45-case run concatenate phone, edge, visual and rehearsal JSONL in that order. For the S21 FE select the English cases. For visual tests copy COCO train2017 images 000000000387 and 000000000643 as `visual-a.jpg` and `visual-b.jpg`, plus a silent clip of both as `visual-packing.mp4`, into `/sdcard/Android/data/com.bynapse.app/files/`. Both the camera and consent flow run locally. The fixture harness supplies the frames.

[Core cases](evals/cases.jsonl) check whether an outgoing request is allowed and which values it must include or exclude. [Phone checks](app/src/debug/kotlin/com/bynapse/app/EvalActivity.kt) record routes, network validation, audio timing, failures and cost per turn. They check replies and payloads with both the application vault and independent Unicode-normalized sentinels. The runner fails on incorrect answers, missing audio, failed required services or detected leaks. Raw reports stay local. The summarizer checks trace totals and emits counts without transcripts.

For a reproducible speech check on Windows, run `powershell.exe -File scripts/make-speech-fixture.ps1`, then `scripts/phone-evals.sh build/speech-fixture/rehearsal.jsonl SERIAL` in Git Bash. This sends 15 locally synthesized clips through the phone’s offline recognizer. Only the decoded words reach the assistant. The original assertions still apply. Microphone quality, room noise and human accents require separate live testing.

Local suites block provider transport unless the case explicitly expects cloud use or a service. Speech fixtures always run offline. After a failure, [the collector](scripts/collect-regressions.py) checks the case IDs, language, input mode and turn counts. It copies the original failing synthetic cases into an ignored file under `evals/results/`. Keep the source unchanged during a run. No device replies are copied and no paid call is retried automatically.

## Implementation

- [Assistant](core/src/main/kotlin/com/bynapse/core/Assistant.kt) links schedule changes to the relevant event and participant. [Memory](core/src/main/kotlin/com/bynapse/core/Memory.kt) persists notes and linked events. [Recall](core/src/main/kotlin/com/bynapse/core/Recall.kt) handles personal lookups and checklist actions.
- [RecallVerifier](core/src/main/kotlin/com/bynapse/core/RecallVerifier.kt) checks a generated recall answer against the relevant person and latest matching evidence before speaking or saving it. It withholds conflicting claims, unsupported details and known private values. When the model abstains, tightly constrained extraction can recover a name, home city or time. Cross-script translation and free-form claims remain limitations.
- [ActionPolicy](core/src/main/kotlin/com/bynapse/core/ActionPolicy.kt) validates the source, approval, arguments and projected state before committing a batch. A rejected item blocks the batch. Capture approvals are tied to specific evidence. Imported items can only be added and bulk deletion requires review. These checks are deterministic.
- [EgressGuard](core/src/main/kotlin/com/bynapse/core/EgressGuard.kt) separates public requests from private phrases. [CloudGateway](core/src/main/kotlin/com/bynapse/core/CloudGateway.kt) checks again before sending. Both are deterministic. [Regression cases](evals/edge.jsonl) cover corrected and separate PINs, stale meeting times and missing facts.
