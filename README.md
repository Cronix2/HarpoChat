<p align="center">
    <img src="app/assets/logo.png" align="center" width="30%">
</p>

<p align="center">
    <h1 align="center">HarpoChat</h1>
</p>

<p align="center">
    <em>Discreet end‑to‑end encrypted chat disguised as a full‑featured scientific calculator</em>
</p>

<p align="center">
    <img src="https://img.shields.io/github/license/Cronix2/HarpoChat?style=for-the-badge&logo=opensourceinitiative&logoColor=white&color=0080ff" alt="License">
    <img src="https://img.shields.io/github/last-commit/Cronix2/HarpoChat?style=for-the-badge&logo=git&logoColor=white&color=0080ff" alt="Last Commit">
    <img src="https://img.shields.io/github/languages/top/Cronix2/HarpoChat?style=for-the-badge&color=0080ff" alt="Top Language">
    <img src="https://img.shields.io/github/languages/count/Cronix2/HarpoChat?style=for-the-badge&color=0080ff" alt="Languages Count">
</p>

<p align="center">
    <em>Developed with the tools below.</em>
</p>

<p align="center">
    <img src="https://img.shields.io/badge/Kotlin-0095D5.svg?style=flat&logo=Kotlin&logoColor=white" alt="Kotlin">
    <img src="https://img.shields.io/badge/Jetpack&nbsp;Compose-4285F4.svg?style=flat&logo=Jetpack-Compose&logoColor=white" alt="Jetpack Compose">
    <img src="https://img.shields.io/badge/Gradle-02303A.svg?style=flat&logo=Gradle&logoColor=white" alt="Gradle">
    <img src="https://img.shields.io/badge/Coroutines-00599C.svg?style=flat&logo=kotlin&logoColor=white" alt="Coroutines">
    <img src="https://img.shields.io/badge/Room-007ACC.svg?style=flat&logo=sqlite&logoColor=white" alt="Room">
    <img src="https://img.shields.io/badge/SQLCipher-5B4E51.svg?style=flat&logo=sqlite&logoColor=white" alt="SQLCipher">
    <img src="https://img.shields.io/badge/Olm%20%2F%20Megolm-000000.svg?style=flat" alt="Olm / Megolm">
    <img src="https://img.shields.io/badge/Rust%20core-000000.svg?style=flat&logo=rust&logoColor=white" alt="Rust core">
</p>

---

## Table of Contents

