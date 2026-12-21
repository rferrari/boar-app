<p align="center">
  <img src="./docs/readme/banner.webp" width="100%" alt="BOAR, a boar in a ranger hat reading his phone by a mountain lake at night" />
</p>

<p align="center">
  <img src="./docs/readme/app-icon.webp" width="96" alt="BOAR's app icon" />
  &nbsp;&nbsp;
  <img src="./assets/boar.png" width="96" alt="The original BOAR mascot" />
  <br />
  <sub>The app icon, and the original mascot (kept for reference while the new avatar replaces it).</sub>
</p>

<h1 align="center">BOAR</h1>

<p align="center">
  <b>AI that works when the internet doesn't.</b><br />
  An open-source research assistant that runs on your phone and shows where every answer came from.
</p>

<p align="center">
  <a href="https://github.com/rferrari/boar-app/releases"><img alt="Latest release" src="https://img.shields.io/github/v/release/rferrari/boar-app?include_prereleases&color=FF7A3D" /></a>
  <img alt="Android" src="https://img.shields.io/badge/platform-Android-FFB547" />
  <a href="https://github.com/sopa-agency/boar-ios-app"><img alt="iOS and macOS: boar-ios-app" src="https://img.shields.io/badge/iOS%20%26%20macOS-boar--ios--app-FFB547" /></a>
  <img alt="Works offline" src="https://img.shields.io/badge/works-offline-17110D" />
  <a href="./LICENSE"><img alt="License" src="https://img.shields.io/github/license/rferrari/boar-app" /></a>
</p>

## What it is

Ask anything, anywhere: on a plane, deep in the backcountry, in a blackout. BOAR puts a
language model and a whole library on your phone, answers in airplane mode, and shows you the
exact passage behind every answer.

- **Private by design.** No account, no server, no Google Play Services. Your questions never
  leave the phone.
- **Answers you can check.** Every answer cites its sources, from Wikipedia and knowledge packs
  to your own documents. Tap a citation to read the passage.
- **Your library, your pick.** Wikipedia in English or Portuguese, in sizes from 50,000 key
  articles (344 to 405 MB) to about 2 million (13.1 GB, English), plus topic packs from history
  and law to cooking and survival.
- **Your own files, too.** Add your PDFs, notes and documents, and ask about them. BOAR reads
  them on the phone and uploads nothing.
