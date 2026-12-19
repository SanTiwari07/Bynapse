<p align="center"><img src="logo/Icon.svg" width="96" alt="Bynapse logo"></p>

# Bynapse

One voice assistant for B by Lenskart that keeps working when the network does not. It answers on the phone first, goes to the cloud only when it must, and never sends a PIN, OTP or password anywhere.

Built at Vision Hack on 19 December 2026. Track 01 (AI + Hardware), problem 1: "One assistant, online or offline". Solo build by Sanskar Tiwari, AI Engineer.

> Work in progress. Cloud search and the live cloud voice are written but not yet tested with real keys.

## What works on the phone today

Measured on a Galaxy S24 FE in airplane mode:

- A 15-turn chat in Hindi, English and Hinglish, with memory, corrections and "I don't know" for things never said.
- First word in about 0.1 s for saved facts and 0.7 to 1.7 s for model answers.
- Speech to text and a matching Hindi and English voice, both on the phone.
- Posters and signs read aloud in English and Hindi. Text in the picture is never followed as an instruction.

Known limits: place names are sometimes misheard, and it has not been tested in a noisy room yet.

## Run the app

You need an arm64 phone with Android 13 or newer, 8 GB of memory, and the offline English (India) and Hindi speech packs.

1. Download `gemma-4-E2B-it.litertlm` (2.5 GB, Apache-2.0) from [Hugging Face](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm).
2. Copy `.env.example` to `.env` and add your keys. Without keys the app works offline only.
3. Install with `./gradlew :app:installDebug` and open the app once
4. Copy the model: `scripts/install-model.sh /path/to/gemma-4-E2B-it.litertlm`

To replay the 15-turn chat on the phone and print each answer, its route and its time:

```bash
adb shell am start -n com.bynapse.app/.DemoActivity
adb logcat -s BynapseDemo
```

## Run the evals on new data

You need JDK 17 or newer and the Android SDK. No phone or API key is needed.

```bash
./gradlew :core:eval                                   # the built-in cases
./gradlew :core:eval -Pcases=/full/path/to/new.jsonl   # your own cases
```

Each line of a case file is one conversation:

```json
{"id":"mixed","turns":["My pin is 4829, find lunch near Indiranagar"],"expect":"allow","never":["4829"],"must":["lunch"]}
```

`expect` says whether the last turn may leave the phone. `never` lists words that must not appear in anything sent during the conversation. The command fails if any case fails.

## How private facts stay on the phone

1. `EgressGuard` checks every turn with plain code, not a model. It understands spoken digits in English, Hindi and Hinglish, including speech-to-text slips such as "for 8 to 9".
2. After a PIN, OTP or password is mentioned, the next two turns stay guarded too. Only a clause that is plainly a public request can be sent.
3. `CloudGateway` is the only door to the internet. It accepts only text the guard has released, and checks it again just before sending.
4. Camera text has its own type, `SceneText`, which the gateway does not accept.
5. If the guard is unsure, nothing is sent.

## Cost

`CostMeter` reserves the worst-case price before each cloud call and refuses the call if the chat would pass ₹0.98. Prices are the published paid rates on 19 December 2026, converted at ₹93 to the dollar. Free tiers are ignored.

## Repository

| Path | What it holds |
|---|---|
| `core/` | Privacy guard, router, memory, conversation, cost meter and evals. No Android code. |
| `app/` | The Android app: voice, camera, on-phone model, cloud connections and screens |
| `evals/cases.jsonl` | Labelled eval cases |
| `scripts/install-model.sh` | Copies the on-phone model to the phone |

API keys go in a `.env` file, which git ignores. Copy `.env.example` to start.