- [Overview](#overview)
- [Name Origin](#name-origin)
- [Features](#features)
- [Project Structure](#project-structure)
- [Getting Started](#getting-started)
  - [Prerequisites](#prerequisites)
  - [Download](#download)
  - [Installation](#installation)
  - [Usage](#usage)
- [Testing](#testing)
- [Project Roadmap](#project-roadmap)
- [Contributing](#contributing)
- [License](#license)

---

## Overview

**HarpoChat** is an Android application that hides an encrypted messenger behind a **fully working scientific calculator**. The app installs as *Calculator*, opens as a calculator, and only reveals the private space when the user types their secret code and **long-presses `=`**. A second, *duress* code silently and irreversibly wipes everything.

There are **no default codes**: on first launch the user chooses both codes. They are never stored — they are stretched (PBKDF2) and bound to the phone's secure hardware (Android Keystore, StrongBox when available) to derive the key that encrypts the local database (SQLCipher). Without the code **and** the physical phone, the data is unreadable.

Networking (a zero-knowledge relay mesh) is developed in the separate `HarpoChat_Serveur` repository; see [`docs/SERVER_SPEC.md`](docs/SERVER_SPEC.md). The app embeds the shared Rust core (`harpochat-core`, updated with `scripts/update-core.sh`) and, while unlocked, keeps an authenticated link to the mesh (TLS + Noise, node identity checked against embedded roots) with Poisson cover traffic and loop measurements. Contacts are added with explicit consent (QR in person or an invite sent through another messenger, with a 6-digit check code), and messages travel end-to-end encrypted through the mesh mailboxes, with a persistent outbox and delivery receipts. Each conversation runs an Olm double ratchet (vodozemac, in the shared core) for forward secrecy, wrapped in a fixed-size per-direction envelope. While locked, an optional disguised foreground service keeps receiving into a sealed drop box.

---

## Name Origin

The name **HarpoChat** pays homage to **Harpocrates**, the Greco‑Roman god of silence and secrets.  Greeks and Romans interpreted statues of the Egyptian child‑god **Horus** holding a finger to his lips as a gesture of secrecy.  This misunderstanding transformed Harpocrates into a deity representing confidentiality and discreet communication.  Naming the project after Harpocrates underscores its focus on keeping conversations hidden and private.

---

## Features

- **Credible façade** – complete scientific calculator (memory keys, trigonometry, powers, roots, factorial, scientific notation), generic calculator icon, neutral package id (`app.calc.scientific`). The only sensitive permissions, the camera and the microphone, are requested the first time you open the in-app camera or record a voice message, never at launch. Background reception, when enabled, restarts after a phone reboot and can be exempted from battery optimisation from the settings.
- **Hardware-bound encryption** – the database key (SQLCipher) is unwrapped only with `HMAC_Keystore(PBKDF2(code))`. No hash of the secret code is ever stored; every guess must go through the phone's secure hardware.
- **Fast unlock, progressive lockout** – the codes are checked in parallel and the database is opened with its raw key: about one second from the long press to the private space, with a clear vibration (through the vibrator, felt even when touch feedback is off). After 5 wrong codes the long press is ignored for 1, 5, 15 then 60 minutes (setting, on by default); the right code resets the count, the calculator keeps working.
- **Decoy code** – an optional third code opens a believable decoy space: four everyday conversations generated on the phone, contacts with real sessions to throwaway accounts, nothing sent on the network. Its key slot and its database always exist (random filler when no decoy is set), the three codes are checked in parallel in constant time, and the wipe code always works. Opening the decoy does not reset the inactivity countdown; background reception of the real messages goes on, silently. See [`docs/design/2026-12-06-code-leurre-design.md`](docs/design/2026-12-06-code-leurre-design.md).
- **Silent duress wipe** – crypto-shredding (Keystore key destroyed), database, preferences and caches deleted. Discreet confirmation: double vibration, display reset to `0`, no text.
- **Automatic lock and screen protection** – the private space closes as soon as the app leaves the screen; screenshots, recording and Recents thumbnails are blocked; the keyboard does not learn.
- **Consent-only contacts** – QR in person or an invite sent through another messenger, with a 6-digit check code. QR codes are read on the phone (ZXing, in-app camera): no Google service is involved. A new contact gets a generated name (« Loutre placide ») that you rename as you like: nobody chooses the name they appear under on your phone. Its picture is the drawing of that animal on a background colour drawn from its key: it does not change when you rename the contact, and nobody can set their own.
- **Optional read receipts** – off by default and reciprocal: you only see « read » on your messages if you send your own.
- **Wipe after inactivity** – optional (7, 30 or 90 days without opening the private space): everything is wiped silently, like the wipe code.
- **In-person verification** – a contact added remotely stays « to verify » until you meet: both phones show the same 60-digit safety code, derived from the two identity keys. Scan the other phone's QR, or compare the digits by eye, to mark the contact verified. A contact added in person is verified from the start.
- **End-to-end encryption** – an Olm double ratchet per contact (vodozemac, in the shared Rust core), inside a fixed-size envelope. Contacts paired before Olm are archived (read-only, no traffic) until they are added again or deleted; the old fixed-key cipher is gone.
- **Zero-knowledge mesh** – messages cross several volunteer nodes (Sphinx packets, Poisson cover traffic, loops), to mailboxes that keep nothing beyond 7 days. Delivery receipts, persistent outbox.
- **Pseudonymous groups** – up to 30 members, one admin. Members see how many they are, not who: unknown members appear under a generated name, contacts under the name you gave them. Mentions are rendered with each phone's own names. One shared mailbox per group with Megolm, so a message is sent once whatever the size. The admin can hand the role over to a member who knows every other member (signed transfer in the group mailbox).
- **Anonymised photos** – faces are detected on the phone (YuNet run by LiteRT, no network call) and masked by default; tap a face to keep it, paint over anything else with a finger. The mask is solid black, burnt into a new image, and the photo is re-encoded without any metadata (no GPS, no device). Photos come from the gallery picker or the in-app camera, which captures in memory: nothing is written to the gallery or to storage. They travel as encrypted 32 KB chunks in a one-off mailbox, padded to a fixed size (256 KB or 1 MB); the key goes in the end-to-end encrypted message only once every chunk is confirmed on the mesh. The recipient downloads on demand; received photos live in the encrypted database and disappear with their message.
- **Background reception** – optional disguised foreground service; messages wait in a sealed drop box until you unlock. Cover traffic keeps flowing at 0.5 packet/s each way, so a message arrives in about 2 s.
- **Ephemeral messages** – per-conversation lifetime (1 h, 24 h, 7 days); expired messages are securely deleted.
- **Transformed voice messages** – the voice is resynthesised on the phone before sending: the real pitch is thrown away and replaced by a common artificial one (the intonation is kept, attenuated), the timbre is smoothed and its vocal tract length normalised to a shared reference. The discarded information cannot be recomputed, so the original voice cannot be recovered from the message. The raw recording stays in memory, is never written to storage or replayable, and is wiped as soon as the transformation ends; you preview only the transformed version. Up to 2 minutes, AAC 24 kbit/s, same encrypted transport as photos. Words, accent and turns of phrase remain audible.
- **Anonymised videos** – up to 30 seconds, from the in-app camera (kept compressed in memory, never written) or from the gallery (read in place). A single decoding pass on the phone, frames processed on the GPU (CPU fallback): faces are detected about 10 times per second, each mask is held 0.4 s before and after so gaps between detections are filled, then burnt in as solid black shapes while re-encoding at 480p; the voice is resynthesised like voice messages. Everything is re-encoded, so no metadata survives. You preview only the anonymised version. Sent through the same encrypted transport at the 4 MiB tier, paced at 5 chunks per second, with resumable uploads.
- **WhatsApp-style conversation** – status ticks (sent, delivered, read), date separators, swipe a message left for its details or right to reply, quoted replies, text formatting (bold, italic, underline, strikethrough, highlight, quotes) and spoilers on text, photos, videos and voice messages.
- **Broadcast lists** – one message, encrypted separately for each recipient (up to 20), who receives it in their private conversation and never sees the others; media are uploaded once and only their key is sent to each.
- **Light and dark themes** – or following the phone; redesigned settings and contact sheet; layouts checked at the largest font size.
- **Media gallery** – photos and videos in a grid by month, voice messages in a list, per conversation (from the contact or group sheet) or for all conversations. Thumbnails are decoded in memory only.
- **Visible integrity** – a message whose envelope does not open, or that the encryption session refuses, is never shown: a line in the conversation reports it (at most once an hour). A private message still not delivered after a day shows « pas encore remis », after 7 days « non remis ».
- **Spying alert** – an active accessibility service can read decrypted messages despite the screenshot block: an unknown one raises an alert with its name, a declared accessibility tool a gentle notice. A touch received through another app's window raises an alert too.
- **Delete a contact** – from this phone only: conversation, media, keys and session are erased, the mailbox is no longer watched. Refused while a group depends on it (the contact administers one of your groups, or is a member of a group you administer).
- **Delete for everyone** – long-press one of your messages to remove it on every phone, without a trace (only your own messages; anything can be deleted on your phone only).
- **Screenshot report** – screenshots and recordings stay blocked, and an attempt is reported to the other side (« Bob a tenté une capture d'écran »), on Android 14+ for screenshots and Android 15+ for recordings.
- **« Silence » design** – ink black with a single mint accent, embedded fonts, vector icons only, spring-based motion. See [`docs/design/2026-11-27-silence-design.md`](docs/design/2026-11-27-silence-design.md).
- **Nothing leaves the device** – no cloud backup, no device-to-device transfer.
- **Local incident log** – errors caught in the background are kept in the encrypted database (never message content), readable and copyable in Settings; nothing is sent anywhere.
- **Tested and automated** – unit tests, on-device tests with the real core, and GitHub Actions: build, tests and lint on every PR, signed APK published on every merge into `main`, and a manual reproducible-build check that rebuilds a published version from its tag and compares it byte for byte, signature aside.

---

## Project Structure

```text
app/src/main/java/app/calc/scientific/   # neutral package name (same as the applicationId)
├── CalcApp.kt             # Application: single AppLock instance, locks on background
├── MainActivity.kt        # Single activity: setup → calculator (locked) → private space
├── calculator/            # CalcEngine (pure Kotlin), ViewModel, screen
├── security/              # Vault (key derivation), KeyBinder (Keystore), AppLock, PinPolicy
├── data/                  # Room + SQLCipher database, repository
├── setup/                 # First-launch screen (choose both codes)
├── messaging/             # Conversations, chat, add and verify contacts, PostOffice (mail routing)
├── settings/              # Change codes, background reception, security status
├── navigation/            # Private-space navigation graph
├── e2e/                   # Pairing protocol, safety code, end-to-end encryption, message format
├── net/                   # Mesh link: trust roots, TLS + Noise link, cover traffic, loops
├── media/                 # Anonymised photos (face detection, masks, editor, in-app camera); voice/: voice resynthesis, AAC, recorder; video/: two-pass transcoder, masks over time, in-memory MP4, camera, player
└── ui/                    # Theme, chat components, privacy helpers
app/src/main/java/org/corekit/          # generated bindings of the shared Rust core (scripts/update-core.sh)
docs/
├── SERVER_SPEC.md         # Client ↔ server contract (zero-knowledge mesh)
├── server/              # Integration notes from the server team
└── design/              # Design documents
```

---

## Getting Started

### Prerequisites

To build and run **HarpoChat** you will need:

- **JDK 17** – the project targets Java 17.
- **Android Studio Hedgehog** or later, or the command‑line **Gradle** wrapper.
- **Android SDK** – `compileSdk` is 36 and `minSdk` is 28 (Android 9).
- A device or emulator running **Android 9 (API 28)** or higher.

### Download

Every merge into `main` publishes new signed APKs in the [GitHub Releases](https://github.com/Cronix2/HarpoChat/releases), each with its SHA-256 checksum:

- `calculator-v1.1.N.apk`: every phone;
- `calculator-v1.1.N-arm64.apk`: recent 64-bit phones only, about half the size.

Check the one you download before installing:

```sh
sha256sum -c calculator-v1.1.N.apk.sha256
```

The app is distributed outside the Play Store: allow installation from your browser or file manager when Android asks. How releases are signed: [`docs/SIGNING.md`](docs/SIGNING.md).

### Installation

Clone the repository and build the app:

```sh
git clone https://github.com/Cronix2/HarpoChat.git
cd HarpoChat
./gradlew assembleDebug
```

The debug APK will be generated in `app/build/outputs/apk/debug/`.

### Usage

1. **First launch.** Choose a secret code and a wipe code (6–12 digits, different, not trivial). This screen never appears again.
2. **Everyday use.** The app looks and works like a calculator.
3. **Open the private space.** Type the secret code, then **long-press `=`**.
4. **Lock.** Leave the app, press back on the conversation list, or tap the lock icon: you are back on the calculator.
5. **Emergency.** Type the wipe code, then long-press `=`: everything is destroyed, a double vibration confirms it.

*Debug builds only:* Settings › *Démonstration* creates sample conversations, and `adb shell setprop debug.calc.capture 1` allows screenshots for documentation.

---

## Testing

```sh
./gradlew :app:testDebugUnitTest        # calculator, vault, pairing, envelopes, groups, mentions
./gradlew :app:lintDebug
./gradlew :app:connectedDebugAndroidTest  # on a device: Olm and Megolm with the real core
```

---

## Project Roadmap

Done: calculator façade and codes, consent-only contacts, Olm encryption, multi-hop mesh, background reception, pseudonymous groups (membership, Megolm messages, contact recognition, mentions), anonymised photos (face detection, masks, in-app camera, encrypted chunked transfer, to contacts and groups), transformed voice messages, anonymised videos, in-person contact verification, local QR scanning, read receipts, wipe after inactivity, admin transfer, header-only upload checks, delete for everyone, screenshot report, quoted replies, text formatting and spoilers, light theme, GPU video processing, broadcast lists.

Next:

- **Encryption in the core** – the remaining Kotlin cryptography moves to the shared Rust core (corekit v0.6.0).

---

## Contributing

Contributions are welcome!  To contribute:

1. **Fork** the repository on GitHub.
2. **Clone** your fork:

   ```sh
   git clone https://github.com/<your-username>/HarpoChat.git
   cd HarpoChat
   ```
3. **Create a new branch** for your feature or fix:

   ```sh
   git checkout -b your-feature-name
   ```
4. **Make your changes** and commit them with clear messages:

   ```sh
   git commit -m "Add awesome feature"
   ```
5. **Push** the branch to your fork:

   ```sh
   git push origin your-feature-name
   ```
6. **Open a Pull Request** describing your changes and why they should be merged.

Please follow the existing code style and include tests where relevant.  For major changes, open an issue first to discuss your proposal.

---

## License

This project is licensed under the **MIT License**.  See the [LICENSE](./LICENSE) file for details.

Third-party material:

- **Contact pictures**: animal drawings from [game-icons.net](https://game-icons.net) by Lorc, Delapouite, Caro Asercion, Skoll, DarkZaitzev and Cathelineau, under [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/). The paths are used unchanged (`app/src/main/assets/animals.txt`).
- **QR codes**: ZXing (Apache 2.0). **Encryption**: vodozemac (Apache 2.0) through `corekit`, SQLCipher (BSD).

---

**Thank you for exploring HarpoChat!**  If this project sparks ideas for privacy‑focused communication or hidden apps, please consider starring the repository and sharing your feedback.
