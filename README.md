# Khandaq Messenger

Open-source, decentralized messenger built on the Tox protocol: no accounts, no phone numbers and no message servers. Khandaq builds its iOS, Android and desktop clients on open-source Tox clients and adds group chats, replies, edits, reactions, voice messages and a privacy-preserving push wake relay — without replacing the public Tox network.

**Repository:** https://github.com/ummalife/khandaq  
**Website:** https://khandaq.org  
**Downloads:** [Latest release](https://github.com/ummalife/khandaq/releases/latest)

---

## What is in this repository

| Path | Description |
|------|-------------|
| [`khandaq-desktop/`](khandaq-desktop/) | Desktop client (Qt/C++), forked from qTox |
| [`khandaq-ios/`](khandaq-ios/) | iOS client (Swift), forked from Antidote |
| [`khandaq-android-trifa/`](khandaq-android-trifa/) | Android client (Java/Kotlin), forked from TRIfA |
| [`khandaq-android/`](khandaq-android/) | Legacy Android reference (aTox-based) |
| [`config/`](config/) | Public network config (bootstrap registry, push relay URLs) |
| [`infra/`](infra/) | Bootstrap node & push relay deployment templates (Docker, nginx) |
| [`scripts/`](scripts/) | Build, bundle, and deploy automation |
| [`web/`](web/) | Static project & download landing page |
| [`docs/`](docs/) | Public documentation (English) |

Message content is **end-to-end encrypted** by Tox. Khandaq infrastructure provides bootstrap discovery and push **wake** notifications (no message body; optional sender public key for chat routing — see [docs/PUSH_RELAY.md](docs/PUSH_RELAY.md)).

---

## Download pre-built clients

All binaries are hosted on **[GitHub Releases](https://github.com/ummalife/khandaq/releases/tag/v0.2.111)** (not in git):

| Platform | Download |
|----------|----------|
| Android | [Google Play](https://play.google.com/store/apps/details?id=com.khandaq.messenger), or for phones without it [khandaq-android.apk](https://khandaq.org/downloads/khandaq-android.apk) on khandaq.org: Google Play's own APK, with a [signature](https://khandaq.org/downloads/khandaq-android.apk.sig) to check |
| Windows 10 and 11 (x64), installer | [khandaq-windows-installer.exe](https://github.com/ummalife/khandaq/releases/download/v0.2.111/khandaq-windows-installer.exe) |
| Windows 10 and 11 (x64), portable | [khandaq-windows-x86_64.zip](https://github.com/ummalife/khandaq/releases/download/v0.2.111/khandaq-windows-x86_64.zip) |
| macOS 11 or later (Apple Silicon, tested on macOS 26) | [khandaq-macos.zip](https://github.com/ummalife/khandaq/releases/download/v0.2.111/khandaq-macos.zip) |
| Linux x86_64 (portable, glibc 2.38 or newer) | [khandaq-linux-x86_64-portable.tar.gz](https://github.com/ummalife/khandaq/releases/download/v0.2.111/khandaq-linux-x86_64-portable.tar.gz) |
| Debian 13 / Ubuntu 24.04 or newer (.deb) | [khandaq-messenger_amd64.deb](https://github.com/ummalife/khandaq/releases/download/v0.2.111/khandaq-messenger_amd64.deb) |
| iPhone and iPad (iOS 15 or later) | [App Store](https://apps.apple.com/app/id6778094710) (1.4.41; not distributed as IPA here) |

Verify downloads with [SHA256SUMS.txt](https://github.com/ummalife/khandaq/releases/download/v0.2.111/SHA256SUMS.txt).

---

## Public network endpoints (auditable)

These URLs are embedded in client builds and configuration files:

| Service | URL | Purpose |
|---------|-----|---------|
| Bootstrap | _public Tox DHT_ | Clients bootstrap from the public Tox DHT (nodes.tox.chat — tox.abilinski.com, mf-net.eu, tox.initramfs.io, …). The self-hosted `bootstrap*.khandaq.org` nodes have been retired. |
| Push wake relay | https://push.khandaq.org/toxfcm/fcm.php | FCM/APNs wake only (no message body; see PUSH_RELAY.md) |
| Main site | https://khandaq.org | Project website |
| Desktop update | https://khandaq.org/downloads/khandaq-desktop-update.json | Desktop app only: the signed manifest of the latest release, fetched by an anonymous GET a few minutes after start and then daily; the download only on Update. Off in Settings, About (see docs/DESKTOP-SIGNING.md) |

Source of truth: [`config/khandaq_bootstrap_nodes.json`](config/khandaq_bootstrap_nodes.json), [`config/khandaq_push.json`](config/khandaq_push.json), [`khandaq-desktop/src/net/updatemanifest.cpp`](khandaq-desktop/src/net/updatemanifest.cpp).

See [docs/NETWORK.md](docs/NETWORK.md).

---

## Build from source

See [docs/BUILDING.md](docs/BUILDING.md) for platform-specific instructions.

Quick overview:

```bash
# Desktop (Linux host or Docker)
./scripts/build-linux-docker.sh

# Windows (cross-compile from macOS/Linux)
./scripts/build-windows-cross.sh

# macOS
./scripts/build-macos.sh

# Android
./scripts/build-android-trifa.sh

# iOS (macOS + Xcode)
cd khandaq-ios && bundle install && bundle exec pod install
# Open Antidote.xcworkspace in Xcode
```

---

## Security & transparency

- **No message content** is stored on Khandaq servers.
- Push relay accepts only device tokens; see [docs/PUSH_RELAY.md](docs/PUSH_RELAY.md).
- Report vulnerabilities: [SECURITY.md](SECURITY.md).
- We welcome code review and reproducible builds.

---

## Upstream projects

Khandaq's clients started from these open-source projects. Everything Khandaq adds on top — group chats, message edit/delete and reactions, voice messages, signed group history, the push wake relay and the new design — is developed in this repository. Core protocol and libraries:

- **c-toxcore** — Tox protocol implementation
- **qTox** — desktop base
- **Antidote** — iOS base
- **TRIfA** (ToxAndroidRefImpl) — Android base

Khandaq maintains **Tox wire compatibility** — clients can talk to standard Tox peers.

---

## License

This repository contains multiple upstream codebases with different licenses:

| Component | License |
|-----------|---------|
| `khandaq-desktop/` | GNU GPL v3+ |
| `khandaq-android-trifa/` | GNU GPL v3+ |
| `khandaq-ios/` (Antidote fork) | Mozilla Public License 2.0 |

See `LICENSE` and per-directory license files for details.

---

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).