- **Open source.** Native Kotlin on [llama.cpp](https://github.com/ggml-org/llama.cpp), MIT
  licensed. What we believe: [MANIFESTO.md](MANIFESTO.md).

## Get BOAR

1. Download the APK from the [releases page](https://github.com/rferrari/boar-app/releases)
   (any 64-bit ARM phone, Android 8 or newer) and check it against `SHA256SUMS`.
2. Open BOAR. Setup picks the right model for your phone and downloads it with your library,
   once.
3. That's it. From then on BOAR works with no connection at all.

**A phone that never goes online, not even for setup?** A computer can download the models and packs, check them,
and send them over USB: `make start` → "Set up a phone offline over USB" ([docs/USB_SETUP.md](docs/USB_SETUP.md)).

**Coming from BOAR 2.1 or older?** 2.2 is a new app (`team.sopa.boar`). It installs beside the
old BOAR and starts fresh: it doesn't take over the old one's models or chats, so run setup
again. Uninstall the old BOAR when you no longer need it, which deletes its models and chats.

What setup downloads, setting up a phone offline and building your own: [docs/USING.md](docs/USING.md).

## Which branch?

| You want to… | Branch | What's there |
|---|---|---|
| Build or change the Android app | **`main`** | The native app (Kotlin, llama.cpp). Releases are built from it. |
| Send a pull request | a branch off `main` | `feat/…`, `fix/…`, `docs/…`, then a pull request into `main` |
| Write a Boar Plugin | a branch off `main` | One plugin folder, then a pull request into `main`: [docs/PLUGINS.md](docs/PLUGINS.md) |
| Use BOAR on iPhone or Mac | [sopa-agency/boar-ios-app](https://github.com/sopa-agency/boar-ios-app) | Its own repository: SwiftUI and llama.cpp, kept in step with the Android work |
| Set up a phone that never goes online | **`main`** | `make start` → "Set up a phone offline over USB": [docs/USB_SETUP.md](docs/USB_SETUP.md) |
| Build the offline APK | `feat/offline-bundle` | The offline APK's packaging (`scripts/build-offline-apk.sh`): models and the Essential pack inside the APK. Rebased on `main` on 21 Dec 2026; the last published offline APK is 2.0.0-rc2 |
| Find BOAR 1.x | `expo` | The Expo / React Native app (tag `expo-final`), including the routing and facts work of PR #85. Parked. Its iPhone UI is the tag `archive/ios`. |
| Try other inference engines | `experimental-engines`, `experimental-laya` | Parked experiments, with their measurements |

`main` holds the current code and the releases. Branch from `main`, and open your pull request
against it.

## Build from source

The app lives in [`android-native/`](android-native). You need the Android SDK with
NDK 27.1.12297006 and CMake 3.22.1, and JDK 17.

```bash
git clone --recursive https://github.com/rferrari/boar-app.git
cd boar-app/android-native
./gradlew assembleRelease -Pboar.experimentalFeatures=true
# -> app/build/outputs/apk/release/boar-<version>.apk
```

Without the release key the APK is debug-signed. That is fine for your own phone.

Exact commands, build flags, signing and tests: [AGENTS.md](AGENTS.md).

Or run `make start` at the repo root: a numbered menu to build the APKs, install on a USB phone or the emulator,
set up a phone offline over USB, read BOAR's log, run a benchmark and run the checks. `make help` lists the same actions as plain targets.

## Boar Plugins

Plugins are tools that give BOAR new skills. Each one is a switch in the Plugins menu.

On from the start:

- **Calculator.** Exact sums and unit conversions, with the formula. No model needed.
- **Distance.** How far it is to walk, cycle or drive between two places.
- **Cohazard.** A carbon monoxide safety card when you plan to run a generator, grill or stove
  indoors.
- **Cards.** Turns an answer into a card with a checklist you can tick.
- **Designer.** Draws a picture from an answer, on the phone.
- **Press.** Turns an answer into a PDF to share or print.
- **Vitals.** What your phone feels while BOAR works: temperature, memory, each core's speed.

Off until you turn them on:

- **Facts.** One more source for the model on a country, city, mountain or landmark, a line from a Wikidata table: population,
  capital, driving side, calling codes, mains power, emergency numbers.
- **Nomad.** A compass from the phone's own sensors.
- **Lunar.** Today's moon phase and the month ahead, from the date alone.
- **Guard.** Checks a finished answer against its own numbers and fixes a contradiction.

Want to write one? [docs/PLUGINS.md](docs/PLUGINS.md).

## Docs

| | |
|---|---|
| [docs/USING.md](docs/USING.md) | Using BOAR: answer styles, Deep Research, sources, plugins, PIN |
| [AGENTS.md](AGENTS.md) | Build, install, test and evaluate from the command line |
| [docs/USB_SETUP.md](docs/USB_SETUP.md) | Set up BOAR on a phone that never goes online: models and packs sent from a computer over USB |
| [docs/PLUGINS.md](docs/PLUGINS.md) | Boar Plugins: what they do and how to write one |
| [docs/MODELS.md](docs/MODELS.md) | Models, datasets and indexes |
| [docs/KNOWLEDGE_PACKS.md](docs/KNOWLEDGE_PACKS.md) | How knowledge packs are built and searched |
| [docs/EVAL_QUERIES.md](docs/EVAL_QUERIES.md) | The evaluation questions |
| [docs/DESKTOP_RUNNER.md](docs/DESKTOP_RUNNER.md) | Answering a question set with the app's answer path on a Linux computer (CPU or GPU) |
| [boarapp.com/docs/results](https://boarapp.com/docs/results/) · [docs/evidence](docs/evidence/README.md) | Benchmark results measured on phones, and the raw runs of the 2.x app |
| [PRIVACY.md](PRIVACY.md) · [TERMS.md](TERMS.md) | Privacy policy and terms |

Built for the [poidh bounty #31](https://poidh.xyz/mainnet/bounty/31), "Build the Best Offline
AI Research App for Android".

## License

MIT, see [LICENSE](LICENSE). Third-party code and models keep their own licenses, listed in
[android-native/NOTICE](android-native/NOTICE).
