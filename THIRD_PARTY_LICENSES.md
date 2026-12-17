# Third-Party Licenses — Khandaq

**Product:** Khandaq Messenger (Alpha)  
**See also:** `NOTICE`, `docs/RELEASE_COMPLIANCE.md`

---

## Desktop (khandaq-desktop)

> **Versions live in `khandaq-desktop/buildscripts/bundled-deps.json`, not here.** This table has no
> version column on purpose: a hand-maintained one drifts (the header of `windows-build.yaml` claimed
> libvpx 1.14.0 while the build pinned 1.14.1). The inventory is checked against the real
> `download_*.sh` pins by `scripts/check-bundled-deps-eol.py`, which also emits the CycloneDX SBOM
> shipped with releases. `python3 scripts/check-bundled-deps-eol.py --print-markdown` prints the
> current versioned table.

| Component | License | Notes |
|-----------|---------|-------|
| qTox (base) | GPL-3.0-or-later | `khandaq-desktop/LICENSE` |
| c-toxcore | GPL-3.0 | Static/dynamic link |
| Qt 5 | LGPL-3.0 / GPL-3.0 | Dynamic on Linux/Windows; macOS deployment |
| FFmpeg | LGPL-2.1+ / GPL-2+ | Video decode/encode |
| OpenAL Soft | LGPL-2.0+ | Audio playback |
| SQLCipher | BSD-style (Zetetic) | Encrypted chat DB |
| libvpx | BSD-3-Clause | VP8/VP9 |
| libopus | BSD-3-Clause | Audio codec |
| SpeexDSP | BSD-3-Clause | Echo cancelling of calls |
| libsodium | ISC | Via toxcore |
| OpenSSL | Apache-2.0 | Built directly by `buildscripts/build_openssl.sh` for Windows and macOS — not "via toxcore" |
| libqrencode | LGPL-2.1+ | QR codes |
| quirc | ISC | Reading QR codes; sources in `khandaq-desktop/third_party/quirc` |
| libexif | LGPL-2.1+ | EXIF metadata |
| Hunspell | LGPL-2.1+ / GPL-2+ | Optional spell check |
| SnoreToast / libsnore | LGPL-2.1+ | Windows notifications (optional) |
| EmojiOne / smiley packs | Custom | See `smileys/*/LICENSE*` |
| DejaVu Sans | Bitstream Vera / Arev | `res/font/LICENSE` |
| toxext, tox_extension_messages | GPL-3.0 | Message extensions |

Full SPDX: `khandaq-desktop/LICENSES/`

---

## Android TRIfA (khandaq-android-trifa)

| Component | License |
|-----------|---------|
| TRIfA | GPL-2.0 / GPL-3.0 (`LICENSE-GPLv3`, `LICENSE-zzGPLv2`) |
| c-toxcore (JNI) | GPL-3.0 |
| SQLCipher | BSD-style |
| WebRTC (native-audio) | BSD-style | `LICENSE_THIRD_PARTY` |

The app shows every library of its build, the native ones and the texts of their licences in Settings > About >
Licenses, from `app/src/main/assets/licenses.txt`; a unit test (`SettingsLicensesTest`) fails when `build.gradle`
takes a library that list does not name.

---

## Android aTox (khandaq-android) — upstream snapshot, not primary

| Component | License |
|-----------|---------|
| aTox | GPL-3.0 |
| tox4j | GPL-3.0 |

---

## iOS Antidote (khandaq-ios)

| Component | License |
|-----------|---------|
| Antidote | MPL-2.0 |
| objcTox / toxcore pods | GPL-3.0 (transitive) |
| Realm | Apache-2.0 |
| Firebase | Google ToS (optional dep) |
| CocoaPods dependencies | Various — see `Pods/` and `antidote-acknowledgements.html` |

**Note:** MPL-2.0 iOS client is a separate legal product from GPL desktop.

---

## Bootstrap / Infrastructure

