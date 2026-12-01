# BotDex — the mobile Hermes pet

A pet that lives on your phone. Press and hold it, talk, let go — it answers out loud.
It is the face of **BotDex**: one bot per project, one pet per bot, one folder per bot.

It is not a chatbot in a box. It is the same Hermes that runs on the hub, wearing a sprite: one
small floating character, always on screen, over every app, that you poke to talk to.

    hold the pet  -> mic opens (16 kHz PCM16), the pet waves
    let go        -> audio to va-hub -> whisper.cpp -> hermes -> piper
    answer        -> speech bubble over the pet, spoken through the speaker, pet hops

No model, no key and no cloud on the phone. The APK is ~1.5 MB and most of that is sprite frames.

## Requirements

- **Any Android 8.0+ phone** (minSdk 26, targetSdk 34). Runs unchanged on stock Android and on
  **GrapheneOS**; the only differences are permission granularity, listed under *Known limits*.
- **Your own hub** — a machine that can run `whisper.cpp`, `piper` and the `hermes` CLI. The phone
  holds no model and no credentials; it just streams audio to that machine.
- No account, no sign-in, no telemetry. The hub address is the only thing you configure.

## Why a pet

The system assistant slot on GrapheneOS is reachable by swiping up from a bottom corner (gesture
nav) or holding Home (3-button nav). Holding the power button opens the power menu, and this build
does not offer the Assistant option there; a double-press of power is hard-wired to the camera.
Rather than fight the buttons, the pet floats above everything — there is nothing to summon,
because it is already there, and holding it *is* the push-to-talk.

Summoning through the assistant role still works, and now brings the pet up **and** starts
listening, so the corner swipe behaves like Gemini.

## Repo layout

    app/                          the Android app (Java, no Gradle)
      AndroidManifest.xml         package ai.nousresearch.hermes.va
      java/.../PetService.java    the floating pet: overlay, push-to-talk, playback
      java/.../PetFrames.java     sprite row loader
      java/.../VaService.java     VoiceInteractionService (holds the assistant role)
      java/.../VaSession.java     summon -> pet up + listening
      java/.../AssistActivity.java  keyboard chat test bench
      java/.../MainActivity.java  setup: hub URL, permissions, pet on/off
      res/                        icons (Hermes mark + VA badge), voice-interaction xml
      assets/pet/                 36 sprite frames (192x208, 6 per row)
    va_hub.py                     the edge of the brain: /turn (audio), /chat (text [+ screen])
    deploy/va-hub.service         systemd user unit, port 8788 on loopback by default
    setup-toolchain.sh            JDK 17, Android cmdline-tools, whisper.cpp, piper
    build-app.sh                  aapt2 -> javac -> d8 -> zipalign -> apksigner
    make-icons.sh                 launcher icon: Hermes mark with a VA badge
    make-pet-frames.sh            slices a pet spritesheet into app/assets/pet

## Build

    bash setup-toolchain.sh          # one time, ~2.5 GB, all under this directory
    bash make-pet-frames.sh          # needs a pet spritesheet
    bash build-app.sh                # -> HermesVA.apk

`build-app.sh` drives the Android build-tools directly: no Gradle, no AGP, no dependency
downloads. Signing uses `va.keystore` (generated on first build), so the app has its own identity
and never collides with the beta Hermes app or its session.

## Install

    adb install -r -g HermesVA.apk
    adb shell appops set ai.nousresearch.hermes.va SYSTEM_ALERT_WINDOW allow

then open **Hermes VA**, type your hub address (`http://<your-hub>:8788`), **save**, and press
*Bring the pet out*. First run asks for the microphone; the floating window is the appops line
above, or "display over other apps" in Settings. Without a hub address the pet answers
"set your hub address in the app first" instead of failing silently.

Optional, to be the system assistant:

    adb shell cmd role add-role-holder --user 0 android.app.role.ASSISTANT ai.nousresearch.hermes.va
    adb shell cmd role add-role-holder --user 10 android.app.role.ASSISTANT ai.nousresearch.hermes.va
    adb shell settings put secure assist_screenshot_enabled 1
    adb shell settings put secure assist_structure_enabled 1
    adb shell settings put secure assist_long_press_home_enabled 1

## Hub

The hub needs three things on `PATH`: `hermes` (the CLI), `whisper.cpp` and `piper`, plus an
ONNX voice for piper. `setup-toolchain.sh` fetches the last two under this directory.

    bash setup-toolchain.sh
    systemctl --user enable --now va-hub.service
    curl -s localhost:8788/health      # {"ok":true,"whisper":true,"model":true,"piper":true,...}

    POST /turn  {"audio_b64": "<wav>", "mime": "audio/wav"}
             -> {"transcript", "reply", "audio_b64", "ms"}
    POST /chat  {"text": "...", "image_b64": "<png>", "speak": false}
             -> {"reply", "audio_b64", "saw_screen", "ms"}

`/chat` saves the screenshot under `shots/` and tells the agent to look at it with its vision tool,
so "what am I looking at?" works from the keyboard bench and from a summoned session.

## Pet behaviour

- hold (180 ms) → listening; release → send. A short tap replays the last exchange.
- drag past a small slop before the hold registers → the pet moves instead; position is remembered.
- one turn at a time: holding while it thinks answers "still thinking — one sec".
- bubbles clear themselves; a watchdog turns a silent hub into "no answer yet".
- sprite rows: idle, waving (listening), waiting (thinking), jumping (answer), running (speaking),
  failed (error).

## BotDex — one bot per topic

`botdex.py` turns the hub from one assistant into a dex of bots. Talk to the orchestrator and it
splits the ramble into topics; each topic becomes a bot with its own pet, folder, history and
skills under `~/BotDex/<project>/<bot>/`, working in parallel with every other bot.

    GET  /bots                                     the dex
    POST /orchestrate {"text": "<ramble>"}         split + route, returns created/continued/tasks
    POST /turn   {"bot": "<slug>", "audio_b64": …} that bot answers out loud
    POST /chat   {"bot": "<slug>", "text": …}      that bot answers as text

Each bot's turn runs `hermes -z` **inside its own folder**, with its `instructions.md`, its
`context.md`, its grown skills and only its own history — so seven topics never bleed into each
other. Topics that already exist are continued, never duplicated (slug match first, then a
token-overlap match on meaning). The design note lives in the vault at `topics/botdex/botdex.md`.

## Known limits

- A turn is ~8-10 s: whisper ~0.2 s, `hermes -z` ~6-8 s, piper ~0.2 s.
- `hermes -z` is stateless; continuity is a short replayed history the hub keeps.
- The pet needs the floating-window permission; without it the service runs but nothing shows.
- Sprite art comes from a desktop pet spritesheet; the frames here are derived from one. Swap pets
  by pointing `make-pet-frames.sh` at another sheet.
- Permission behaviour differs by OS: GrapheneOS grants the overlay through the assistant role
  (`GRANTED_BY_ROLE`), stock Android 12 needs the appops line. `POST_NOTIFICATIONS` and
  `ACCESS_LOCAL_NETWORK` exist only on newer Androids; `permcheck.sh` prints the matrix per device.
