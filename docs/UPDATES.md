# Updates on every platform (task 15)

How each Khandaq app learns that a newer version is out, when it says so, and what Update does on each platform
and install. Agreed by the lead on 3 December 2026 (section 17). Each client ports the reference in
[`tools/updates/`](../tools/updates) and runs its vectors; the release scripts write and check the manifest.
Where each client stands is row SYS-02 of [PARITY.md](PARITY.md). Section 5 of
[DESKTOP-SIGNING.md](DESKTOP-SIGNING.md) describes the older desktop manifest, which stays for the desktops
that read it (section 11).

## 0. Decisions in one screen

| # | Decision | Choice |
|---|---|---|
| D1 | One manifest or one per platform | One file for all platforms: `downloads/khandaq-update.json`. |
| D2 | Schema and signature | New schema `khandaq-update/2`. SSHSIG Ed25519 with the existing release key in a new namespace `khandaq-update`. Old `khandaq-desktop-update.json` (`/1`) stays exactly as it is, for old desktops. |
| D3 | Version axis | Android: `versionCode`. iOS: `CFBundleVersion` (an integer). Desktop: `X.Y.Z` of the tag. Never compared across platforms. |
| D4 | Types | `regular`, `important`, `required`. `required` comes only from `minimum`, needs a reason (`security` or `compatibility`) and fails open (section 4). |
| D5 | Rollout | A percentage per channel entry. The client puts itself in a bucket from a local random seed, salted per release. Nothing about the bucket leaves the device. |
| D6 | Request | One conditional `GET` a day at most, while the app runs. `If-Modified-Since` is computed from the signed `serial`, never taken from a server header, so it carries no per-client identifier. No `ETag` / `If-None-Match`. |
| D7 | What's new | Read from the files that already feed the stores and the changelog. No second copy of the text. Missing language falls back to English. |
| D8 | Android in-app update (Play Core) | Yes (owner, 3 December 2026): `com.google.android.play:app-update` 2.1.0. Play says whether it has the update for this device, and installs it without leaving the app: flexible for regular and important, immediate for required. When Play cannot answer, our window and the Play page (section 13). The manifest stays the source of the notes and the type. |
| D9 | Signing script | `sign-desktop-artifacts.sh` stops with an error when the key is missing. It never creates a key. It also refuses a key that is not the committed public key, unless `--rotate` is given. This is a separate first commit with a test. |
| D10 | Busy | No window and no update action during a call (Khandaq or system), a voice recording, or a file transfer. On the desktop the hand-over (quit) waits for them too. |

The lead's answers are in section 17.

## 1. What existed before (audit, 3 December 2026)

- **Desktop** (since 0.2.66): `src/net/updatemanifest.*`, `updatecheck.*`, `updateinstaller.*`,
  `updateplatform.*`, the band `src/widget/air/airupdateband.*`, and the switch and Check now in
  Settings, About.
  - The manifest is `/1`: `serial`, `notesUrl{en,ru}`, and five platforms with
    `{version,file,size,sha256}`.
  - It is signed by the release key on the release machine (ISA), namespace `khandaq-desktop-update`.
  - It is made by `scripts/generate-desktop-update-manifest.py` inside `scripts/deploy-site.sh`,
    from the artifacts that run staged.
  - Installation per kind:
    - Windows installer: NSIS `/S /UPDATE /WAITPID`, elevated.
    - Windows zip and macOS bundle: swapped by a helper, with rollback.
    - Linux `.deb` and portable: the verified file is left to the person.
    - AppImage, Snap and Flatpak: not offered.
- **Missing on the desktop:**
  - a window with versions and notes in the app;
  - Later with a reminder interval;
  - types, minimum version and rollout.
- **Bug on the desktop:** `Widget::quitForUpdate` quits at once, during a call, a recording or a
  file transfer.
- **Android and iOS** have no update check.
  - Android opens the Play page only from a link card (`LinkCardActivity.openStorePage`).
  - iOS sends the link "Update" alert to `https://khandaq.org/#download`.
  - `docs/PARITY.md` SYS-02 says "The stores update the phones" (n/a, n/a).
- **What's new today:**
  - `khandaq-android-trifa/scripts/release-notes/<versionCode>.json`: Play notes in `en-US` and
    `ru-RU`, up to 500 characters each.
  - `khandaq-ios/scripts/appstore-metadata.json` `locales[*].whatsNew`: `en-US`, `ru` and `ar-SA`,
    for the App Store version in `versionString`.
  - `changelog/releases/*-vX.Y.Z.json`: English, with `changes[].platforms`, and since 06.12.2026 a `ru`
    object with the same fields in Russian (changelog/README.md); the manifest reads the English.
  - TestFlight has no notes source.
- **Strings:**
  - Desktop: `AirStrings` plus Qt `.ts` (`ru`, `ar`, `zh_CN`).
  - Android: `res/values*/strings_air_*.xml`, with `resConfigs en, ru, ar, zh-rCN`.
  - iOS: `*.lproj/Localizable.strings` (`en`, `ru`, `ar`, `zh`) through `String(localized:)`.

## 2. The manifest

### 2.1 One file

`https://khandaq.org/downloads/khandaq-update.json` and `khandaq-update.json.sig` beside it.

Why one file:

1. **Privacy.** Every client on every platform asks for the same URL. The request does not say which
   platform or channel asks.
2. **One release step.** One serial, one signature, one atomic upload and one check against the live
   file.
3. **Size.** About 10 to 20 KiB. With the conditional `GET` (section 6) an unchanged day costs one
   304.

The cost: a release of one platform changes the file for all the others, so each client downloads
it once more. That is negligible.

### 2.2 Format

UTF-8 JSON, written in one canonical form: `sort_keys`, `indent=2`, the text as UTF-8 and a final newline
(`scripts/update_manifest.py`, `serialize`). Unlike `/1` the text is not escaped to ASCII: notes in four languages
would take six bytes a character.

```json
{
  "schema": "khandaq-update/2",
  "serial": 1796180000,
  "enabled": true,
  "platforms": {
    "android": {
      "enabled": true,
      "channels": {
        "play": {
          "build": 10840,
          "version": "0.2.98",
          "released": "2026-12-02",
          "kind": "regular",
          "rollout": 100,
          "remindHours": 72,
          "minOs": 26,
          "notes": {"en": "...", "ru": "..."},
          "notesUrl": "https://khandaq.org/changelog",
          "minimum": {"build": 10700, "reason": "security",
                      "detail": {"en": "...", "ru": "..."}}
        }
      }
    },
    "ios":     {"enabled": true, "channels": {"appstore": {...}, "testflight": {...}}},
    "windows": {"enabled": true, "channels": {"installer": {...}, "zip": {...}}},
    "macos":   {"enabled": true, "channels": {"zip": {...}}},
    "linux":   {"enabled": true, "channels": {"deb": {...}, "portable": {...}}}
  }
}
```

**Top-level fields.**

| Field | Rule |
|---|---|
| `schema` | Exactly `khandaq-update/2`. Anything else means the file is not read. |
| `serial` | Integer from 1 to 2^53−1: the UTC second the generator wrote the file. Strictly above the serial of the file before. A client refuses a serial below the highest it has verified. |
| `enabled` | Boolean. `false` means no window, no badge and no block on any platform. The kill switch. |
| `platforms` | Keys `android`, `ios`, `windows`, `macos`, `linux`. Clients pass over keys they do not know; the writer refuses them. |

**Platform fields.**

- `enabled`: boolean. `false` switches off that platform.
- `channels`: per platform, as follows.

| Platform | Channel | Who is on it | Axis |
|---|---|---|---|
| android | `play` | Installer package `com.android.vending` | `build` = `versionCode` |
| android | `direct` | Any other installer, for a copy signed with the Play App Signing certificate: the APK from khandaq.org (section 12.6), or Google Play's APK installed from elsewhere | `build` |
| ios | `appstore` | Production receipt | `build` = `CFBundleVersion` |
| ios | `testflight` | `sandboxReceipt` | `build` |
| windows | `installer`, `zip` | `UpdatePlatform::Kind` as today | `version` |
| macos | `zip` | `Kind::MacZip` (arm64) | `version` |
| linux | `deb`, `portable` | `Kind::LinuxDeb`, `Kind::LinuxPortable` | `version` |

