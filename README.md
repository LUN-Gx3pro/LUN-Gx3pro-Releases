# X3Pro

**Android Auto for cars whose screen only speaks CarbitLink / EasyConnection
or QDLink — wirelessly, or over a cable.**

X3Pro runs on your phone. It starts a local Android Auto session and sends
it to the car's factory head unit, which never speaks Android Auto itself —
only its own phone-mirroring protocol. Touches on the car screen go back to
Android Auto. No dongle, no extra hardware.

## What it does

- **Android Auto on the car screen** — the phone becomes the head unit: real
  TLS handshake, service discovery, channel negotiation, and a live H.264
  video session (Maps, Spotify, messages, the lot), sent to the car.
- **Wireless or cable** — connect over **Wi-Fi Direct** (pick your car once,
  then it reconnects on its own) or plug in a USB cable. Plugging in while
  connected wirelessly switches over without restarting Android Auto.
- **Phone-screen mirroring** — mirror the phone's own screen to the car, with
  touch replayed back, for anything that isn't an Android Auto app.
- **Car home screen** — a clean dashboard shown on the car when nothing else
  is: clock, date, weather, phone battery, now-playing, and a live GPS
  **speedometer**, with tiles for Android Auto, phone mirroring, and more.
- **Built-in media** — a YouTube screen (with an on-screen keyboard and
  phone-side sign-in), internet **radio**, a **Quran** player and **prayer
  times**, all on the car without the phone screen on.

Audio reaches the car over its Bluetooth, the same path Android Auto uses.

## Will it work in my car?

X3Pro targets head units that use **CarbitLink**, **EasyConnection** or
**QDLink** (often shown on the car as a "phone link" app). That covers many
units from Geely, Chery, Jetour, BAIC, JAC, GAC, Proton and similar. It is
not possible to guarantee a specific car without testing — if you try it,
open an issue with the car model/year, the phone-link app's name, whether you
used cable or wireless, and the result.

**You need:** an Android 10+ phone with Android Auto, a compatible head unit,
and either a USB data cable or Wi-Fi turned on.

## Setup

The app walks you through this the first time:

1. Grant notifications, location and microphone permissions.
2. Turn on Android Auto developer mode: open Android Auto's settings and tap
   **Version** ten times.
3. In the app, tap **Start head unit server**.
4. Connect:
   - **Wireless:** tap **Connect wirelessly**, pick your car, and keep the car
     screen on its phone-link page.
   - **Cable:** plug the phone into the car and choose X3Pro (and *Always*).

Every drive after that: plug in, or open X3Pro and it finds your car.

## Ground rules

No protocol detail — CarbitLink's or QDLink's wire format, or Android Auto's —
is ever guessed. Every claim traces to a decompiled-source reference, a cited
open-source implementation (`opencardev/aasdk`, `opencardev/openauto`), or a
live capture. Anything unconfirmed is marked `UNKNOWN` rather than filled in
with a plausible guess. This is personal interoperability work on hardware the
owner already owns.

## Project layout

- `app/` — the Android app: wireless/USB transport, the Android Auto receiver
  (`app/src/main/kotlin/app/aadrive/aa/`), the CarbitLink capture/video
  pipeline, the Compose phone UI, the car screens, media, settings, diagnostics.
- `protocol/` — isolated module for the reverse-engineered CarbitLink wire
  protocol.
- `claude/` — working notes: ground rules, roadmap, handoff, AA findings.

## Building

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

The debug APK installs as its own app (`app.aadrive`), alongside any other
build.

## Credits & license

X3Pro is a fork of [**CarAALink**](https://github.com/JObersi10/CarAALink),
and builds on its Android Auto receiver and CarbitLink work.

Licensed under **GPL-3.0** — see [LICENSE](LICENSE). As a derived work, this
project stays GPL-3.0.


## Security, Privacy & Legal Notice (LUN-Gx3pro)

- **Independent Third-Party Project:** `LUN-Gx3pro` is a free, independent fork/extension built upon [`osnmoh007/X3Pro`](https://github.com/osnmoh007/X3Pro) (`GPL-3.0`), and is **not** affiliated with Geely, Livan, or Google.
- **Official Releases Only:** Download signed APKs exclusively from [`LUN-Gx3pro/LUN-Gx3pro-Releases`](https://github.com/LUN-Gx3pro/LUN-Gx3pro-Releases/releases/latest).
- **Privacy & Read-Only OBD-II:** Zero data collection, no ads or tracking, and Read-Only OBD-II/BCM diagnostics. See [`PRIVACY_POLICY.md`](PRIVACY_POLICY.md).
- **Tamper Protection:** `SignatureVerifier` checks the APK signing certificate `SHA-256` at launch.