| Component | License |
|-----------|---------|
| tox-bootstrapd | GPL-3.0 (c-toxcore) |
| Docker base images | Per image license |

---

## Fonts (all clients and the site)

| Component | License | Copies |
|-----------|---------|--------|
| IBM Plex Sans, IBM Plex Sans Arabic, IBM Plex Mono (Copyright 2017 IBM Corp., Reserved Font Name "Plex") | SIL Open Font License 1.1 | `design/system/fonts/`, `khandaq-desktop/res/font/plex/`, Android `app/src/main/res/font/ibm_plex_*.ttf`, iOS `khandaq-ios/Antidote/Fonts/`, site `web/assets/fonts/ibm-plex-*.woff2` |

The license text ships next to the fonts in `design/system/fonts/OFL.txt`,
`khandaq-desktop/res/font/plex/OFL.txt` and `web/assets/fonts/IBM-Plex-OFL.txt`, and the iOS app shows
it in `antidote-acknowledgements.html`. Every font file also carries the copyright and the license in
its `name` table (IDs 0, 13 and 14); that is what travels with the Android copies, because `res/font/`
accepts font files only.

---

## Icons (all clients)

| Component | License | Copies |
|-----------|---------|--------|
| Lucide 1.93.0 (Copyright (c) 2026 Lucide Icons and Contributors), the icon set of the design kit v2 | ISC | `design/system/icons/lucide/*.svg` (183, unchanged), made into Android `app/src/main/res/drawable/kq_ic_*.xml` by `design/system/build.py` with `tools/icons/kit_icons.py` |
| The Lucide icons derived from Feather (Copyright (c) 2013-present Cole Bemis), listed in the licence file | MIT | among the copies above |

The license texts, with the list of the icons derived from Feather, ship next to the sources in
`design/system/icons/lucide/LICENSE.txt`, and the Android app shows them in Settings > About > Licenses
(`app/src/main/assets/licenses.txt`). Each source SVG keeps its `@license` comment, and each generated
drawable names Lucide and its license in its header.

---

## Flags (the site)

| Component | License | Copies |
|-----------|---------|--------|
| The flags of `intl_phone_number_input` 0.7.4, `assets/flags/` (Copyright (c) 2019 Ogunye Nathaniel Oluwatobiloba) | MIT | site `web/assets/flags/*.png`, 32 of them, unchanged |

The license text ships next to them in `web/assets/flags/LICENSE.txt`. The site's language picker shows
them; no client uses them.

---

## Sounds (all clients)

| Component | License | Copies |
|-----------|---------|--------|
| Interface Sounds 1.0 by Kenney (www.kenney.nl): `drop_003`, `drop_004` | CC0-1.0 | `brand/sounds/source/kenney/`, made into `message_in`, `message_out` and `notification` in `brand/sounds/` and each app's copies (`docs/SOUNDS.md`) |
| UI Audio by Kenney (www.kenney.nl): `click4`, `click5`, `switch12` | CC0-1.0 | `brand/sounds/source/kenney-ui-audio/`, made into the Clicks set in `brand/sounds/clicks/` and each app's copies |
| RPG Audio by Kenney (www.kenney.nl): `bookFlip1`, `bookFlip2`, `bookFlip3`, `bookPlace1`, `chop` | CC0-1.0 | `brand/sounds/source/kenney-rpg-audio/`, made into the Wood and Paper sets in `brand/sounds/wood/` and `brand/sounds/paper/` and each app's copies |

---

## Source offers (GPL)

Binary distributions of GPL components must include or offer corresponding source:

- Khandaq desktop: the source archive GitHub makes of the release tag holds the whole tree;
  `scripts/package-release-source.sh <version> <tag>` makes one of the desktop client alone, checked by
  `scripts/check-release-source.py`
- TRIfA APK: source at TRIfA upstream + Khandaq fork tag
- Antidote IPA: MPL source offer per MPL-2.0 section 3
