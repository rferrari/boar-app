# BOAR offline over USB

Set up BOAR on a phone that never connects to the internet, not even for setup. Your computer downloads the models and
knowledge packs you pick, checks each one, and sends them to the phone over a USB cable. BOAR moves them in, checks each
one again, and opens straight on the chat: no setup downloads, no account.

Use it when you don't want the phone online at all, or to add a big pack (Wikipedia 2M is 13 GB) faster than the phone
would download it. You can run it again later to add a model or a pack.

## Install

On the computer (it needs internet for the downloads; the phone never does):

1. **Node 22 or newer** (`node --version`). Fedora: `sudo dnf install nodejs`. Debian/Ubuntu: `sudo apt install nodejs`
   (or from [nodejs.org](https://nodejs.org)). macOS: `brew install node`.
2. **adb**, Android's platform tools. Fedora: `sudo dnf install android-tools`. Debian/Ubuntu: `sudo apt install adb`.
   macOS: `brew install android-platform-tools`. Check with `adb version`.
3. **BOAR's source code:**
   ```bash
   git clone --recursive https://github.com/rferrari/boar-app.git
   cd boar-app
   ```
4. **Only to build BOAR yourself** (instead of installing the release APK): JDK 17 and the Android SDK with NDK
   `27.1.12297006` and CMake `3.22.1`, as [AGENTS.md](../AGENTS.md) lists under "Prerequisites".

You also need the phone, a USB cable that carries data, and room on the phone for what you pick (the summary says how
much).

## Run it

From the repository root:

```bash
make start
```

Pick **1. Set up a phone offline over USB**. (`make usb-setup` goes straight there.) It walks you through:

1. **The phone.** Plug it in. If it isn't found, the script says how to turn on USB debugging:
   Settings → About phone → tap Build number 7 times, then Settings → System → Developer options → USB debugging.
   When the phone asks "Allow USB debugging?", tap Allow.
2. **BOAR on the phone.** Use the BOAR already installed, install an APK file you have, or **build BOAR from this
   source and install it**. If a BOAR is already on the phone, the one you build installs beside it as **BOAR Custom**,
   so nothing is replaced or deleted.
3. **Language:** English or Portuguese.
4. **Answer models.** The catalog's models, with the one suggested for your phone's memory, and optionally your own:
   a `.gguf` file on the computer, or a Hugging Face link (to a repository, or to one `.gguf` file). Your own model is
   checked before anything is sent: it must be a text model that BOAR's llama.cpp can run.
5. **Knowledge packs.** Wikipedia in the sizes for your language, and topic packs (farming, survival, law, Vida
   prática…). The search model is always included: the packs need it.
6. **Summary.** What will be sent, the total, and whether it fits on the phone. Nothing happens until you say yes.
7. **Download and check** on the computer. Downloads resume if they stop; each file's SHA-256 is checked.
8. **Send to the phone** over USB.
9. **BOAR takes them in.** BOAR opens on the phone, moves the files in and checks them again. Keep the phone unlocked
   and plugged in. When the computer says **Done**, turn on airplane mode: BOAR won't ask for the internet.

## Without questions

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

- USB debugging must be on while you send. You can turn it off afterwards.
- A model of your own is listed like one added from Hugging Face: not vetted by BOAR.
- Packs come from BOAR's catalog only (they must match its search model).