A copy that fits no channel never checks. That covers a development or Nightly build, an iOS
Simulator or Xcode build, AppImage, Snap, Flatpak and macOS x86-64, and on Android a copy signed with
any other key (a tester's APK, a build of the upload key): the APK of khandaq.org would not install
over it.

**Channel entry fields.**

| Field | Rule |
|---|---|
| `build` | Android and iOS only, required. Integer from 1 to 2,100,000,000, written in plain decimal (JSON number). |
| `version` | Required. `X.Y.Z`: three decimal parts, at most 9 digits each, no leading zeros, no `v` (the `/1` rule). On the desktop this is the axis; on the phones it is only what the window shows. |
| `released` | Required. `YYYY-MM-DD` (UTC): the day the version became available in this channel. |
| `kind` | Required. `regular` or `important`. |
| `rollout` | Required. Integer from 0 to 100. 0 pauses the offer; `minimum` still applies. |
| `remindHours` | Required. Integer. The client clamps it: `regular` to [24, 720], `important` to [8, 168]. |
| `minOs` | Optional. Android: API level (integer). iOS, macOS and Windows: `N.N[.N]`. A device below it is not offered the version and is never blocked. |
| `notes` | Optional. An object from language to plain text, keys `en`, `ru`, `ar`, `zh-Hans`. At most 500 characters each. No control characters except `\n`. No markup: shown as plain text. |
| `notesUrl` | Optional. `https://khandaq.org/…` with no user info and no port. Opened by "More on khandaq.org". |
| `minimum` | Optional. `{build \| version, reason, detail?}`: the axis value below which the copy must update. `reason` is `security` or `compatibility`. `detail` is optional, language to text, at most 300 characters each. |
| `file`, `size`, `sha256` | Desktop only, required. The same rules and the same fixed file per channel as `/1`, resolved beside the manifest. |

The client is strict about every field it uses. A malformed entry drops that entry only, and the
reason is logged. A malformed top level drops the whole file. The writer is stricter: no field and
no key it does not know.

Limits: manifest at most 128 KiB, signature at most 4 KiB, 30 s per request.

### 2.3 Signature and trust

- `ssh-keygen -Y sign -n khandaq-update` with the release key, the one that signs `/1` and the
  artifacts. It is kept on the release machine only (`~/.khandaq/release-signing/`).
- The namespace is new. A signature over `/1` (`khandaq-desktop-update`) or over an artifact
  (`khandaq-release`) can never pass for one over `/2`, nor the other way round.
- The public key is compiled into all three clients: the same `releaseKeyBlob` as
  `src/net/updatemanifest.cpp`.
- `scripts/check-desktop-update-key.py` (file name kept) holds the signer's name and namespace for this file to
  the release scripts, and the key of the signature vectors to a throwaway one. With each client commit it also
  checks that the key compiled into that client is the published key, and that the schema, namespace, file name and
  channel names agree with the scripts.
- Verification is exactly `SshSig::verify`:
  - armour, then `SSHSIG` magic, version 1, `ssh-ed25519` public key equal to the compiled key,
    namespace equal to `khandaq-update`, empty reserved field, hash `sha512`, `ssh-ed25519`
    signature of 64 bytes, nothing after it;
  - then Ed25519 over `"SSHSIG" ‖ string(ns) ‖ string("") ‖ string("sha512") ‖ string(SHA-512(manifest))`.
- **The signature is checked before one byte of JSON is parsed.**
- Ports:
  - **Android:** `SshSig.java`. SHA-512 from `MessageDigest`. Ed25519 through the shipped JNI
    `MainActivity.khandaq_ed25519_verify` in the app; JDK `Signature.getInstance("Ed25519")` in JVM
    unit tests (JDK 17), behind one `Ed25519Verifier` interface.
  - **iOS:** `SshSig.swift`. CryptoKit `SHA512` and `Curve25519.Signing.PublicKey.isValidSignature`
    (iOS 13+). No new pod and no access to libsodium headers needed.
- The same vectors run on all three (section 14).
- Key rotation is the procedure of DESKTOP-SIGNING.md section 5, now covering three apps: first a
  release of every client that trusts the old and the new key.

## 3. Comparing versions

- **Desktop:** `UpdateManifest::parseVersion` and `compare`, unchanged: three unsigned parts,
  compared part by part.
  - The running version comes from `GIT_DESCRIBE_EXACT`.
  - Only a build from an exact release tag checks.
- **Android:** integers. The running value is `BuildConfig.VERSION_CODE`. `versionName` is only
  shown.
- **iOS:** integers.
  - The running value is `CFBundleVersion`, parsed strictly: digits, no sign, no leading zero, at
    most 10 digits.
  - A build number that is not such an integer turns the check off (it never guesses).
  - `CFBundleShortVersionString` is only shown.
- **Equal means up to date.**
- **Highest seen.** Per platform and channel, the highest axis value a verified manifest has shown
  is kept. An entry below it is passed over: an old signed file served again takes nobody back. This
  is the desktop's `highestSeen`.
- **Nothing is compared as text.** `0.2.10 > 0.2.9` and `143031 > 99999` are in the vectors.

## 4. Types, the minimum version, and failing open

**Effective type** for a running copy and its channel entry `E`:

- `required` when every one of these holds:
  1. `E.minimum` is present.
  2. Its `reason` is known.
  3. `E.minimum` ≤ `E` on the axis. The minimum is a version that exists.
  4. running < `E.minimum`.
  5. The last verified fetch was at most 7 days ago and not in the future (a skew of 5 minutes is
     allowed).
  6. The device meets `E.minOs`.
- Otherwise `E.kind`, when running < `E`.
- Otherwise nothing.

**Required.**

- A screen covers the app. It shows the reason in fixed words of the app (one sentence per reason
  code), `minimum.detail` when there is one, both versions, and one button, Update.
- There is no Later.
- It comes back at every return to the foreground. On the desktop it comes back at every activation
  of the window.

**Never blocks** (fail open). Each of these leaves the app working: no screen, and no window unless a
lower-level offer remains.

- No network, a timeout, a status other than 200 or 304, a redirect, or a body over the limit.
- A signature that does not verify, another key, another namespace, or a file that does not parse.
- A serial below the one verified before. An entry below highest seen.
- `enabled: false`, globally or for the platform.
- A minimum without a known reason, or a minimum above the latest of its channel. The minimum is
  dropped and the entry stays a normal offer.
- The last verified fetch is more than 7 days old, or more than 5 minutes ahead of the clock. Required
  becomes `important`, without a block, still offered whatever the rollout.
- Google Play says it has no update for this device (section 13).
- The device is below `minOs`.
- The update action fails: the store does not open, or the download or the installer fails. The
  required screen then says so, names the store, and offers **Continue for now** until the next
  start.
- A call, a voice recording or a file transfer is running. The screen waits until it ends.

Required is for a critical vulnerability, a serious security bug, or a protocol incompatibility,
and nothing else. The generator refuses a `minimum` without `reason`. It also prints a warning that
the release manager must acknowledge with `--allow-minimum <platform>/<channel>`.

## 5. Rollout

- Each install keeps a 32-byte random `seed`, made the first time and stored locally:
  - desktop: global settings;
  - Android: a SharedPreferences file of its own;
  - iOS: UserDefaults.
  It never leaves the device and is never logged.
- `bucket = uint32_be(SHA-256(seed ‖ "khandaq-update-rollout/" ‖ platform ‖ "/" ‖ channel ‖ "/" ‖ axis)[0..4]) mod 100`.
  - `axis` is the entry's `build` in decimal on Android and iOS, its `version` on the desktop.
  - The salt changes per release, so the first group differs every time. Within one release the
    bucket is fixed, so raising the percentage only adds people.
- The copy is offered when `bucket < rollout`.
- `required` ignores rollout: a minimum applies to everyone.
- **Check for updates by hand** ignores rollout. The person asked, and the version is published in that
  channel.
- **Store channels:**
  - The manifest says that a version exists, with its notes and its type. It does not make it available.
  - Google Play's staged rollout decides who can install. With Play Core the app asks Play whether it has the
    update for this device (section 13), so a `play` entry is written as soon as the Play production release is
    `completed` or staged (`inProgress`).
  - An app whose Play cannot answer goes by the manifest. For it, while the Play release is staged, the generator
    writes `rollout` no higher than Play's share, rounded up and at least 1 (`play_rollout`), so it is not sent to a
    Play page that has nothing for it more often than Play's share. A rollout of 0 in the policy stays a pause.
  - When Play says available, Play's rollout has chosen this device: the manifest's bucket is not applied, and only
    `rollout: 0` pauses the window.
- **App Store:** a phased release limits only automatic updates; anyone can update by hand from the
  page. So an `appstore` entry may be written once the version is Ready for Sale.
- **Desktop:** the files are on khandaq.org for everyone. Rollout paces the window of new clients,
  and 0 stops it. Old desktops on `/1` cannot be paced; that limit is section 11.

## 6. When a client checks, and what it sends

**Triggers.**

- **Start:** 60 to 180 s after start, at random. Never on the startup path.
  - Desktop: every start, as it does today.
  - Phones: only when due by the rule of a return to the foreground below (24 h since the last
    successful check, or 6 h ± 30 % since a failed one). The system ends a phone's process in the
    background often, and each start would otherwise be a request. Both times are kept on the
    phone, so the wait after a failure holds across starts.
- **Back in the foreground:** when 24 h have passed since the last successful check, or 6 h ± 30 %
  since a failed one. The check then runs 3 to 10 s after the return.
  - Android: the first `onActivityStarted` after being away (`AirBand.register`, which already
    calls `TrifaToxService.on_app_foreground`).
  - iOS: `sceneWillEnterForeground` after a real background.
  - Desktop: window activation.
- **While running:** the desktop's hourly tick stays. It only compares clocks. The phones do no
  background work at all: no WorkManager, no BGTask, no push.
- **By hand:** "Check for updates" in Settings, About on all clients. The desktop already has Check
  now. It checks at once, ignores the 24 h, and works with the automatic switch off. One check at a
  time; a second press while one runs does nothing.
- **Switch:** the existing desktop switch "Check for updates" (automatic checks) is ported to the
  phones as a row in the same About section. It is on by default. Off means only the manual check
  runs. Its name on every client is "Check for updates automatically", after the row "Check for updates"
  that checks by hand (PARITY-settings.md "One order, one set of names", 10.12.2026); the desktop's
  switch was called "Check for updates" and its button "Check now".
- **Offline:** when the system says there is no network, the check is skipped and counts as
  neither a success nor a failure. A check by hand then says `offline` in About (section 8); an
  automatic one says nothing. The phones only: the desktop does not ask the system first.

**The request.** The rules of NETWORK.md rule 33 and the desktop's `UpdateNetwork::request`:

- `GET https://khandaq.org/downloads/khandaq-update.json`, with no query string.
- Headers: `User-Agent: Khandaq` with no version or platform, `Accept-Language: *`,
  `Accept-Encoding: identity`.
- No cookies, no HTTP cache, no redirect followed.
- iOS: an ephemeral `URLSession` that answers a redirect with `nil`.
- Android: an `OkHttpClient` with no cookie jar and no cache, and `followRedirects(false)`.
- **Proxy:**
  - Desktop: the profile's proxy, as today.
  - Android: `KhandaqPushCapability.relayProxy()`, which is the own SOCKS5 proxy or Orbot.
  - iOS: the own proxy of Settings > Network, SOCKS5 or HTTP as it is set (`OwnProxy`), as
    `URLSessionConfiguration.connectionProxyDictionary` (`UpdateFetch.Route`); the proxy looks
    khandaq.org up. Until 14.12.2026 the check went direct whatever the proxy.
  - A proxy that is set but has no address or port means no request (NETWORK.md rules 47 and 49).

**Conditional GET.**

- The only validator sent is `If-Modified-Since: <HTTP-date of the cached verified serial>`.
- It is derived from signed content, so it is the same for every client that holds the same file.
  The server cannot use it to tell clients apart. No `If-None-Match` is ever sent.
- With 304, the cached file counts as fetched now. It is the file the client already verified, and
  it is verified again at every start.
- With 200, the client fetches the `.sig`, verifies, and caches both.
- The server answers 304 only with `if_modified_since before;` and when the file's mtime is the
  serial (section 12.5). Any other server just answers 200, which is correct and costs about 20 KiB.

**Cost.** At most one request (304) a day per running client. Two requests on a day the file
changed. No request from a client that is not running.

## 7. When the window shows

One function, `decide`, is the same on all clients and has vectors.

**Input:**

- the verified manifest or none, and when it was last fetched;
- platform, channel, running axis value, OS version, now;
- the seed;
- the kept state: highest seen, `laterUntil[axis]`, and whether the window already showed in this
  session;
- `busy`;
- `manual` (the person pressed Check for updates);
- `store`: what the store itself says of this device, `available`, `not-available` or `unknown`. Only Google Play
  on the `play` channel answers, through Play Core (section 13); every other channel is `unknown`.

**Output:**

- `none`;
- `badge`: a dot on Settings plus "Version X is available" in About;
- `prompt(regular|important)`;
- `required(reason)`;
- plus a reason code for tests and the local log.

**Reason codes** (`why`, the same on every client and in the vectors): `no-manifest`, `disabled`,
`platform-disabled`, `no-channel` (also a running version or build that is not one), `no-entry`, `up-to-date`,
`older-than-seen`, `os-too-old`, `store-not-ready`, `required`, `required-busy`, `rollout`, `busy`, `manual`,
`session`, `later`, `prompt`.

**Order.**

1. No manifest, global `enabled: false`, or platform `enabled: false`: `none`.
2. No channel for this copy, or no entry for the channel: `none`.
3. Entry ≤ running: `none` (up to date).
4. Entry < highest seen: `none`.
5. Device below `minOs`: `none`.
5a. Play says `not-available`: `none` (`store-not-ready`). Nothing is offered and nothing is required: Play has no
    update for this device yet.
6. Required, as in section 4. When busy: `badge`, deferred. Otherwise `required`.
7. Not manual, and the bucket is not below `rollout`: `none`. When Play says `available`, only `rollout: 0` gives
   `none` here. A copy below a minimum whose fetch is stale (step 6 gave no block) skips this step: it is asked as
   `important`, like everyone below the minimum.
8. Busy: `badge`, deferred.
9. Manual: `prompt`.
10. The window already showed in this session: `badge`.
11. `now < laterUntil[axis]`, and `laterUntil` is at most the clamp maximum ahead (a clock moved
    back cannot hide it for ever): `badge`.
12. Otherwise: `prompt`.

**Later.** Sets `laterUntil[axis] = now + clamp(remindHours)`. A newer version has its own axis
value, so it is offered at once.

**Update.** Never sets `laterUntil`. A copy that comes back still on the old version is reminded at
the next due moment.

**When decide runs.**

- After a check.
- On a return to the foreground.
- When the busy state ends: a call ends, a recording stops, the last file transfer finishes.
- When the main screen becomes the top screen.
- Never over another window of ours. On Android, when `AirBatteryQuestion` or any other sheet has
  just shown, the window waits for the next resume.

**Busy.**

| Client | Busy is |
|---|---|
| Android | `KhandaqSounds.inCall(ctx)` (our calls, group audio and a system call); a voice note recording (a new `VoiceNoteRecorder.active()` counter); an outgoing or incoming file transfer that is moving (the hook is chosen in the Android commit); `AirBand.screenOf` = GATE or CALL (PIN, onboarding, crash, call). |
| iOS | `AlertAudioPlayer.shared.isInCall` (ours and CallKit); recording (a new static counter in `GroupVoiceMessageRecorder` and `ChatInputView`'s recorder); a transfer that is moving; `PinAuthorizationCoordinator.isLockScreenShown`, or no profile open (`KhandaqLinkRouter.AppState` ≠ `.ready`). |
| Desktop | `CoreAV` has a call started or active for any friend or group; `AirComposer::isRecording` on any open conversation; `CoreFile` has a transfer in progress; the login screen is up. |

**While busy, the update action itself is disabled**, on the required screen and in a window opened
by hand. A line says why ("You can update when the call, the voice recording or the file transfer
ends").

## 8. The window

**Content, top to bottom.**

1. The title:
   - `prompt(regular)`: "A new update is available";
   - `prompt(important)`: "An important update is available";
   - `required`: "Update Khandaq to continue".
2. "Your version: X" and "New version: Y". The phones show `version (build)`.
3. Required only: the reason sentence, then `minimum.detail`.
4. "What's new", then the notes in the language of the interface. Language fallback:
   `zh_CN`, `zh-Hans`, `zh-rCN` and `zh` map to `zh-Hans`; then the base language; then `en`; then no
   notes.
5. "More on khandaq.org", when `notesUrl` is set.
6. Buttons: Update (the ink button), and Later (plain), which is absent when required.

**Style.**

- Each client uses its own kit:
  - Android: `AirSheet`, with `holdOpen` for required and a full-screen `AirUpdateRequiredActivity`
    of the GATE kind;
  - iOS: a `.formSheet` card like `AirLinkSheets.showCard`; required is full-screen with
    `isModalInPresentation`;
  - Desktop: `AirDialog` with `setContent`; required is an overlay over the main window that Esc and
    a click outside do not close.
- Colours, light and dark, come from the tokens (`kq_*`, `KQColor`, `AirStyle`). Arabic is laid out
  right to left. The notes are plain text with line breaks kept.
- iOS keeps the buttons in sight at any size of the text (task 38, `AirUpdateFoot`): while the window or the required
  screen fits, they end it; when it does not, they stand in a foot at its bottom and the words above them scroll,
  unless that foot would take more than half of the height, when everything scrolls as one column; at the
  accessibility sizes of the text the card opens at full height.

**Desktop.** The existing band stays for download progress and errors. The cross becomes Later, with
the same interval. The settings dot is the `badge`.

**Strings.** Each client uses its own mechanism. Existing desktop strings are reused where they
exist (`SettingsUpdateChecking`, `SettingsUpdateLatest`, `SettingsUpdateFailed`,
`SettingsUpdateAvailable`, `UpdateInstall`, `UpdateNotes`).

| Key | en | ru | ar | zh-Hans |
|---|---|---|---|---|
| title | A new update is available | Доступно новое обновление | يتوفر تحديث جديد | 有新的更新可用 |
| title_important | An important update is available | Доступно важное обновление | يتوفر تحديث مهم | 有重要更新可用 |
| title_required | Update Khandaq to continue | Обновите Khandaq, чтобы продолжить | حدِّث Khandaq للمتابعة | 请更新 Khandaq 以继续使用 |
| current | Your version: %1 | Ваша версия: %1 | إصدارك: %1 | 当前版本：%1 |
| new | New version: %1 | Новая версия: %1 | الإصدار الجديد: %1 | 新版本：%1 |
| whats_new | What's new | Что нового | ما الجديد | 更新内容 |
| more | More on khandaq.org | Подробнее на khandaq.org | المزيد على khandaq.org | 在 khandaq.org 上了解更多 |
| update | Update | Обновить | تحديث | 更新 |
| later | Later | Позже | لاحقًا | 稍后 |
| reason_security | This version has a serious security problem. Update to keep your conversations safe. | В этой версии серьёзная уязвимость. Обновите приложение, чтобы ваши переписки оставались защищёнными. | في هذا الإصدار مشكلة أمنية خطيرة. حدِّث التطبيق لتبقى محادثاتك آمنة. | 此版本存在严重的安全问题。请更新，以确保您的对话安全。 |
| reason_compatibility | This version no longer works with current versions of Khandaq. Update to stay in touch. | Эта версия больше не работает с текущими версиями Khandaq. Обновите приложение, чтобы оставаться на связи. | لم يعد هذا الإصدار يعمل مع إصدارات Khandaq الحالية. حدِّث التطبيق لتبقى على تواصل. | 此版本已无法与当前版本的 Khandaq 配合使用。请更新以保持联系。 |
| busy | You can update when the call, the voice recording or the file transfer ends. | Обновить можно будет, когда закончится звонок, запись голосового или передача файлов. | يمكنك التحديث بعد انتهاء المكالمة أو التسجيل الصوتي أو نقل الملفات. | 通话、语音录制或文件传输结束后即可更新。 |
| store_failed | Could not open %1. Open it yourself and update Khandaq there. | Не удалось открыть %1. Откройте его сами и обновите Khandaq там. | تعذّر فتح %1. افتحه بنفسك وحدِّث Khandaq من هناك. | 无法打开 %1。请自行打开并在其中更新 Khandaq。 |
| continue | Continue for now | Пока продолжить | المتابعة الآن | 暂时继续 |
| check | Check for updates | Проверить обновления | التحقق من وجود تحديثات | 检查更新 |
| auto | Check for updates automatically | Проверять обновления автоматически | التحقق من التحديثات تلقائيًا | 自动检查更新 |
| checking | Checking… | Проверяем… | جارٍ التحقق… | 正在检查… |
| latest | You have the latest version | У вас последняя версия | لديك أحدث إصدار | 已是最新版本 |
| failed | Could not check. Try again later. | Не удалось проверить. Попробуйте позже. | تعذّر التحقق. حاول مرة أخرى لاحقًا. | 无法检查，请稍后重试。 |
| offline | No network. Check again when you are online. | Нет сети. Проверьте снова, когда появится подключение. | لا توجد شبكة. تحقّق مرة أخرى عند الاتصال. | 无网络。联网后请再次检查。 |
| available | Version %1 is available | Доступна версия %1 | الإصدار %1 متاح | 版本 %1 可用 |

`%1` is `%1$s` on Android, `%@` on iOS and `%1` in Qt. The store names "Google Play", "App Store"
and "TestFlight" are not translated.

## 9. What Update opens

| Platform | Channel or kind | Update does | Data |
|---|---|---|---|
| iOS | `appstore` | Opens `https://apps.apple.com/app/id6778094710` with `UIApplication.open`. The App Store id is compiled in, never taken from the manifest. | The store keeps the app container. |
| iOS | `testflight` | Opens `itms-beta://beta.itunes.apple.com/v1/app/6778094710` (the TestFlight app), compiled in, and nothing else: when it does not open, the words say that TestFlight did not open and to open it ("Could not open TestFlight. Open it yourself and update Khandaq there."). Since 01.01.2027 ([KEEP-HISTORY.md](KEEP-HISTORY.md), D10): the App Store may sell an older version, which does not open what a build of TestFlight wrote. Before, a failed open of TestFlight opened the App Store page (from 07.12.2026, when Khandaq went on the App Store; earlier the public TestFlight invitation). The exact `itms-beta` form is to be checked by hand. | The same. |
| Android | `play` | When Play said available: Play Core's flexible flow for `prompt` (Play downloads while the person keeps chatting; the restart into the new version waits until nothing is busy), the immediate flow for `required`. When Play cannot answer, or the flow fails: `market://details?id=com.khandaq.messenger` with `setPackage("com.android.vending")`, and if that fails the https Play page (today's `openStorePage`, moved to a shared helper). | Play keeps app data: same package, same Play signing key. |
| Android | `direct` | Opens `https://khandaq.org/#dl-android` (compiled in): the Android row of the download section, whose APK button downloads `khandaq-android.apk`, which the system installs over the copy. The app downloads and installs nothing itself (no `REQUEST_INSTALL_PACKAGES`). | The APK is Google Play's own, signed with the same key (section 12.6): it installs over the copy and keeps the profile, as an update from Google Play does, and Google Play can update a copy from khandaq.org. A copy signed with another key has no channel (section 2.2). |
| Windows | `installer` | Today's flow: download, check SHA-256 and size, NSIS `/S /UPDATE /WAITPID`, elevated, after the person's yes. | The profile lives in `%APPDATA%`, which the installer does not touch. |
| Windows | `zip` | Today's swap helper, with rollback. Under Program Files the file is left to the person. | The portable folder's settings and profiles are carried by name; a rollback puts them back. |
| macOS | `zip` | The bundle swapped by the helper (section 9.1): by the person's own rights when the folder it is in and the bundle are theirs, else once as root after macOS's own password dialog. Only a copy on a read-only volume (a disk image, a download macOS runs translocated), or a Mac with no `osascript`, has the verified file shown in Finder. | The profile is in `~/Library/Application Support`, outside the bundle. A portable bundle keeps it in `Contents/MacOS`: carried into the new bundle by name; a rollback puts it back. |
| Linux | `deb` | After the person's yes, the verified `.deb` (size and SHA-256 of the signed manifest, as today) is installed with `pkexec /usr/bin/apt-get install -y <file>`. Then Khandaq restarts once it is not busy. When there is no `/usr/bin/pkexec`, or pkexec exits 127 (no polkit agent, not authorised), the band shows today's `sudo apt install <file>` to copy. Exit 126 means declined. Any other exit means failed, and the command is shown too. The restart starts the program at its path, `/opt/khandaq/khandaq.bin`, which dpkg has replaced by then: the new version (`test_apprestart`). As with the Windows installer, the file is checked and then opened again by path: a process of the same person could swap it in between (SECURITY.md has the limit). | dpkg keeps `~/.config`. |
| Linux | `portable` | The folder swapped as a portable Windows folder is (section 9.1): unpacked beside it with `tar`, swapped once Khandaq has quit, the new launcher started. A folder that is not the person's: the same helper as root with `pkexec /bin/sh`; 126 is declined, 127 (no polkit agent) shows the verified archive in the file manager. | The folder's settings and profiles are carried by name; a rollback puts them back. |
| Linux | AppImage, Snap, Flatpak | Not offered: whatever installed the copy updates it. | |

**Desktop hand-over.** The installer or helper only starts, and Khandaq only quits, when the copy is
not busy (section 7).

- `UpdateInstaller` gets a new stage `Waiting`. The band says "The update installs when the call,
  the voice recording or the file transfer ends" and offers Cancel.
- It continues by itself once nothing is busy. The person already pressed Update.
- `Widget::quitForUpdate` checks busy once more and refuses to quit while busy. This fixes the
  current bug.

### 9.1 The swap on macOS and Linux (13.12.2026)

The owner, 13.12.2026: Update on macOS and Linux should be as simple as on Windows; on their Mac it only opened the
folder of the zip. The cause, from the log of their copy: it is portable (`makeToxPortable=true` in
`Contents/MacOS/khandaq.ini`, the profile beside the program), and `UpdateInstaller::canSwap` refused every portable
bundle, so every update went to "the verified file is left to install by hand". Their bundle is their own
(their user, group `staff`) in `/Applications` (`root:admin`, writable by the group admin they are in);
`/Applications/Khandaq.app` of `root:wheel` on that Mac is the iOS app from the App Store, not the desktop.

**The route** (`UpdatePlatform::route`, from `UpdatePlatform::inspect`):

| The copy | Route |
|---|---|
| The folder it is in is writable, and the bundle or folder is the person's and writable | **Own**: swapped by the person's rights, no question. |
| Any of these not so, and the system can ask (`/usr/bin/osascript` on macOS, `/usr/bin/pkexec` on Linux) | **Elevated**: the same helper as root, after the system's own question. |
| A read-only volume (a disk image; a copy macOS runs from `AppTranslocation`), or no way to ask | **Manual**: the verified file, as before. |

A portable Windows folder keeps its rules (Own unless under Program Files; never elevated).

**The helper** is one POSIX `sh` script (`UpdatePlatform::unixScript`), run as `/bin/sh -c <script> khandaq-update
<step> ...`: there is no file of it for another process to change, and every path is an argument that only ever stands
in double quotes.

- **swap** (the person; Own): waits for Khandaq to quit (2 minutes; `kill -0`, as `ps` cannot run in a sandbox), moves
  the copy aside, moves the new one in, removes `com.apple.quarantine` from a new bundle, carries the person's entries,
  marks the old copy for the next start's cleaning and starts the copy in place (`open` for a bundle, the launcher for a
  Linux folder). A portable bundle carries what its `Contents/MacOS` holds that the new one does not (settings,
  profiles, avatars, the log; not the program, not a profile's `.lock`); a Linux folder carries as a Windows folder
  does. A carry that fails puts back what was carried and the old copy in its place; whatever of the person's cannot go
  back keeps the unpacked copy, which is marked `khandaq-update-kept` and never cleaned.
- **elevated** (root; Elevated): makes the folder beside the copy itself (`mkdir`, never one found there), copies the
  verified archive into a folder of `mktemp -d` that only root writes, checks its SHA-256 there against the signed
  manifest's, unpacks it (`ditto` or `tar --no-same-owner`), checks it holds a copy of Khandaq, gives it the owner of
  the copy (`chown -R` to the uid and gid of the old one), prints the process of the swap and ends. That process waits
  for Khandaq to quit (up to two hours: the quit waits for a call, a voice recording or a file transfer, section 7),
  swaps as above and removes the old copy itself, since the person may not be able to. Exit 3: the archive is not the
  signed one (`Failure::Integrity`, the download is removed); 4: no copy of Khandaq in it (`Unpack`); 5: the folder
  could not be made.
- **reopen** (the person; Elevated): waits for Khandaq and for the swap (its process, by `ps`, and the folder root
  unpacked into, which root removes), then starts the copy in place, so nothing is ever started as root.

**The question.** macOS: `osascript` runs `do shell script (item 1 of argv) with prompt (item 2 of argv) with
administrator privileges`, the line and the words as its arguments, never as AppleScript; the words are "Khandaq
wants to update to version X." in the language of the interface (`AirStrings::Text::UpdateAdminPrompt`), and macOS adds
its own line about the password. Cancel (-128) or a refused password is `Failure::Declined`: "Not installed: permission
was not given", with Update to ask again, as on Windows. Linux: `pkexec /bin/sh -c ...`; polkit's dialog has its own
words.

**The hand-over** still waits while the copy is busy (section 7): the question is asked only once nothing is busy,
and the swap waits for the quit, which waits again.

**Old copies.** A copy updates itself with the code it runs. A portable bundle older than this change still
leaves every update to the person, so it reaches the version with this change by hand once; from then on Update swaps
it. A bundle that is not portable and is the person's was already swapped. A portable Linux folder also leaves the
first one to the person. By hand, on a portable bundle: quit Khandaq, unpack the new zip, move the entries of the old
`Contents/MacOS` that the new one lacks into the new one, and only then put the new bundle in place of the old one.
Putting the new bundle in place first (Finder's Replace) loses the profile inside the old one.

## 10. Keeping the person's data

- No update path deletes or moves the profile, the history, the contacts, the settings or the keys.
- The desktop swap helpers already carry and roll back; their tests stay.
- New tests:
  - `UpdateInstaller` does not start a hand-over while busy, using fake busy signals.
  - The kept update state (seed, serial, `laterUntil`) lives apart from the profile, so a reset of
    it never touches the profile.
- Manual checks on real installs are listed in section 15.

## 11. Old desktops

- `khandaq-desktop-update.json` (`/1`) is written and signed exactly as today, by the same
  generator, from the staged artifacts. Old desktops (0.2.66 to the last release before this) keep
  updating from it.
- The `/2` desktop entries are copied from the `/1` file just written: version, file, size and
  SHA-256. So the two can never name different bytes.
- **Limits for old desktops:**
  - they ignore rollout, minimum and notes;
  - they are offered the new version as soon as its files are staged, as today.
- **New desktops:**
  - read `/2` only, never `/1`;
  - keep a `/2` serial and highest seen of their own;
  - map today's `UpdateHighestSeen/<platform>` keys to their channel once, so a downgrade is still
    refused across the switch.
- **Order:** `/2` must be live on the server before the first client release that reads it.

## 12. The release process

### 12.1 Policy

`config/updates/policy.json` is what the release manager decides, changed in the release pull request:

```json
{
  "enabled": true,
  "platforms": {
    "android": {"enabled": true, "channels": {
      "play": {"build": 10840, "kind": "regular", "rollout": 100, "remindHours": 72, "minimum": null}}},
    "ios": {"enabled": true, "channels": {
      "appstore": null,
      "testflight": {"build": 143031, "kind": "regular", "rollout": 100, "remindHours": 72, "minimum": null}}},
    "windows": {"enabled": true, "channels": {
      "installer": {"kind": "regular", "rollout": 100, "remindHours": 72, "minimum": null}, "zip": {...}}},
    "macos": {...},
    "linux": {...}
  }
}
```

- `enabled`, per platform and for everything: the switches of section 2.2.
- Per channel: `kind`, `rollout`, `remindHours` and `minimum` (`null`, or `{build | version, reason, detail?}`); the
  desktop channels may also give `minOs`. A channel that is `null` or absent has no entry.
- The phones name their `build`: the build that is to be offered. The desktop takes its version from the artifacts
  through `/1`.
- `android/direct` names the build of the APK khandaq.org publishes (section 12.6). A new build is written only from
  the APK the deploy stages (section 12.2).
- An entry is never taken away: once published, a channel stays, and `rollout: 0` pauses it.

### 12.2 Generator

`scripts/generate-update-manifest.py` writes `web/downloads/khandaq-update.json`. Its rules are in
`scripts/update_manifest.py`, which reads the manifest with the reference of `tools/updates/`, so the writer refuses
whatever a client would drop or pass over.

**Desktop channels.** Version, file, size and SHA-256 are copied from the `/1` manifest of the same deploy. `released`
is the UTC day of the `/1` serial, kept while the bytes stay the same. The notes are the titles of the changes of
`changelog/releases/*-v<version>.json` that name the desktop.

**Phone channels.** An entry whose build is the one published before is kept as published (version, day, notes);
only the policy's fields change. A new build is written only when all of this holds:

1. the policy names it, and it is the project's build: `versionCode` of `build.gradle`, `CURRENT_PROJECT_VERSION` of
   the pbxproj. Its version and `minOs` come from there too (`versionName` and `minSdk`; `MARKETING_VERSION` and the
   highest `IPHONEOS_DEPLOYMENT_TARGET`);
2. its store has it: `--store-state` (below) names it or a later build. Without that, the entry before stays as it
   is, and a channel that had none gets none; the generator says so.

`released` is the day the store state was taken.

**The channel android/direct** (SYS-07, 14.12.2026). Its store is khandaq.org itself. A new build is written only when
the deploy publishes its APK: `deploy-site.sh` passes `--direct-apk` once it has staged one, the generator checks it
again with `scripts/site_apk.py` (section 12.6), and the APK's versionCode is the policy's build and the project's.
`released` is the day of the deploy; the notes are the Play notes of the versionCode, as for `android/play`. A deploy
that stages an APK the policy does not offer, or offers at another build, stops: an APK the apps are not offered is a
release half done. Without an APK the entry before stays as it is.

**Store state.** `scripts/update-store-state.py --out FILE`, on the release machine, which has the Play service
account and the App Store Connect key of `play-api.py` and `distribute-testflight.py`. It only reads (the Play edit it
opens is deleted without a commit):

```json
{"checked": "2026-12-03T10:00:00Z",
 "android": {"play": {"build": 10840, "status": "inProgress", "userFraction": 0.2}},
 "ios": {"appstore": {"build": 143006, "version": "1.4.31"}, "testflight": {"build": 143031}}}
```

- `play`: the highest versionCode of the production track whose release is `completed` or `inProgress` (a staged
  release, with its `userFraction`); `halted` and `draft` are not live.
- `appstore`: the build of the App Store version `READY_FOR_SALE`. A phased release limits only automatic updates;
  anyone can update by hand from the page. Without the key the App Store is asked by Apple's public lookup
  (`https://itunes.apple.com/lookup?id=6778094710`), which gives the version on sale but no build: an App Store version
  has one build, so when it is the project's `MARKETING_VERSION` the build is the project's `CURRENT_PROJECT_VERSION`,
  and otherwise there is no `appstore` entry. With the key, App Store Connect and the lookup must name the same
  version, or the entry is left out (07.12.2026).
- `testflight`: the highest build that is `VALID` and not expired in the group "Khandaq Alpha".
- The generator refuses a store state older than a day, or ahead of its clock.

**Minimum.** A new or changed `minimum` is written only with `--allow-minimum <platform>/<channel>`: it blocks every
copy below it. A minimum already published needs nothing more.

**Serial.** Unchanged content keeps its serial, bytes and signature. Changed content gets the UTC time in seconds,
and at least one more than the serial before, and its old `.sig` is removed. The file's mtime is set to its serial
(section 6).

**Modes:**

- `--check` (every pull request): the policy is one the generator takes; each phone build it names is the one the
  committed manifest offers or the project's build, and not below the one offered (what the generator refuses
  whatever the stores say); a committed manifest is in the writer's form, read whole by the apps, and names the
  bytes `/1` names.
- `--against-live FILE`: publishing would take nothing back from the live file: not its serial, no channel, no
  version or build (`against_live`). The same serial must be the same bytes. The switches may change.
- `--self-test`: every rule above on a fake checkout.

### 12.3 What's new (sources; no second copy)

| Channel | Source | Languages | Rule |
|---|---|---|---|
| android/play | `khandaq-android-trifa/scripts/release-notes/<versionCode>.json` (the Play notes) | `en-US` → `en`, `ru-RU` → `ru`, `ar` → `ar`, `zh-CN` → `zh-Hans` | The file of exactly that versionCode. |
| ios/appstore | `khandaq-ios/scripts/appstore-metadata.json`, `locales[*].whatsNew` | `en-US`, `ru`, `ar-SA` → `ar`, `zh-Hans` | Only when `versionString` is the entry's version; otherwise no notes. |
| ios/testflight | `khandaq-ios/scripts/testflight-notes/<build>.json` | the same | The What to Test text written for each TestFlight build. The first line is dropped when it is a heading ("What to test in 143031:"), and the text ends before the next heading ("How to check:"). A heading is a line that ends with a colon and does not start like a list item. |
| desktop channels | `changelog/releases/*-v<version>.json` | `en` | The `title` of each change whose `platforms` has `desktop`, one line each, `- ` before it. |

Every text is cut at its last whole line within 500 UTF-16 units, or at the last whole sentence of its first line
when no line fits (`shorten`). A text with a control character other than a line break stops the generator.

The TestFlight file has the form the release kit already uses for What to Test (`whats-new-<build>.json`), keyed by
App Store Connect locale:

```json
{"en-US": "What to test in 143031:\n- ...\nHow to check:\n1. ...", "ru": "Что проверить в 143031:\n- ...\nКак проверить:\n1. ..."}
```

From the next release, `ar` and `zh-Hans` (`ar`, `zh-CN` in Play) are written into these same files, which serve the
store and the app at once.

### 12.4 Signing

- `sign-desktop-artifacts.sh` signs `khandaq-update.json` in the namespace `khandaq-update` (`namespace_for`), with
  the release key on the release machine only.
- The script never makes a key, and refuses a key that is not the published one unless `--rotate` is given
  (DESKTOP-SIGNING.md, section 1). `check-signing-refuses-untrusted.py` holds both, and that the three namespaces
  never cross.

### 12.5 Deploy, and the server

`deploy-site.sh`, on every deploy:

0. stages the APK of khandaq.org (section 12.6) before it lists or signs anything;
1. writes `/2` after `/1` (`KHANDAQ_STORE_STATE=<file>` passes the store state; `KHANDAQ_ALLOW_MINIMUM="android/play
   ..."` acknowledges a new minimum; `--direct-apk` names the APK staged);
2. `--check`, then `--against-live` with the live file copied over ssh. It goes up when it differs from the live one
   and takes nothing back. When the live one is newer and this run changed nothing, the live one stays; when this
   run wrote one that would take something back, the deploy stops;
3. signs, with the other files;
4. uploads it after `/1`, the signature first, each renamed into place, with its mtime set to the serial;
5. leaves it out of `SHA256SUMS.txt` and never fetches it from the server.

`verify-site-deploy.py` then checks over public HTTPS: the signature verifies with `allowed_signers` of this
repository in the namespace `khandaq-update`, a flipped bit does not, the apps read it whole, the desktop entries
name the bytes `/1` names, there is no `ETag`, `Last-Modified` is the serial, and `If-Modified-Since` of the serial
gets 304.

The server needs the two exact locations in `infra/nginx/khandaq-static-site.locations.conf`
(`if_modified_since before; etag off; Cache-Control: no-cache`), which the deploy installs. The lead applies them,
under the deploy lock. `/2` must be live before the first client release that reads it (section 11).

**A release, in order:**

1. The release pull request changes `config/updates/policy.json` (and the notes sources).
2. Before a build of Android goes to a store: its commit passes `./gradlew :app:testOldAndroid`, and its APK
   `python3 tools/old-android/scan_apk.py <APK>` ([BUILDING.md](BUILDING.md), Older versions of Android).
3. Once the stores have the builds: `scripts/update-store-state.py --out /tmp/store-state.json`.
4. Once Google Play has processed the bundle: its universal APK of the build, signed with the Play App Signing key, as
   `dist/android/khandaq-android.apk` (or `KHANDAQ_ANDROID_APK=<file>`); section 12.6.
5. `KHANDAQ_STORE_STATE=/tmp/store-state.json scripts/deploy-site.sh`.
6. The manifest and its signature are committed with the other `.sig` files (`khandaq-android.apk.sig` among them) in
   the post-release site pull request.
7. Once the deploy is done and the release's files are on GitHub: `python3 scripts/published_apks.py` (section 12.6).
   It exits 1 when the APK on khandaq.org, or an APK of any release on GitHub, is signed otherwise than by the Play
   App Signing key alone, or cannot be read.

### 12.6 The APK on khandaq.org (SYS-07, 14.12.2026)

The owner (14.12.2026, inbox #144): khandaq.org publishes an APK from 0.2.111, for phones without Google services, and
a copy installed from it updates from the site, on `android/direct`. In July (KHQ-01) the site had stopped publishing
one: the build script could fall back to the debug keystore, whose password is public, or leave an unsigned "release",
and the deploy published whatever stood in `dist/android`.

- **The file** is `downloads/khandaq-android.apk`, one name replaced at each release: the universal APK Google Play makes
  of the release's bundle (the API's `generatedApks`, the release kit's `play-generated.mjs --download`), signed with the
  Play App Signing key, the first certificate of `assetlinks.json`. Google Play signs every copy it installs with that
  key, so the APK installs over a copy from Google Play and Google Play updates a copy from here, each keeping the
  profile. Google Play's automatic protection was turned off on 14.12.2026 (the owner): with it, every APK Play made of
  0.2.100 to 0.2.110 carried a license check (pairip) that stops the app on a phone without Google Play (inbox #63).
  The upload key's APK was not taken: it installs over no copy from Google Play, nor Play over it, and it would have
  made the upload key, which Play can replace, the one key of every copy from the site.
- **The guard**, `scripts/site_apk.py`, decides whatever made the file. It reads the signers from the APK Signing Block
  (v2, v3 and v3.1) and lets the APK through only when apksigner verifies it; it is signed with APK Signature Scheme v2
  or v3 by exactly one signer, whose certificate is the Play App Signing certificate (never `CN=Android Debug`, never
  another key); no trace of the automatic protection is in it (`com.pairip.*` and `CHECK_LICENSE` in its manifest, a
  pairip library among its files, and from 20.12.2026 its classes in the code of any dex, `Lcom/pairip/...;` or
  `com.pairip...`, which a clean manifest does not rule out); it is not debuggable; and it is `com.khandaq.messenger`
  at the versionCode and versionName of `app/build.gradle`.
- **The signatures.** Android checks the APK's own signature at every install. The release key signs it as it signs the
  desktop files (`khandaq-android.apk.sig`, namespace `khandaq-release`), and `SHA256SUMS.txt` lists both: the way to
  check the file on a computer before it goes to a phone.
- **The deploy** stages `KHANDAQ_ANDROID_APK`, else `dist/android/khandaq-android.apk` (`stage_site_apk`). A file that
  is there and fails the guard stops the deploy with nothing changed; with no file the live APK stays, fetched with its
  signature and never signed again (section 12.4). On the server the APK is held to `SHA256SUMS.txt` with the other
  downloads and renamed into place before `/2`, which may offer it. The server no longer deletes `khandaq-android.apk`;
  it still deletes the names of before July, `khandaq-release.apk` and `SHA256SUMS.android.txt`.
  `verify-site-deploy.py` then wants the APK served as `application/vnd.android.package-archive` whenever `/2` offers
  `android/direct`.
- **The channel.** A copy is on `direct` when anything but Google Play installed it and the Play App Signing certificate
  is its signing certificate or one before it in its rotation history (`UpdateFlow.channelFor`;
  `UpdateCheck.PLAY_SIGNING_CERTIFICATE`, held to `site_apk.CERTIFICATE` by `check-desktop-update-key.py`). A copy signed
  with another key has no channel. Copies older than 0.2.111 have no such rule: every one Google Play did not install is
  on `direct`, so a tester's APK of 0.2.110 or before is offered a version that will not install over it (main,
  14.12.2026: a few testers, who are told).
- **What a person sees.** The APK opened over a copy from Google Play: Android asks whether to update the app, and the
  profile stays. Over a copy from khandaq.org: the same. Over a tester's APK, or a copy of another key: Android refuses
  ("App not installed"), and the person keeps the copy they have. Google Play offers its updates to a copy from
  khandaq.org as to its own. The first install from a browser asks once to allow installs from that browser. Without
  Google services no push wakes the app: messages arrive while its connection runs in the background (SYS-04).
- **What is published** (01.01.2027). The guard decides before a deploy; `scripts/published_apks.py` reads, after a
  release, the signers of the APK on khandaq.org and of every APK of every release on GitHub (the API's list, a
  hundred releases a page). Of each it reads the APK Signing Block as the guard reads a file on disk
  (`site_apk.signing_block_of`), by range requests from one byte to another: a few dozen kilobytes of each file,
  never the whole of it, and never a range counted from the end, which GitHub's host of release files refuses. It
  holds the signers to the guard's rule (`site_apk.signer_refusals`: v2 or v3, one signer in each block, the Play App
  Signing certificate alone) and exits 1 when an APK is signed otherwise or cannot be read, or when the list of
  releases does not come; it writes nothing. On 01.01.2027 it read the APK on khandaq.org and the 17 on GitHub, of
  0.2.100 to 0.2.119: each signed v2 and v3 by the Play App Signing certificate alone.
- **Tests.** `scripts/check-site-apk-guard.py` (real APKs made and signed for the run, the deploy's step in a scratch
  checkout, build-android-trifa.sh with a stand-in gradle), `site_apk.py --self-test`, the generator's self-test
  (section 12.2), `check-deploy-checksums.py` with the APK among the downloads, and `published_apks.py --self-test`
  (APKs served from the machine that runs it as khandaq.org and GitHub serve them, and real ones signed for the run
  where the Android SDK is).

## 13. Android in-app updates (Play Core)

**Decision (owner, 3 December 2026): yes.** `com.google.android.play:app-update` 2.1.0 from Google Maven, about
196 KB, with its `com.google.android.play:core-common`. `play-services-basement` and `play-services-tasks` are in
the app already, through Firebase. The version is pinned exactly; nothing else may come with it, and the sha256 of
both artifacts go into the project's dependency verification, if it has one.

**What it gives.**

- Play's own view of this device: `AppUpdateManager.getAppUpdateInfo()` says `UPDATE_AVAILABLE` only when Play would
  install a newer build here now. That covers Play's staged rollout, device targeting and country.
- An update without leaving the app: the flexible flow downloads in the background while the person keeps chatting,
  then `completeUpdate()` restarts into the new version. The immediate flow is Play's full-screen flow.
- No network from our process for it: it is an IPC to the Play Store app.

**How the app uses it** (the `PlayAvailability` seam):

- Only on the `play` channel. The question is asked once a check has a `play` entry above the running build, with a
  timeout of 10 s.
- `store = available` when `updateAvailability()` is `UPDATE_AVAILABLE`, `availableVersionCode()` is at least the
  entry's build, and the flow the action needs is allowed (`isUpdateTypeAllowed`: flexible for `prompt`, immediate
  for `required`).
- `store = not-available` when it is `UPDATE_NOT_AVAILABLE`, or available with a lower versionCode than the entry's.
- `store = unknown` on anything else: no Play Store, an error, the timeout, `UNKNOWN`. Then the manifest decides
  alone (fail-open).
- `decide` (section 7) takes `store`. The window is ours in every case: our notes, our type, our Later. Update then
  starts Play's flexible flow (`prompt`) or immediate flow (`required`) when Play said available, and otherwise opens
  the Play page (section 9).
- The flexible flow's restart (`completeUpdate`) waits until nothing is busy, as the desktop's hand-over does.
- When the immediate flow fails or is cancelled for `required`, our required screen stays, with the Play page and
  Continue for now (section 4).

**Limits.** It needs an install from Play and the Play Store app. Testing needs internal app sharing or a test track;
the emulator and the device are the lead's.

## 14. Vectors (`tools/updates/`)

| File | What |
|---|---|
| `update_reference.py` | The reference, standard library only: `parse_version`, `parse_build`, `compare`, `parse_os`, `read_manifest` (what a client keeps of a verified file), `serial_ok`, `bucket`, `notes_language`, `pick_notes`, `fresh`, `decide`, `later_until`, and the SSHSIG rules (`dearmor`, `sshsig_fields`, `signed_data`, `verify_sshsig`). The release scripts import it. |
| `build_update_vectors.py` | Writes `update_vectors.json` from the reference, and only when every case also gives the answer written by hand in it. `--check` in CI. |
| `update_vectors.json` | `versions`, `badVersions`, `builds`, `buildPairs`, `serials`, `systems`, `manifests`, `seeds`, `buckets`, `notes`, `decide`, `later`. |
| `build_sshsig_vectors.py` | Makes a throwaway Ed25519 key with `ssh-keygen`, signs, writes `sshsig_vectors.json` and deletes the key. `--check` verifies every case again (ssh-keygen does the arithmetic). |
| `sshsig_vectors.json` | `publicKey` (the throwaway key, never the release key: `check-desktop-update-key.py`) and 25 cases `{name, message (base64), signature, namespace, valid}`. |

**Reading `update_vectors.json`.**

- `manifests[*]`: `text` is the file as served; `expect` is `null` when a client refuses it whole. Otherwise
  `serial`, `enabled`, `platforms` (each platform's switch), `dropped` (entries, or whole platforms, a client drops),
  `kept` (every entry kept) and `channels`: every field of each entry this case changed, as `summary` spells it
  (`axis` as text, `minOs` as `N.N.N` or the API level, `notes` as the sorted languages kept, `minimum` as
  `{axis, reason, detail}`). For the cases named "every platform…" and "the base of…", `channels` holds every entry.
- `decide[*]`: the inputs of section 7 (`running`, `os` and `highestSeen` as text, as the clients have them; `seed`
  names one of `seeds`; `laterUntil` is keyed by the axis as text) and `expect`: `{action, kind, reason, why}`.
- `buckets[*]`: the bucket of a seed for a platform, channel and axis.
- `notes[*]`: the language a client picks from `notes` for an interface `language`, and the text.

**Runners**, one per client, reading the files from `tools/updates/` (iOS bundles a copy and checks that it is the
same bytes, as `KhandaqLinkVectorTests` does):

- desktop: `test/net/updatepolicy_test.cpp` and `test/net/sshsig_test.cpp`;
- Android: `UpdateVectorsTest`, `SshSigTest` (JUnit, JDK Ed25519 in the JVM);
- iOS: `UpdateVectorsTests`, `SshSigTests`.

## 15. Test plan

**Automatic, on each client.**

- All vectors (section 14).
- Each test is first seen red: written before the code it tests.
- **Check:**
  - an HTTP stub (`127.0.0.1`) answers 200, 304, 404, 500, a redirect, a timeout, an oversized
    body or a bad signature;
  - exactly one request on 304, two on 200;
  - no request while offline or with an unusable proxy;
  - the headers are exactly those of section 6: no cookie, no `If-None-Match`, and
    `If-Modified-Since` equal to the cached serial.
- **Fail open:** for each case of section 4, no required screen and the app works.
- **Busy:** with a fake call, recording or transfer the window does not show, the update action is
  disabled, and the desktop does not hand over. When busy ends, the window comes (phones) or the
  hand-over goes on (desktop).
- **Later and repeat:** with an injected clock, Later hides the window until the interval ends; a
  new version shows at once; a clock moved back cannot hide it for ever.
- **Rollout:** buckets from the vectors; raising the percentage only adds people.
- **Persistence:** seed, serial, highest seen and `laterUntil` survive a restart. The cached file
  is verified again at start, and a tampered cache is dropped.
- **Play Core** (Android): with a fake `AppUpdateManager` (Play Core's `FakeAppUpdateManager`), each answer maps
  to `available`, `not-available` or `unknown` as in section 13; the flexible restart waits for busy; a failed
  immediate flow leaves the required screen with the Play page.
- **Generator:** `--self-test` covers every refusal of section 12.2, against-live, the copy of the desktop entries
  from `/1`, the store state and the rollout of a staged Play release, and `android/direct` from the APK a deploy
  publishes.
- **The APK of the site** (section 12.6): `check-site-apk-guard.py` and `site_apk.py --self-test`; on Android,
  `UpdateChannelTest` for the channel of a copy by its installer and its certificate.
- **Signing script:** the cases of D9, and that no signature crosses the three namespaces.

**Mutants** (each must turn a test red; run by hand and noted in the PR):

1. Compare the axis as a string, or only major and minor.
2. Skip the signature, or accept any namespace.
3. Let a stale or unverified manifest raise required.
4. Ignore busy in `decide` and in the desktop hand-over.
5. Ignore `enabled: false`.
6. Bucket without the per-release salt.
7. Take Play's `not-available` as `unknown` (Android).

**By hand** (section "Practical testing" of PARITY; nothing installs on this Mac):

- **Desktop, in a Linux X container** (`kq-e4bf-linux-x:0112`), with a QA build (`UPDATE_CHECK_QA`),
  a throwaway key and a fake `/2` on `127.0.0.1`:
  - the window in light and dark, in en, ru, ar and zh-Hans;
  - Later;
  - required with Continue after a failed download;
  - the portable swap, with the profile still there afterwards.
- **Windows and macOS hand-over:** by the lead on the machines it chooses. Not on this Mac.
- **Android unit tests only.** The emulator is used only with the lead's permission; the Play page,
  Play Core's flexible and immediate flows (internal app sharing or a test track) and a real device are the lead's.
- **iOS simulator 24E578AA:**
  - the window, the required screen and the TestFlight versus App Store choice, with injected
    receipt kinds;
  - opening the store is not possible in the simulator and is the lead's to check on a device.
- **Energy and speed:** a 24 h count of requests (at most one a day plus the manual ones); start
  time with the check on and off (no difference, the check comes 60 s later); no background tasks
  (`adb shell dumpsys jobscheduler`, by the lead).

## 16. Commits

Each commit is on its own branch from fresh origin/master and changes the PARITY row SYS-02 for its
platforms.

1. Scripts: the signing script refuses a missing or foreign key (D9), with tests. Merged (#564).
2. Contract: this file; `tools/updates/` (reference, vectors, signature vectors); `config/updates/policy.json`;
   `scripts/update_manifest.py`, `generate-update-manifest.py`, `update-store-state.py`; `deploy-site.sh`,
   `verify-site-deploy.py`, `check-desktop-update-key.py`, `check-deploy-checksums.py`, the signer's namespace; the
   nginx locations; CI.
3. Desktop: `/2` reading, `decide`, the window, the required overlay, Later, busy and the hand-over fix, `pkexec`
   for the `.deb`, and the new strings in the `.ts` files.
4. Android: `SshSig`, the check, `decide`, Play Core behind `PlayAvailability` (section 13), the sheet, the
   required screen, the About rows, the busy hooks, and strings in `values`, `-ru`, `-ar`, `-zh-rCN`.
5. iOS: the same without Play Core, the App Store and TestFlight by receipt, and strings in `en`, `ru`, `ar`, `zh`.
6. SYS-07 (14.12.2026): the APK on khandaq.org (section 12.6): its guard and deploy, `android/direct` in the generator,
   the channel of a copy by its certificate on Android, and the pages in every language of the site.

Clients land after commit 2. On the server, `/2` goes live before the first client release that
reads it (section 11).

## 17. Answers (lead, 3 December 2026)

- **Q1. Required:** a screen over the app, as in section 4, with every fail-open condition.
- **Q2. Play Core:** first "not now, keep the `PlayAvailability` seam"; then the owner said yes (D8, section 13):
  `app-update` 2.1.0, flexible for regular and important, immediate for required, our screen and the Play page when
  Play cannot answer. The manifest stays the source of the notes and the type.
- **Q3. Languages and TestFlight:** yes.
  - `ar` and `zh-Hans` go into the Play notes and the App Store `whatsNew` from the next release.
  - TestFlight notes come from `khandaq-ios/scripts/testflight-notes/<build>.json` (section 12.3).
- **Q4. Linux `.deb`:** `pkexec` after the person's yes. Without pkexec or a polkit agent,
  today's command to copy. The file is checked as today before pkexec (section 9).
- **Q5. Manual check:** it ignores rollout. Store entries appear only once the version is live in the store, so a
  manual check never sends anyone to an empty store page.
