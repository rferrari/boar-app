# BOAR offline over USB

Set up BOAR on a phone that never connects to the internet, not even for setup. Your computer downloads the models and
knowledge packs you pick, checks each one, and sends them to the phone over a USB cable. BOAR moves them in, checks each
one again, and opens straight on the chat: no setup downloads, no account.

Use it when you don't want the phone online at all, or to add a big pack (Wikipedia 2M is 13 GB) faster than the phone
would download it. You can run it again later to add a model or a pack.

## Install

The computer needs internet for the downloads; the phone never does. You need Node 22 or newer, adb (Android's
platform tools), git, and BOAR's source code. You also need the phone, a USB cable that carries data, and room on the
phone for what you pick (the summary says how much).

USB debugging must be on while you send. You can turn it off afterwards.
To install BOAR from the computer, the phone must also allow installs over USB. On Xiaomi, Redmi and POCO phones turn on
Developer options → **Install via USB** (it may ask for a Mi account), and watch the phone during the install: it asks
"Install via USB?" for a few seconds.

### Linux

```bash
# Fedora
sudo dnf install nodejs android-tools git make
# Debian / Ubuntu
sudo apt install nodejs adb git make

node --version    # v22 or newer
adb version
git clone --recursive https://github.com/rferrari/boar-app.git
cd boar-app
```

### macOS

```bash
brew install node android-platform-tools git
node --version    # v22 or newer
adb version
git clone --recursive https://github.com/rferrari/boar-app.git
cd boar-app
```

### Windows

In PowerShell. Windows has no `make`, so you run the script with `node` (see "Run it"), and building BOAR from source
isn't supported there: install the release APK instead.

```bash
winget install OpenJS.NodeJS.LTS Google.PlatformTools Git.Git
node --version    # v22 or newer
adb version
git clone https://github.com/rferrari/boar-app.git
cd boar-app
```

### Only to build BOAR yourself

Instead of installing the release APK (Linux and macOS): JDK 17 and the Android SDK with NDK `27.1.12297006` and CMake
`3.22.1`, as [AGENTS.md](../AGENTS.md) lists under "Prerequisites".

## Run it

From the repository root:

```bash
make start          # Linux and macOS, then pick "Set up a phone offline over USB"
make usb-setup      # or straight there
node scripts/usb-setup.mjs   # Windows (or anywhere without make)
```

It walks you through:

- **The phone.** Plug it in. If it isn't found, the script says how to turn on USB debugging:
   Settings → About phone → tap Build number 7 times, then Settings → System → Developer options → USB debugging.
   When the phone asks "Allow USB debugging?", tap Allow.
- **BOAR on the phone.** Use the BOAR already installed, install an APK file you have, or **build BOAR from this
   source and install it**. If a BOAR is already on the phone, the one you build installs beside it as a second **BOAR** (`team.sopa.boar.custom`),
   so nothing is replaced or deleted.
- **Language:** English or Portuguese.
- **Answer models.** The catalog's models, with the one suggested for your phone's memory, and optionally your own:
   a `.gguf` file on the computer, or a Hugging Face link (to a repository, or to one `.gguf` file). Your own model is
   checked before anything is sent: it must be a text model that BOAR's llama.cpp can run.
- **Knowledge packs.** Wikipedia in the sizes for your language, and topic packs (farming, survival, law, Vida
   prática…). `all` takes the biggest Wikipedia size (it holds every article of the smaller ones) and every topic
   pack: 13.8 GB in English, 4.6 GB in Portuguese. The search model is always included: the packs need it.
- **Summary.** What will be sent, the total, and whether it fits on the phone. Nothing happens until you say yes.
- **Download and check** on the computer. Downloads resume if they stop; each file's SHA-256 is checked.
- **At the end** it asks whether to delete the downloads on the computer (no by default): kept in
  `build/usb-setup/downloads/`, they set up another phone without downloading again.
- **Send to the phone** over USB.
- **BOAR takes them in.** BOAR opens on the phone, moves the files in and checks them again. Keep the phone unlocked
   and plugged in. When the computer says **Done**, turn on airplane mode: BOAR won't ask for the internet.

## In one command (for scripts)

```bash
node scripts/usb-setup.mjs --list          # what the catalog offers
node scripts/usb-setup.mjs --yes --language en --model qwen3-1.7b-q4km \
    --pack wiki-vital5-en-5500c-r2 --pack mixed-survival-en-topic-r2 \
    [--model-file ~/models/my-model.gguf] [--hf https://huggingface.co/<owner>/<repo>/resolve/main/<file>.gguf] \
    [--package team.sopa.boar.custom] [--serial <adb serial>]
```

`--yes` needs BOAR already installed; it uses the first BOAR it finds unless `--package` says which.

## How it works

- The computer pushes the files to `Android/data/<app>/files/usb-import/` on the phone, the one folder adb can write for
  an app without root, and `import.json` last (the language, the model to start on, and any model of your own).
- At every start BOAR looks in that folder (`UsbImporter`). Each file is matched by name to the catalog or to
  `import.json`; anything else is refused. Each one is copied into BOAR's private storage, its SHA-256 checked while it's
  copied, and the pushed copy deleted. A file that doesn't match is deleted and reported.
- On a fresh install BOAR then indexes its built-in articles and its guide, as setup would, and opens on the chat.
- Progress goes to `usb-import/status.json`, which the computer reads to tell you where it is.

## Limits

- It needs a BOAR built after 2.3.0: the 2.3.0 release can't take files over USB. Pick "build BOAR from this source"
  until a release has it; the script says so when the BOAR on the phone is too old.
- A model of your own is listed like one added from Hugging Face: not vetted by BOAR.
- Packs come from BOAR's catalog only (they must match its search model).
