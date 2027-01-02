# Lock and spaces (task 18)

How Khandaq locks itself with a PIN, a password or the system's biometrics, and how a second, separate space lives
behind a second PIN on the same lock screen, on Android, iOS, macOS, Windows and Linux.

Status: **contract, 3 December 2026.** The lead decided forks F1 to F14 the same day (section 19); what still waits
for the owner is listed there too. Nothing in it is built yet. It rests on the internal audit of 3 December. Where
the clients stand is rows SEC-01 and SEC-03 to SEC-07 of [PARITY.md](PARITY.md) (section 18).

## 0. Decisions in one screen

| # | Decision | Rule |
|---|---|---|
| D1 | What a space is | A separate Tox profile: its own keypair, savedata, database, files, settings, caches, push identity and data key. The main space is the profile that exists today, left where it is. |
| D2 | Two spaces in one account | Not built. One Tox account has one key, one presence, one savedata and one push address; a split cannot be isolated at those levels, and the owner's condition is isolation at every level (3.2, F3). |
| D3 | What runs | One live space at a time. The main space is the resting space: it runs as it does today whenever the second space is not open. The second space runs only while it is open, and is **offline when locked**: its contacts' messages wait on their devices, and on the phones its push wakes show by its own notification level (4, F1, F2). |
| D4 | Lock vault | One small file per device, always the same size: two unlock slots, two recovery slots. A PIN opens at most one slot, and every attempt does the same work (5.4, 5.5). |
| D5 | Key derivation | Argon2id v1.3 (libsodium `crypto_pwhash`), 64 MiB, 3 passes, then one step per guess in the device's key store. No PBKDF2 fallback (5.2, 5.3, F4). |
| D6 | Main space protection | Level 1 by default: the lock guards the screen and the data key stays bound to the device, so Khandaq starts and receives after a restart as it does now. Level 2 by the person's choice: the data key opens only with the PIN. The second space is always level 2 (5.6, F5). |
| D7 | Input | One format per device: 4 digits, 6 digits or a password. 6 digits for a new lock (7.2). |
| D8 | Wrong tries | No delay for 4, then 30 s rising to 1 h, and a 24-hour budget. Erasing after 10 only if the person turned it on (6). |
| D9 | Biometrics | The system's own, bound to a key in the device's key store; Khandaq keeps no biometric data. They open the main space by default; the second space can take them instead ("Unlock this space with biometrics"), one space at a time, after a warning. The lock screen looks the same whichever space they open (9.1, F6). |
| D10 | Notifications | Four levels per space: off, no text, no sender name (the text without the name), normal. The second space starts at off (9.2, F9). |
| D11 | Push | Each space has its own push identity. No push address given to contacts carries the device token: every space of every client moves to relay route ids, in stages; the second space registers push only through them (10, F10). |
| D12 | Forgotten PIN | The profile password (main space), a recovery key per space, or Erase everything. Nothing on the lock screen names a space (11, F8). |
| D13 | Moving chats | No move. A contact re-added from the other space learns that both IDs are yours (12). |
| D14 | A second space from the main one | At most one. Creating one, turning the lock off or changing the input format erases any earlier second space, and the warning says what is erased every time, whether a second space exists or not (13.3, F11). Forgot PIN erases none: the space it opens takes its new PIN and key, and the other's slots stay (11). |
| D15 | Existing users | Opt-in. An existing PIN moves into the vault at its first unlock after the update, with its length and interval (14). |
| D16 | One rule, three ports | A reference and vectors in `tools/spaces/`, as `tools/updates/` (15). |
| D17 | Switching on Android | An automatic process restart that the person sees as a short transition; nobody is asked to restart the app. A switch in one process waits for a re-entrant TRIfA core, a project of its own (3.3, F14). |
| D18 | Files of the second space | Encrypted on every client: IOCipher on Android, under the space's key on iOS and the desktop (3.1, F12). |
| D19 | The same lock on every client | The same input formats, delays and auto-lock intervals, and 1 minute for a lock turned on for the first time; biometrics through each system's own API; the desktop gets the PIN lock the phones have. The lock lives in Settings > Privacy > Lock; Block screenshots (SEC-02) belongs to this task (9.1, 9.7, 13, F15, F16). |

## 1. Words

| Word | Meaning |
|---|---|
| Space | One Tox profile with everything that belongs to it (3.1). |
| Main space | The profile the device had before task 18, or the first one made. Always slot 0. |
| Second space | The other profile, behind its own PIN. Slot 1. At most one per device. |
| Live space | The space whose toxcore runs. Never more than one. |
| Open | A space is open while it is live and unlocked, and for its auto-lock interval after the app leaves the screen. |
| Lock vault | The file of section 5.4. |
| Space key (`SK`) | 32 random bytes per space, kept only inside its slots. |
| Profile secret | What opens a profile on its client today: Android's database key string, iOS's password or device key, the desktop's profile password. |
| Binding | The per-guess step in the device's key store (5.3). |
| Level | 1: the lock guards the screen; 2: the lock also guards the profile secret (5.6). |

## 2. Starting point

- Today's PIN on the phones (4 digits) guards the screen only; the data keys do not depend on it. The desktop has no
  lock.
- iOS and the desktop already keep several profiles, one at a time; Android one. No client runs two toxcores.
- Today's push address carries the device's push token, so two profiles on one phone would share it.

Phase S1 of this contract builds the lock of sections 5 to 7 on all clients; phase S2 adds the second space (17).

## 3. The model

### 3.1 A space is a profile

| Belongs to a space | Android | iOS | Desktop |
|---|---|---|---|
| Keypair, savedata | Main: `files/savedata.tox`. Second: `files/spaces/<id>/savedata.tox`. | Main: `Documents/saves/<folder>/save.tox`. Second: `Library/Application Support/spaces/<id>/`, outside the folder the sign-in screen lists, excluded from backup, file protection `CompleteUnlessOpen` (open files stay usable while the device locks; nothing new becomes readable then). | Main: `<name>.tox`. Second: `spaces/<id>/` in the settings folder. |
| Database | Main: `app_dbs/main.db`. Second: `files/spaces/<id>/dbs/main.db`. SQLCipher. | Realm in the profile folder, encrypted. | `<name>.db`; the second space's in its folder. SQLCipher; always encrypted for the second space, which always has a secret. |
| Files, media, avatars | IOCipher container, one per space. | The second space's files, voice notes and saved items in its own folder, encrypted under its key (F12). | The second space keeps files, voice notes, pasted images and avatars in its folder, encrypted with its profile key as avatars are; nothing goes to `~/Downloads` by itself. |
| Settings, themes, privacy | Main: default `SharedPreferences`. Second: a `SharedPreferences` backed by its own database, so nothing of it is in a plain XML file. | The Realm settings object; every setting of the space kept in `UserDefaults` moves into the profile. | `<name>.ini`, encrypted with the profile key. |
| Caches, temporary files | `cacheDir/spaces/<id>`, `tmpdir/<id>`; emptied when the space closes. | `tmp/spaces/<id>`; emptied when the space closes. | Memory; temporary copies in the space's folder, removed when it closes. |
| Push identity | Its own `M`, relay capability and route id (10). | Same. | None. |
| Search, call log, unread counts | In its own database. | Same. | Same. |
| Profile secret | Main: as today. Second: random, only under `SK`. | Main: as today. Second: random, only under `SK`. | Main: as today. Second: random, only under `SK`. |

The space id is 16 random bytes, written as 32 lowercase hex characters in paths. Nothing derived from a name or a
Tox ID appears in a path, a preference key, a log line or a notification channel.

iOS (I8, 8 December 2026, behind `LockSession.spaces`, off until the whole of S2 on iOS is used by hand): what the main
space keeps in `UserDefaults`, and what objcTox keeps of a profile in `UserDefaults` and the Keychain, goes for the
second space into `settings.bin` in its folder, a property list sealed with XChaCha20-Poly1305 under
HKDF(`SK`, "khandaq space settings v1"), rather than into the Realm settings object: the settings are read on any
thread and before the database opens (the Tox options). Its files are sealed under HKDF(`SK`, "khandaq space files
v1") in chunks of 64 KiB (`KHQFILE1`, objcTox's `OCTSpaceFiles`), each chunk readable by itself. What only shows a
file reads it in memory: a photo and its preview from its bytes, a voice note or an audio file from its bytes, a video
or a circle through a resource loader (`SpaceAssetLoader`) that opens the chunks the player asks for. A plain copy on
the disk is made only for what takes a file, when the person opens or shares that very file (QuickLook, the share
sheet, another app), with the file protection Complete, in `tmp/spaces/<id>`, and removed when that viewer goes; a
file sent from the space is read from a copy for its transfer (CompleteUnlessOpen, so that it goes on while the phone
locks), and a forwarded one is written plain for its send only. Every copy goes when the space closes, and the
temporary folder at a start after the app ended with it open. The risk left: while such a viewer or transfer is open,
a plain copy of that file is on the disk; Complete makes a viewer's copy unreadable while the phone is locked, and iOS
erases each file's own key with the file when it goes. What is left plain in the folder is sealed as the space opens
and closes, but the files of their own encryption (the save, the database, `key.bin`, the settings) and, beside the
database, what is kept with its history ([KEEP-HISTORY.md](KEEP-HISTORY.md), 01.01.2027: its copies, which the key
of the database keeps, and the counts and marks beside them), which a start reads as it was written.

How the desktop keeps the second space's files (D9, 8 December 2026): while the space is open, what its window writes
and reads (files that came by themselves, voice notes, video messages, pasted pictures, the files of its groups, the
copies of Saved Messages, the photos of chat backgrounds) is in the plain folder `open/` of the space, where every
reader finds it as before; nothing of it goes to the Downloads or the app's own folders. Each file there is kept in
`store/`, encrypted with the profile's key as the avatars are, in chunks of 1 MiB (each with its index and a mark on
the last, so that a chunk changed, moved or missing opens nothing), under a random name, with an encrypted list of
their paths: a file is sealed once it stood still between two passes a minute apart, every file when the space
closes, and then `open/` is removed. The next opening brings them back from `store/`. Whatever stops the app with the
space open, the next start removes `open/` before anything else: no plain copy outlives the session that made it, and
a file not yet sealed then (one that came in the last minute) is lost with it.

An account per space: making the second space offers a new Tox ID or the import of a profile file (PRF-01). An import
whose public key is the main space's is refused. The reverse (importing the second space's file into the main one)
cannot be checked without the second space's PIN and is not refused.

### 3.2 Two spaces in one account

Asked for: one account whose chats are split between two spaces. It does not isolate, at any of these levels:

1. **Identity.** A Tox account is one keypair. Every contact in either half sees the same public key, name, avatar,
   status message, typing and read receipts.
2. **Presence.** toxcore is online or not as a whole. A contact in the hidden half sees the account online exactly
   when the visible half does, and cannot be told otherwise without being told something false by the protocol.
3. **Storage.** One savedata holds every friend and every group, and toxcore reads and writes it whole. Whoever opens
   the visible half holds the savedata and can export it (PRF-01): the hidden friends are in it.
4. **Keys.** The secret key that decrypts the hidden half's traffic is the visible half's secret key. Nothing can be
   locked away from someone who has it.
5. **Groups.** A group sees one public key per member, the same in groups of both halves.
6. **Push and calls.** One push address per account; every call rings the one toxcore, which has to be decrypted and
   running to know whose call it is.

7. **Notifications and the call log.** The one toxcore decrypts every message and every call before anything can
   decide which half it belongs to, so a hidden contact's message is in the open half's memory and its database
   writer before it is hidden.

The owner's condition for a split is isolation at every level. None of the seven levels can give it, so it is **not
built** (F3). What remains possible is a folder of hidden chats inside one account: a different feature, with smaller
promises (it hides from a glance, not from whoever holds the open half), not part of task 18.

### 3.3 One live space at a time

| From | Event | To |
|---|---|---|
| Main open | Lock (manual, interval, screen off) | Main locked: main keeps running (level 1, or level 2 after its first unlock). |
| Main locked | Main PIN or biometrics | Main open. |
| Main locked | Second space PIN | Main stops; the second space starts and opens. |
| Second open | Lock (manual, interval, screen off), process death, reboot | The second space stops and its keys are dropped; main starts again, locked. |
| Any | Cold start (boot, push wake, launch) | Main, locked if the lock is on. The second space never starts by itself. |

What a switch costs on each client:

- **Android.** One profile per process; `manually_log_out` says a race-free re-login in the same process is
  a fix of its own (`MainActivity.java:2938-2950`). A switch therefore **ends the process** and starts a new one that
  loads only the chosen space: about the time of a cold start today (1 to 3 s, to be measured). The restart is
  automatic: the lock screen's transition covers it (the window keeps the lock ground, the new process opens straight
  into the space), and nobody is asked to restart the app. The space key crosses the restart in a handoff file
  wrapped by a single-use Keystore key; the new process reads it within 30 s, deletes the file and the key, and
  refuses anything older. Locking the second space ends its process, which is also the most complete wipe of its
  memory there is. In the second space My profile has no Log out or Delete profile, More no Log out and Settings no
  Profile transfer (S2, 26 December 2026), as on iOS and the desktop: the space is left by its lock, Lock beside your
  photo in Chats among the ways, and erased by Delete this space in Settings > Privacy > Lock; Password and PIN there
  opens that Lock page.

  **Limitation (F14).** A switch inside one process needs the TRIfA core (its statics, `tox_global`, the service)
  made re-entrant: a project of its own, weeks of work, not part of task 18. Until then an Android switch costs a
  process start, and anything the process held (a call, a transfer in progress) ends with it; the switch asks first
  when a call or a transfer is running.
- **iOS.** The OCTManager and the coordinators of the live space are torn down, as Log out does, and the other's are
  made; no restart. The app-wide singletons get a reset that runs on every switch. Done in I9 (8 December 2026, behind
  `LockSession.spaces`): `AppCoordinator.openSecondSpace` and `closeSecondSpace`, `SpaceSingletons.reset`; the lock's
  cover stays over the app until the space that opens has its first screen. A main space's rewrite of the vault keeps
  the other space's slots as they are: it cannot seal them again without the other PIN, and keeping them whatever they
  hold changes the file the same way whether a second space is there or not. The cover goes with the lock of the
  space that asked for the switch, once the app's window holds the placeholder. In the second space Settings has no
  Profile transfer and You no password, Log out or Delete profile, and a Tox save opened in the app is not offered as a
  profile (`OpenSpace.offersProfileActions`): its file would carry its contacts out of the space, it is left by its
  lock and erased by Delete this space, and a Log out or an import there would change what the main space keeps on
  the device (its stored password, "logged out by user").
- **Desktop.** The `Nexus::showLogin` path (delete the window and the Profile, which destroys Core), then the other
  profile is loaded, without the sign-in screen and without a restart. `Settings::unloadPersonal` clears everything it
  held.
  How the desktop does it (D7, D8, 8 December 2026): the second space's profile is named `spaces/<id>/space`, a path
  under the settings folder, so every file a profile keeps beside its save lands in the space's folder and the list of
  profiles, which reads the settings folder alone, never shows it; it is never the current profile and never in the
  system's credential store, and a new ID there starts without a name, not one made of that path. While it is live the
  log takes no line and the global settings, which the main space reads, are not written: a setting of the computer
  changed there lasts until it closes. Its PIN or its recovery key at the lock screen (or at the start lock of a
  profile at level 2) ends the main space and opens it; locking it, by hand, by its interval, by the screen or by
  sleep, ends it, reads the global settings again and starts the main space as a start of the app does (by itself
  where it may, else the sign-in window), its window at the lock screen. A switch ends what the main space was doing,
  a call or a transfer included, without a question: the lock screen asks nothing that would tell that a space opens.
  In the second space there is no Log out (it locks instead), no profile password or file (its password is random,
  under its `SK`), no Delete profile (Delete this space is in Settings > Privacy > Lock) and no Profile transfer; the
  tray, the dock and the taskbar tell of the main space only (9.3). A new PIN or recovery key of one space keeps the
  other's slots, and so does a lock opened without the PIN. A profile that closes (9 December 2026) ends its core's
  loop before the node list the loop reads offline and the CoreAV it calls go: the members of a `Profile` go in the
  reverse of their order, the core last, and a read of the list after it went aborted one close of the second space
  in about 60 on Linux (pure virtual method called).

### 3.4 What does not change

Tox's keys, encryption and packets; toxencryptsave; each client's database and file encryption; the push preview
format (only its key `M` is per space); the group protocol. Spaces never share a keypair, and the lock never exports
a Tox secret key, so end-to-end encryption is exactly what it was. The lock works without a network: nothing in
sections 5 to 7 talks to a server.

## 4. Online or offline when locked

| | **A. Second space offline when locked** (decided, F1) | B. Second space online when locked |
|---|---|---|
| What the person gets | Its contacts' messages arrive when it is next opened and both sides are online. Tox keeps no message on a server: they wait on the contacts' devices (or on a ToxProxy relay the person runs, `khandaq-android-trifa/OFFLINE_MESSAGES.md`). On the phones its push wakes show by its notification level (10). A call does not ring: it is a notification, and it connects only if the caller is still waiting when the person opens the space (9.4). | Messages and calls arrive while locked, as for the main space. |
| Android | Nothing extra: the second space's process ends at lock. | A second process for the second space, its own foreground service, and every screen of that space bound to that process: the TRIfA statics are per process, so either about 60 activities are declared again in the second process or the core is made re-entrant. Twice the memory (an estimate of 60 to 120 MB more) and radio wakeups; a second "running" notification. |
| iOS | Nothing extra. | Little to gain: iOS suspends the app either way, so "online" means push wakes plus two OCTManagers in the foreground; the app-wide singletons have to become per profile. |
| Desktop | Nothing extra. | A second, windowless process, or a refactor of `Nexus`, `Settings`, `Widget` for two profiles. |
| Keys while locked | None in memory. | The second space's profile secret stays in memory while it is locked. |
| Who can link the spaces | Two IDs from one address only while the second space is open. | Both IDs online from one address all the time. |

**Decided: A (F1).** The main space keeps today's behaviour, so the everyday account stays reachable.

While the second space is open the main space is offline too (one live space, F2). Its contacts' messages wait on
their devices; on the phones its push stays registered and its wakes still show by the main space's level, because
they need no toxcore. A tap on such a notification goes through the lock screen like any other (9.2). Keeping the main
space online beside an open second space would be option B's cost again.

## 5. Keys

### 5.1 Secrets and where they live

| Secret | Where | Never |
|---|---|---|
| PIN or password | Typed; held in a `char[]`/byte buffer while the attempt runs, then overwritten. | Stored, logged, put in a `String` that outlives the attempt, sent anywhere. |
| `X` = Argon2id(PIN), `Y` = binding(`X`), slot keys | Memory during the attempt, then overwritten. | Stored. |
| Binding key (5.3) | Android: AndroidKeyStore HMAC-SHA256 key `khandaq_lock_bind_v1`, StrongBox when the device has it, `setUnlockedDeviceRequired(true)` (API 28+) when the phone has a screen lock (`KeyguardManager.isDeviceSecure()`): without one there is no locked state, and the key store refused the flag on an emulator without one (A2). A screen lock set later leaves the key without the flag. The next PIN change while the vault holds only the main slot makes the key again with the flag, and seals that slot under the new Y; the app keeps, as a plain preference, whether the key has the flag. The new key is made under a second alias, `khandaq_lock_bind_v1_b`, beside the one in use; the vault is written under it, and only then does it take over and the old key go (A3). The two aliases take turns, a plain preference names the one in use, and an attempt also tries a second key when one is there, keeping the one that opens: a change cut short by the process ending still leaves a key that opens the vault. With a second space both PINs would be needed, so the key waits until the lock is made again. Until then the key still binds every guess to this phone, which is what the binding is for (5.3); the flag adds only that a locked phone refuses the key. Apple: a Secure Enclave P-256 key-agreement key (iOS: Keychain, `ThisDeviceOnly`; macOS: only once the app is Developer ID signed). Windows: 32 random bytes protected by DPAPI (`CryptProtectData`, user scope) in `lock.pepper`. Linux: none. | Exported. |
| `SK` of a space | Inside its unlock slot and its recovery slot; in memory while the space is open. | Anywhere else. |
| Profile secret | Main at level 1: where it is today. Main at level 2, and the second space: only in `<space>/key.bin`, XChaCha20-Poly1305 under `SK`. | In a device-bound copy at level 2: every copy a client keeps so that it can start without the PIN is removed and never written again. |
| Biometric copy of the target space's `SK` (9.1) | Android: AndroidKeyStore AES-GCM key that needs strong biometric authentication for every use (API 30+: `setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG)`; API 28 and 29: `setUserAuthenticationRequired(true)` with no validity period, which only a biometric `CryptoObject` meets), `setInvalidatedByBiometricEnrollment(true)`, wrapping `lock/bio.bin`. iOS: Keychain item with `SecAccessControl` `.biometryCurrentSet`, `ThisDeviceOnly`. Windows: a Windows Hello key, if the build can reach it (9.1). macOS: Keychain with biometry, once signed. The copy holds the slot index and `SK` in a record of one size, so the file says nothing about which space it opens. | In two places: one target at a time. As a boolean or a flag the app checks. |
| Push `M`, relay capability, route id | Per space (10). Main as today. | Shared between spaces. |
| Recovery key | Shown once to the person; inside the vault only as the key of its recovery slot. | Stored. |

### 5.2 Key derivation

`X = Argon2id(password = normalize(input), salt, t = 3, m = 65536 KiB, p = 1, length = 32)`, libsodium
`crypto_pwhash(..., crypto_pwhash_ALG_ARGON2ID13)`. The parameters are stored in the vault, so a later change
re-wraps the slots at the next unlock of each space.

- Why Argon2id: it is memory-hard, so a stolen vault costs more to attack on a GPU than with PBKDF2, which matters most
  where there is no binding (Linux) or a weak one (Windows).
- Where it is: Android has libsodium 1.0.18 linked into the JNI library already; it needs two JNI functions in
  `jni-c-toxcore` and a native rebuild. The desktop has it (1.0.18 and 1.0.22). iOS had libsodium 1.0.12, which has
  Argon2i only; since I1 (the owner's yes to O1) it builds 1.0.18 from the commit Android builds, through a local
  podspec (`khandaq-ios/local_pod_repo/libsodium`), and objcTox's `OCTLockCrypto` reaches Argon2id and
  XChaCha20-Poly1305.
- Speed: 126 ms on this Mac with libsodium 1.0.22. On phones it is to be measured in phase S1; expected 0.3 to 1 s on
  mid to low devices (an assumption). Android builds libsodium with `--disable-asm`
  (`scripts/build-android-native-so.sh:62-66`), so it runs the portable code. A device that needs more than 1 s gets
  t = 2, then m = 32 MiB, when its vault is made (the vault keeps what it got); never below t = 2 and m = 19 MiB, the
  OWASP floor for Argon2id.
- No PBKDF2 or Argon2i fallback (F4): every client uses Argon2id. iOS gets it from libsodium 1.0.18, which waits for
  the owner's yes (section 20). Until that yes, nothing in iOS's crypto changes: I1 to I3 and every iOS step that
  needs the vault wait, and the other clients go ahead.

`normalize`:

- Digits: every character of Unicode category Nd from the Arabic-Indic (U+0660 to U+0669), Extended Arabic-Indic
  (U+06F0 to U+06F9) and fullwidth (U+FF10 to U+FF19) blocks becomes its ASCII digit. A PIN is then exactly 4 or 6
  ASCII digits, as the vault's format says. The keypad cannot produce anything else; a desktop keyboard can, and any
  other character is ignored as a key press.
- Password: NFC, then UTF-8; nothing trimmed. At least 8 characters with a letter and a digit, the desktop's existing
  rule (`airstart.cpp:138-160`), on every client.

### 5.3 Binding: one step per guess in the key store

A pepper read once from the key store would protect a copied vault only until code running on the device read it.
The binding therefore takes `X` as its input, so each guess costs one operation inside the key store:

| Client | `Y` |
|---|---|
| Android | `HMAC-SHA256` with the Keystore key over `X`. |
| iOS, macOS (signed) | `s` = `HKDF(X, info "khandaq lock p256 v1")` read as a P-256 scalar (reduced mod n; zero is replaced by 1); `P = s·G`; `Z = ECDH(SE key, P)` in the Secure Enclave; `Y = HKDF(X ‖ Z, info "khandaq lock bind v1")`. |
| Windows | `HMAC-SHA256(pepper, X)`, pepper from DPAPI. Not per guess: it stops a vault copied to another computer or account, not code running as the person. A TPM key through NCrypt's Platform Crypto Provider would be per guess with the TPM's own anti-hammering (assumption); D5 had no Windows computer with a TPM to try it on, so the pepper stays (O3). |
| macOS (not signed), Linux | `Y = X`. The KDF alone protects a copied vault. |
| iOS Simulator | `Y = X` (binding 0): a simulator has no Secure Enclave, and a build for it binds nothing so that the lock can be used there by hand (I5). A build for a device never does. |

What this buys, stated plainly: with binding, an attacker who copies the files cannot test PINs anywhere but on the
device. On a rooted or jailbroken device that is unlocked, they can still call the key store in a loop, and the
attempt counter of section 6 does not stop them: a 4-digit PIN then lasts minutes to hours, a 6-digit one days, a
password far longer. The hardware throttles only the system's own lock screen credential, not ours.

### 5.4 The lock vault

One file per device, created when the lock is turned on: Android `files/lock/vault.bin`; iOS
`Library/Application Support/lock/vault.bin` (file protection `Complete`: only the app in front reads it); desktop
`lock.vault` in the settings folder. Its size is always 456 bytes, whatever it holds. It goes into a device backup
where the profile does (iOS; not Android, which has backup off): on another device its unlock slots open nothing,
since the binding stays behind, but its recovery slots still work, so a main space at level 2 can come back with its
recovery key. The second space's folder is never in a backup (8), so its slot then points at nothing.

| Offset | Size | Field |
|---|---|---|
| 0 | 8 | `KHQLOCK1` |
| 8 | 1 | Version, 1 |
| 9 | 1 | KDF: 1 = Argon2id v1.3 |
| 10 | 4 | `t`, big-endian |
| 14 | 4 | `m` in KiB, big-endian |
| 18 | 16 | Salt, random, fixed for the vault's life |
| 34 | 1 | Binding: 0 none, 1 Android Keystore HMAC, 2 Apple Secure Enclave, 3 Windows DPAPI |
| 35 | 1 | Input format: 4, 6, or 0 for a password |
| 36 | 4 | Reserved, zero |
| 40 | 104 | Unlock slot 0 (main) |
| 144 | 104 | Unlock slot 1 (second) |
| 248 | 104 | Recovery slot 0 (main) |
| 352 | 104 | Recovery slot 1 (second) |

A slot is a 24-byte nonce and 80 bytes of XChaCha20-Poly1305 ciphertext and tag, with associated data = bytes 0 to
39 of the vault, then `u` or `r`, then the slot's index byte. A slot with nothing in it is 104 random bytes, and is
rewritten with new random bytes whenever another slot is rewritten, so the file changes the same way whatever it holds.

The 64 bytes inside a slot: kind (1 main, 2 second), level (1 or 2), two reserved zero bytes, the space id (16 bytes;
all zero for the main space), `SK` (32 bytes), 12 zero bytes.

`<space>/key.bin`: `KHQSKEY1`, a 24-byte nonce, then XChaCha20-Poly1305 of the profile secret under `SK` with the
associated data `KHQSKEY1` and the space id. The desktop keeps the main space's as `<name>.lockkey` beside `<name>.tox`,
one for each of its profiles at level 2 (5.6).

### 5.5 Unlocking

```
p  = normalize(input, format)
X  = Argon2id(p, salt, t, m)
Y  = binding(X)
k0 = HKDF-SHA256(Y, info = "khandaq lock unlock v1" || 0x00)
k1 = HKDF-SHA256(Y, info = "khandaq lock unlock v1" || 0x01)
a  = open(unlock slot 0, k0)          # always both, in this order
b  = open(unlock slot 1, k1)
overwrite p, X, Y, k0, k1
result = a, else b, else wrong
show the result no earlier than 600 ms after the last key
```

HKDF is RFC 5869 with SHA-256, an empty salt and 32 bytes out. A recovery key (11) goes through the same shape with
`r = HKDF-SHA256(recovery key, info = "khandaq lock recovery v1" || index)` and the two recovery slots, without Argon2id
and without binding: it has 128 bits of its own, and it must still work after the key store has lost the binding key.

The work is the same for a wrong PIN, the main PIN and the second PIN up to the moment the result shows. What happens
after a right PIN (the space opening) takes the time the space takes; that is not a secret, the space is on screen.

When the binding gives no answer (the key store refuses, or its key is gone), nothing was checked: the try is not
counted, and the lock says that the phone's key store did not answer, not that the PIN was wrong (Android, A3).
The desktop on Windows (14.12.2026): DPAPI does not give `lock.pepper` back on another computer or account, after a
password reset by an administrator, or when the file is gone. Then the lock screen and the question of the PIN in
force say "Windows did not open this lock's key on this computer. Try again, or open it with your recovery key.", after the same
600 ms as any answer, and count nothing (a wait in force is said first). The pepper is asked again at each try. A
pepper is made only with a vault made anew (the lock turned on, or the PIN set after the recovery key opened it),
which replaces one DPAPI does not give back; beside a vault there is, never. macOS and Linux bind nothing (5.3).

### 5.6 Levels of the main space

| | Level 1 (default) | Level 2 |
|---|---|---|
| What the PIN guards | The screen. | The screen and the profile secret. |
| After a restart of the device | Khandaq starts and receives as today. | Khandaq stays offline until the main PIN is entered once; push wakes still show by their level. |
| While locked after the first unlock | Online. | Online: the profile secret stays in memory so that messages arrive. |
| A copied phone image | The data key depends on the device, not on the PIN. | Needs the PIN and the device's key store. |
| A new device | As today. | Through the profile password where the profile has one, the recovery key with a restored backup (5.4), or a profile export. A random "device key" profile with neither is lost with the old device. |

The second space is always level 2 and, being offline when locked, keeps nothing in memory then.

On the desktop (D6, 8 December 2026) the profile secret is the profile's password, and a profile without one is not
encrypted, so there is nothing to put under `SK`: only a profile with a password of its own takes level 2, and its
row says where the password is set (My profile, Password) when it has none. That password therefore always stays a way
in. The desktop keeps several profiles under one lock: each takes level 2 by itself, in its own `<name>.lockkey`
sealed under the main slot's `SK`, which a new PIN, format or recovery key keeps; the slot's level byte stays 1.
- Level 2 on: the PIN in force and the profile's password are asked, the password is checked against the profile's
  file, the `.lockkey` is written (a temporary file, synced, then renamed, for this user only) and read back, and only
  then does the copy in the system's credential store go; none is written again while the file is there.
- At a start of that profile by itself, a lock screen in a window of its own comes before anything of the profile is
  read: the PIN or the recovery key opens the slot, its `SK` the `.lockkey`, the password the profile, and the main
  window does not ask again. "Forgot PIN?" offers the recovery key, the profile's password and Erase everything, as
  everywhere. A `.lockkey` that does not open after a right PIN leads to the sign-in window, which asks for the
  password: never a lock out. Signed in by hand (after Log out), the profile asks for its password, as before.
- Level 1 again: the copy is written and read back (when the profile logs in by itself) before the `.lockkey` goes.
  The lock is turned off only once the open profile is at level 1; the `.lockkey` of the computer's other profiles go
  with it, each opening with its password.
- After a recovery key opened the lock, the new PIN keeps its `SK`; after the profile's password, the open profile's
  `.lockkey` is sealed again under the new one and those of other profiles go.
- While at level 2 the password is not changed (My profile says so); renaming the profile renames its `.lockkey`;
  deleting it and Erase everything take it.

### 5.7 What closing a space wipes

- Android: the second space's process ends. For the main space at lock: the UI caches of chats and thumbnails are
  dropped; `FLAG_SECURE`/recents rules of 9.7 hold. The lock does not wipe the key of the Tox profile's save, which
  the native library derives once a session (PWR-03): the main space stays online when locked (5.6) and saves with
  it. The key and the copy of its passphrase are wiped when tox stops (`tox_kill`), when a session starts, and at
  `exit()` through `atexit`, so also when a process ends by `System.exit`: the second space's, Delete profile's, a
  new password's (`savedata_key.h`).
- iOS: the OCTManager is torn down; `NSCache`s emptied; `tmp/spaces/<id>` emptied; the space's delivered
  notifications removed (9.2); the profile secret and `SK` buffers overwritten. Swift `String`s cannot be overwritten:
  secrets are kept in `Data` or `[UInt8]` from the moment they are typed.
- Desktop: Profile and Core destroyed; `ToxEncrypt` zeroes its key (`toxencryptsave.c:53-63`); the database key is
  held in a byte buffer that is zeroed; personal settings cleared.

Overwriting memory is best effort on every managed runtime. The guarantee is the process end on Android and the
teardown on the others; this is said in the limits (8).

## 6. Wrong tries

**Delays** after the n-th wrong try in a row:

| n | 1 to 4 | 5 | 6 | 7 | 8 | 9 | 10 and more |
|---|---|---|---|---|---|---|---|
| Wait | none | 30 s | 1 min | 5 min | 15 min | 30 min | 1 h each |

- **One counter for the device**, not per space: a wrong PIN belongs to no space.
- A right PIN of either space sets n back to 0. So that the main PIN cannot buy endless tries at the second, a
  **24-hour budget** counts every wrong try of the last 24 hours, successes or not: from 20 on, every wrong try waits
  at least 1 h. That leaves 20 quick tries in a day, then one an hour.
- **Erase after 10 in a row**: only when the person turned it on (a device-wide setting, off by default). It erases
  every space, the vault and the keys, because the lock screen cannot know whose PIN was being guessed. When it is on,
  the lock says from n = 7 how many tries remain, and keeps saying it through the whole wait that follows (7.3).
- **What counts** (10.12.2026, the same on every client): a wrong PIN, a wrong password of the lock, a wrong profile
  password typed under Forgot PIN (11), which opens the main space and so is a guess like any other, and a recovery
  key that is well formed (its check byte right) and opens no slot. Each is one wrong try of this counter, with its
  delay and its place in the budget. A text whose check byte is wrong is a slip of the keys, not a guess: "This is not a
  recovery key. Check its 28 characters." and nothing counted. Android counted all of these; the desktop the profile
  password and the recovery key (`LockSession::attemptPassword`, `attemptRecovery`); iOS neither
  (`AirLockRecovery.useProfilePassword`, `LockSession.recover` count only a right one).
- **Clocks.** The waits and the budget count the device's running time, never the wall clock. With the counter the
  client keeps the boot id, the monotonic time at which this boot's count began, the running time then and the
  running time written last; it writes at every try, each time the lock screen is shown or leaves the screen, and
  about once a minute while it is up. On the same boot the running time is that start plus what the monotonic clock
  counted since, so moving the wall clock changes nothing. On a new boot it goes on from what was written last: the
  time the device was off does not count, nor the time since that write, so what was left of a wait is still left. A
  reboot pauses a wait and never shortens it, and the wall clock shortens nothing either way. For the owner a wait is
  never longer than its step of the running time the app saw; when the app was closed during a wait, the running
  time after its last write before a reboot is not counted, and the rest of the wait comes after the reboot.
  - A boot id that changed, or a monotonic time below the start, is a new boot. A reboot taken for the same boot
    counts from the old start on a monotonic clock that began again at 0, which gives no time the device did not
    run; so the boot id is a matter of accuracy for the owner, not of protection (`RunningClock`, `Lock`).
  - Monotonic clocks that count sleep: Android `SystemClock.elapsedRealtime`; iOS and macOS `mach_continuous_time`
    (Darwin's `CLOCK_MONOTONIC` counts sleep too); Linux `CLOCK_BOOTTIME`; Windows `QueryInterruptTime` or
    `GetTickCount64` (`QueryUnbiasedInterruptTime` leaves sleep out). The desktop reads these itself rather than
    `QElapsedTimer`, which may leave sleep out.
  - Boot ids: Android `Settings.Global.BOOT_COUNT`; iOS and macOS `kern.bootsessionuuid` (`kern.boottime` moves when
    the wall clock is set, which would only make that a pause); Linux `/proc/sys/kernel/random/boot_id`; Windows the
    boot time the OS gives, the wall time less `GetTickCount64`, which moves with the wall clock (a pause again; a
    boot counter of the OS to be looked for in S1).
- **No clock touches n or the budget.** n goes back to 0 only with a right PIN, or with the erase. The budget's day is
  24 hours of running time, by the same rules.
- **Where it is kept.** `lock/state` beside the vault: n, the running times of the last 20 wrong tries, the running
  time at which the wait ends and the running clock, with an HMAC under a key-store key that needs no PIN. A copy of
  n, the end of the wait and the running time written last is kept in a second place (iOS Keychain,
  `ThisDeviceOnly`; Android a second file; desktop the OS credential store); the larger n and end of the wait and the
  smaller running time are used. A record that fails its HMAC counts as n = 5. This makes it tamper-evident, not
  tamper-proof: on a rooted device it can be reset, and then section 5.3's cost per guess is what is left.

## 7. The lock screen

### 7.1 What it shows

The app's mark (on the phones the app's tile in its Night form, 74 points or dp, since 18.12.2026; the wordmark on
the desktop), the cells or the field, the keypad, "Forgot PIN?", the biometric button when biometrics are on for
either space (9.1), and the wait when there is one. No name, avatar, count, space or last chat, because the screen
cannot know whose it will be.

**The lock covers words too** (23.12.2026). What the app shows or says while a lock is up stays under it, as its
chats do: a toast, an alert, a band or an announcement that comes by itself (a file without room, a forward the core
refused after Send, a copy to Saved Messages refused, a restored profile, a message) never shows over the lock and is
never said, and a screen reader reaches nothing of the app under it. A toast still on the screen when the last lock
goes says its words then, once. iOS since 23.12.2026: what the app shows by itself goes to the app's own window, never
to the key window, and asks whether a lock is up, never which window is key; a toast tells VoiceOver nothing while a
lock is up; the app's window and the in-app band's are hidden from VoiceOver while a lock is up, and the lock's window
is modal (`LockQuietTests`). A restart of the network, which tears the session down and starts the next one without
asking, takes the lock's window with the session, and a lock that was up comes up again in the next session as it was
(`LockQuietTests`; before, the restart left a lock that was up to itself, and the next session started open). As a field
of the lock takes the keyboard, its password's or a recovery key's under Forgot
PIN, the lock's window does not become the key window, nor after Cancel: `LockQuietTests` in the iPhone 17 Pro Max
simulator (iOS 26.5). The in-app band, which says its words once it came down (APP-13, since 23.12.2026), holds them as
a toast does: under a lock until the last lock goes, and then only if it still shows (`NotificationWindow.sayCame`,
`LockQuietTests`); so do the band of no network, a note under a field and "Request accepted" of New contact (APP-13,
since 24.12.2026). The other words a screen of iOS says by itself go through one gate since 24.12.2026 (`SpokenGate`,
APP-13 i3), as Android's `ToastGate.say` and `later`: the messages in transit gone, a send that failed again, "Saved" of
the profile, the failure lines of a group's settings, of a private message in a group and of a group's photo, the next
voice or video message, a video downloaded. Under a lock they wait, in memory only, and come once after the last lock
goes, after what VoiceOver says there: within ten minutes of when they came, and only if what says them still shows and
they are still to the point (the line still shows them, the next one still plays); the same words once, three at most; a
lock's own window speaks with the lock up (`LockQuietTests`). Each announcement of the app is on a list with what it
does under a lock (docs/SPOKEN.md section 6, `scripts/check-ios-announcements.py`). Before 24.12.2026 they reached
VoiceOver over the lock, none with a name. Before, the toasts of a file without room, of a forward refused after Send
and of a copy to
Saved Messages, and the alert of a restored profile, took the key window, so they would have come over the lock with the
name of a file or a chat whenever its window was the key one; every toast told VoiceOver its words over any lock; and
nothing kept VoiceOver from the app's window or the band under it. Android since 23.12.2026: a toast of the system shows
over every activity, the lock's too, and TalkBack reads it, so the app's toasts ask the lock (`ToastGate.holdsWords`),
and so do the in-app band and the chat's speech (`AirBand`, `AirChatSpeech`): one shows only while no lock is up or due,
no page of a lock is in front (the PIN's, or the profile's password of a lock without a PIN) and the phone's own lock
screen is not up; else its words wait, in memory only, until a screen of the app is back with no lock up and no page of
a lock started: Android stops the page of the PIN after the screen under it is back, and the words come as it stops. A
toast kept for its own life comes then only if it would still be on the screen, as on iOS; one that can come after the
lock did (a contact added from a group, a member already in the group, the result of a save, of a forward or of a work
whose screen went, a file refused for its size) comes within ten minutes of when it came, the answer that a member is in
the group already within two, a contact added only while still a contact; the same words once, three at most
(`ToastGateTest`, `ToastGateSitesTest`). The call screen still comes over the lock (9.4), and toasts wait over it too.
The one toast past the gate says that the profile did not open, as the process ends four seconds later, and names no
one. Before, every toast of the app showed over the lock and TalkBack read it, two with a name and no tap (a contact
added from a group, a member already in the group). What a screen of the app says by itself waits the same way: a screen
can still speak as a page of a lock comes over it, until it stops. An announcement (`ToastGate.say`: the messages in
transit gone, the mark of the first message not read, "Saved" of the profile) and a snackbar wait as a toast does, from
the start of a page of a lock, and come once, right after a screen of the app shows with no lock up, if what says them
is on the screen then: within ten minutes, a snackbar with an action within its own time. The words under the composer
and under a row of a sheet (`ToastGate.later`) come then, within ten minutes, where they would have come. A lock back
before that holds them again (`LockHoldsWordsTest`). Each other announcement, line said once and snackbar is on a list
with what it does under a lock (`LockHoldsWordsSitesTest`, docs/SPOKEN.md section 6). Before, nothing held a snackbar,
the composer's words (a file without room names the file), the mark or the messages in transit gone as the PIN came over
their screen. Since 23.12.2026 a line said once (`SpokenOnce`: the network's band, the counters of the preview and of
the viewer, the lines under a field and of a refusal) tells nothing while a lock holds words, its own live region
either, from the start of a page of a lock; words it says then wait with the toasts and come once, right after a screen
of the app shows with no lock up, within ten minutes, only if nothing was said, held or ended on the line since, it is
on the screen and it still shows what it showed. Every other live region of the app (how many are chosen, the hit of a
search, the state of a change of the password, why a group is read only, a field's note) tells nothing under a lock
either (`SpokenOnce.quietUnderLock`), and the words of a line no screen reader reaches (`AirUi.sayOnLine`) wait as an
announcement does. A lock's own page (the PIN's refusal and its wait, the notes of the password's page) and the line of
the call screen ("Connected", 9.4) speak with the lock up. A known edge: words told an instant before a lock, whose
change goes out once its page has started, are lost, not said after it (`SpokenOnceLockTest`,
`LockHoldsWordsSitesTest`). The next voice or video message waits as well, and is said after the lock only while it
still plays (27.12.2026).

Its words, the same on every client (10.12.2026): the prompt "Enter your PIN", or "Enter your password" for a lock
that takes one; "Forgot PIN?" or "Forgot password?"; the wait "Too many tries. Try again in %1."; from the seventh
wrong try with erasing on "Tries left before everything on this device is erased: %1."; under Forgot "Use a recovery
key" and "Use the profile password". Android said "Enter the PIN" and "Enter the password" until A4, iOS "Enter your
PIN to unlock"; iOS says "Forgot PIN?" for a password too until I1.

**Appearance (agreed with task 16).** The lock screen, and every screen shown before a profile opens (the sign-in
screen of the desktop, the import and the first start included), follows the system's light or dark mode in the
default Khandaq palette, the lock ground of the call screens as today on both phones. No space's theme, colours,
wallpaper or font size is stored outside that space's own storage, so nothing on the lock screen shows which space was
open last. Task 16 moves every appearance setting into the profile's storage: Android `TRIFADatabaseGlobalsNew`, iOS
`ProfileSettings`, the desktop's personal settings (`Settings::savePersonal`). A device-wide copy kept only to draw the
first frame faster is not allowed.

This holds for everything the lock shows on every client: the keypad, the password field, "Forgot PIN?", the waits and
the biometric prompt (the system draws that one). On iOS the PIN screen moves from the open profile's theme to the
system's mode and the default palette in I3; task 16 leaves it to this task. On Android the PIN screens (the lock, and
setting and changing it) take the system's mode, the default palette and the system's text size since A3
(`KqActivity.profileLook`), so the open profile's theme, colours and interface size do not reach them.

### 7.2 Input

- One format per device: 4 digits, 6 digits or a password. Every space's PIN has that format, because a keypad that
  submits at four digits cannot take a six-digit PIN and a field that differs would tell which kind of space is coming.
  A new lock starts at 6 digits; existing 4-digit PINs stay 4 (14).
- The keypad submits by itself at the last digit. A password field submits with Enter.
- A PIN refused when it is set, with the same words whatever the reason: one of the weak PINs of the vectors
  (`0000`, `1234`, `123456` and the others in `tools/spaces/`), or a PIN that opens the other slot. "This PIN cannot be
  used. Choose another." A person in the main space who tries the second space's PIN learns no more than the lock
  screen would tell them for the same PIN.

### 7.3 The same reaction for every wrong PIN

The same shake (not with reduced motion), the same words, the same haptic (Android `REJECT` from API 30, else a
`KEYBOARD_TAP` pattern; iOS `UINotificationFeedbackGenerator` `.error`), the same delay rule, never before 600 ms after
the last key. A right PIN of either space takes the same transition.

The words, on every client (10.12.2026): **"Wrong PIN."**, and **"Wrong password."** for a lock that takes a password
and for a wrong profile password under Forgot PIN, nothing more: the cells are empty again under the prompt, and a
wait says its own "Try again in". Android had these words; iOS said "Incorrect PIN", the desktop "Wrong PIN. Try
again." and "Wrong password. Try again.". Both are in the translation memory in all 37 languages. The same words
where Settings asks for the current PIN before a change.

**Tries left** (decision of main, 10.12.2026). With Erase after 10 wrong tries on, from the seventh wrong try in a row
"Tries left before everything on this device is erased: %1." follows the refusal as a sentence of its own, "Wrong
PIN. Tries left before everything on this device is erased: 3.", and stays when the wait takes the refusal's place:
"Too many tries. Try again in 4:59. Tries left before everything on this device is erased: 3." for the whole wait,
until the next try (one line or two, as the client lays out its words; a screen reader hears both sentences with each
change). Every try from the seventh comes with a wait (section 6), so the count is never seen without one. Before
this, Android put the count with the refusal and dropped it as the wait began (until A4, 12.12.2026, which keeps it
with the wait, also when the lock shows again during it: `LockTries.Tries.remaining`), the desktop showed it for about
a second (until K5, 12.12.2026: now it stays after the wait's words for the whole wait, also on a lock screen shown
again during it, `LockSession::remaining`), and iOS (I1) kept it.

### 7.4 Keyboard, accessibility, languages

- Desktop: digits from the number row and the numeric keypad, Arabic-Indic digits through 5.2, Backspace, Enter for a
  password, Escape clears. Focus starts in the field. A shortcut and a menu item Lock (and Lock in the tray menu).
- Phones with a hardware keyboard: its digits (number row and numeric keypad) and Delete type the PIN as the keypad
  does, before any control sees them, whatever holds the focus but a text field (a recovery key, a password). The page
  itself never holds the focus, so the first focus out of touch mode is on a key, where it shows. A try and a wait
  turn the keys off; when they come on, the focus goes back to the key it was on, unless it was moved meanwhile.
  Android since 22.12.2026 (before, a lock opened out of touch mode lost the first digit, a wrong try, and the focus
  stayed on Forgot PIN? after each try). iOS since 23.12.2026: key commands for every digit 5.2 reads, from the number
  row (with Shift too) and the numeric keypad, and Delete, before the system's own use of a key and in no list of
  shortcuts; the lock's window is never made the key window for them (an alert or a toast of the app would show over
  the lock), and the lock's PIN screen takes them through the app. The focus going back to its key after a try or a
  wait (Full Keyboard Access) is iOS's next step.
- Screen readers hear the title, "n of 4 entered" (or of 6) as today (`PinActivity.java:523`), the refusal and the
  wait; never a space. The title is said again at each step (the new PIN after the current one, Repeat, the new PIN
  after a mismatch, the fields of Forgot PIN) and when a wait ends and the keys work again. Android since 22.12.2026
  (before, only Repeat said it, and the end of a wait was silent). iOS since 23.12.2026: a step that appears takes the
  reader to its title, said once, then says what came meanwhile (the mismatch, a wait); a wait is said once, after
  the refusal, and never counted (before, the mismatch took the title's place and the end of a wait was silent).
- All four languages (en, ru, ar, zh); right to left in Arabic with the keypad kept in its order (as now on Android and
  iOS); the digits shown in the app's numerals (CNT-10), the value in ASCII.
- The password field: no suggestions and no learning (Android `IME_FLAG_NO_PERSONALIZED_LEARNING`, iOS secure entry).

## 8. What we can and cannot promise

The lock screen does not tell whether a second space exists: equal work, equal reactions, a vault of one size, one
counter, the same settings in the main space either way (13). Beyond the lock screen:

| Who or what | Can learn that a second space exists | Can we prevent it |
|---|---|---|
| Someone with the files (root, a forensic image, an unencrypted computer backup) | Yes: a second folder of data, which grows with use. | No. On iOS the second space is excluded from backup; Android has `allowBackup="false"` already. |
| The system's storage and battery screens | The app's size and use, not its split. | No. |
| Someone who sees the notifications | A notification of another form than the main space's (a nameless one beside named ones), or a name they do not know. | The second space starts at off. Said in its settings. |
| Windows Action Center, macOS Notification Center | Notifications of the second space stay after it locks: Qt cannot remove a shown one. | Only by keeping the second space at off on the desktop. |
| Someone who can use the main space | When biometrics open the second space: that the lock screen offers them while the main space's settings say they do not open it (9.1). | No: the settings cannot lie. Said in the second space's warning. |
| Someone who makes the person use their face or finger | The space biometrics open. | No. Said in the warning when the target moves (9.1). |
| The push relay | That two push identities share one device token. | No: the relay is ours and holds the token. Contacts cannot (10). |
| A contact of both spaces, or two contacts who compare | The same IP address behind both IDs while the second space is open. | Only through TCP relays or a proxy (NET-02; not on iOS). |
| The keyboard | Words typed in the second space, in its suggestions. | Android: `IME_FLAG_NO_PERSONALIZED_LEARNING` on the second space's fields. iOS: no means for other keyboards. |
| Someone who makes the person unlock | The person can be asked for "the other PIN". The source is public, so the feature is known. | No. |
| Code running inside the app while a space is open (root, jailbreak, a debugger) | Everything that space holds, keys included. Overwriting memory is best effort in Java, Kotlin, Swift and Qt strings (5.7). | Only by closing the space: the process ends on Android, the teardown on the others. |

## 9. Rules for each surface

### 9.1 Biometrics

- The system's mechanisms only: Android's platform `android.hardware.biometrics.BiometricPrompt` with a
  `CryptoObject` (API 28+, no `androidx.biometric`), iOS and macOS `LocalAuthentication` through a Keychain item with
  `SecAccessControl`, Windows Hello. Khandaq never sees or keeps biometric data; the system answers by releasing a key
  that unwraps the target space's `SK` (5.1). No boolean "authenticated" opens anything.

  | Client | The system's own mechanism (A5, I5, D5) |
  |---|---|
  | Android 9+ | The platform `BiometricPrompt` with a `CryptoObject` over a Keystore key that needs the person (`setUserAuthenticationRequired`, `setInvalidatedByBiometricEnrollment`) |
  | Android 8.0, 8.1 | None: the PIN only (F7) |
  | iOS | Face ID or Touch ID through `LocalAuthentication` and a Keychain item whose `SecAccessControl` has `.biometryCurrentSet` (I5: `LockBiometric`, the slot index and `SK` in a record of one size, this device only; the item's data comes back only through the system's prompt) |
  | macOS | Touch ID the same way, once the app is Developer ID signed (O2) |
  | Windows | Windows Hello through NCrypt's Passport provider, once `tools/spaces/hello-probe` passes on a PC with Windows Hello; the PIN only until then (O3) |
  | Linux | None: `fprintd` releases no key (below) |
- **The target.** Biometrics open one space, the target. By default it is the main space, when the person turns
  biometrics on there. The second space's settings have "Unlock this space with biometrics"; turning it on moves the
  target to the second space, and turning on biometrics in the main space moves it back. Only one space is the target
  at a time: moving it rewrites `lock/bio.bin` under the same key-store key, so the old target's copy is gone.
- **The warning**, shown before the target moves to the second space and kept under the switch: "Anyone who can unlock
  this phone with your face or fingerprint will open this space, and will see that it exists." On the desktop, the same
  with Windows Hello or Touch ID.
- **The lock screen does not tell.** The biometric button is the same, offered the same way, and a success takes the
  same transition, whichever space is the target. The limit (8): in the main space, its own row says whether
  biometrics open it, and the lock screen shows the button either way.
- Moving between spaces always goes through the lock screen; biometrics there open the target, and the other space
  needs its PIN. A failed or cancelled prompt leaves the keypad.
- A new enrolment invalidates the key: the target's PIN is asked, then biometrics can be turned on again.
- **Where they are not offered.** Android 8.0 and 8.1 (API 26, 27): the platform has no `BiometricPrompt` and we add no
  library (F7), so the PIN only, written in PARITY SEC-03. macOS: only once the app is Developer ID signed with a
  Keychain access group (`DESKTOP-SIGNING.md` §3), which waits for the owner. Windows: the PIN only for now, written in PARITY: the MinGW
  cross build reaches Windows Hello's key provider, and no PC with Windows Hello was at hand to make and use a key with
  it (D5, O3). Linux: `fprintd` answers yes
  or no over D-Bus and releases no key, which is the boolean this section rules out, so not offered.
- A successful biometric unlock counts as a right PIN for section 6.

### 9.2 Notifications

The four levels are the owner's, exactly (F9):

| Level | Title | Body | Avatar | Push for the space |
|---|---|---|---|---|
| Off | none | none | none | Not registered (10) |
| No text | Sender or group | New message, New reaction, Incoming call, New file | the sender's | Registered |
| No sender name | Khandaq | The text (the file kind, the reaction), by the preview rules of `PUSH_PREVIEWS.md`; a group message without the author's name | none | Registered |
| Normal | Sender or group | The text, as today | the sender's | Registered |

- "No sender name" shows the text and hides who wrote it: the name of the sender and of the group, and the avatar.
  Its setting says in one sentence that a text can itself tell who wrote it.
- On the device's lock screen (Android visibility, iOS "show previews" of the system) the second space's
  notifications are private at every level, with the public version "Khandaq", "New message"; on Android the
  notification of a call under way, and of a group's audio, says "Khandaq", "Call in progress" or "Group video in
  progress" there, on the service's own channel (SEC-05 A4, 25.12.2026). The main space keeps
  today's visibility, except the notifications of messages on Android, which take the same public version (redesign
  v2, C12, 17.12.2026: no name, photo, text or count; calls and requests as before; at Off nothing is posted).
- The main space's level comes from today's setting: Android `notification_show_content` on → normal, off → no text;
  iOS "show message preview" the same. The desktop's `notifyHide` hides both the name and the text in the system
  notification while the in-app banner keeps the name: it maps to no text, with a migration flag that keeps the
  system notification nameless until the person picks a level, so nobody sees more than before.
- The second space starts at off.
- A tap on a notification goes through the lock screen; then the chat opens only if the notification belongs to the
  space that was unlocked (16, case 1). A notification never names the space it belongs to.
- When a space closes, its delivered notifications are removed (Android: by its own tag; iOS:
  `removeDeliveredNotifications` for its thread ids; the desktop cannot, see 8).
- Android notification channels of the second space get neutral names, never a chat's. The desktop in-app banner
  obeys the level.
- What the table leaves open, as the desktop does it (D6), for the phones to do the same: a friend request names
  nobody, so it shows its words at No sender name and only "Incoming request" at No text; an invitation has no text,
  so No text shows it whole and No sender name says "Invites you to a group" without who or the group; a call says
  "Incoming call" at every level but off, and counts as no message. At normal a group's message, reaction or file
  is led by the name of who wrote, reacted or sent it, as today (`author` in the vectors). Off of a space is a level
  of its own: Notify about new messages stays the switch of the whole app, and the in-chat sounds keep to it alone.
  A6 and I6, the levels of Android and iOS, follow every point of this item. A call that rings shows by 9.4: its
  screen, CallKit and Android's notification of it.
- The persistent "Khandaq is running" notification is the same text whatever space is live.

### 9.3 Unread counts and badges

The app icon badge, the launcher, the tray icon and the dock count the main space only. The second space's counts
exist only inside it.

### 9.4 Calls

- Only the live space can ring. A Tox call needs both toxcores online; a locked second space is offline (D3), so a
  call to it cannot ring and cannot be answered from the notification.
- What happens instead, said plainly: the caller's app offers "Wait and call" (CALL-02) and sends a wake to the second
  space's push route (10). The phone shows that wake by the space's level: nothing at off; at the other levels a
  notification, and never a ringing screen, CallKit or an answer button. Since 15.12.2026 a call's wake carries the
  call kind in its push preview (R1 accepts it, R2's calls send it, PUSH_PREVIEWS.md "A call"), so it says "Incoming
  call", or "Missed call" once it comes more than 90 s late; a client before R1 still shows "New message". To answer,
  the person opens the lock screen and types the second space's PIN; the space starts and comes online, and the call
  connects if the caller is still waiting; otherwise it is a missed call in the space's log, and the person calls
  back.
- A call to the second space while it is open: the call screen and CallKit show what its level allows (off: no ring,
  a missed call in its log; no text: the name; no sender name: "Incoming call" without name or avatar). iOS
  `includesCallsInRecents = false` for the second space. On Android the notification of a call under way names
  nobody at no sender name and at off, neither who calls nor who we call nor the group of a group call, and shows no
  photo (SEC-05 A4, 25.12.2026). Android's call screen keeps the person of our own call to the call there too, at
  no sender name and at off, over a lock or not: it says "Khandaq", without the name or the photo, as that
  notification and CallKit on iOS (CALL-04) do (S2, 26.12.2026); who calls us stays "Incoming call".
- A call to the main space while the second space is open: the main space is offline (F2), so it is the same as
  above for the main space: its wake shows by the main level, and answering means locking the second space and
  opening the main one.
- The main space, when it is the live space: it rings as today at every level, and its level decides whether the
  caller is named in what the system shows of a call and on the call screen over a lock (the lead, 25 December
  2026): on iOS CallKit, and the app's own call screen while the app's lock is up; on Android the call's
  notification, and the call screen over a lock, the phone's or the app's. At No sender name, and at Off, which never
  shows more than No sender name, they say "Incoming call", without the name or the photo; at No text and Normal they
  name the caller. Past the app's lock, the app's own call screen shows the caller as usual. A call over the lock
  screen shows the call screen and nothing of the chats behind it. A call that rings while the app is away is no
  return to it.
  Android since 23.12.2026: its screen comes without the PIN also past the interval, and the absence goes on under
  it from the app's first leave, so the next screen of the app asks the PIN once the interval has passed since then
  (`LockCallAwayTest`). Before, the call's screen took the absence: past the interval the PIN came over the call,
  and the call's end started the absence again, so a call put the lock off by as long as it rang.
- Our own calls of the main space, on both phones (the lead, 25 December 2026): its level hides who calls us and
  never who we call. Our call names who we call at every level, ringing and under way: on its call screen, over a
  lock too, on CallKit on iOS, and in the notification of a call under way on Android.
- Desktop: a call that comes while the window is locked rings, and its system notification says who calls at the
  profile's level; until D4b the call itself shows only once the lock opens, so a call can end unanswered while the
  person types the PIN, where a phone answers it over its lock (the caller's app offers Wait and call, CALL-02). D4b
  puts the call band on the lock screen, as the phones' call screen: the caller's name at the level, Answer and
  Decline, then the microphone, the sound and End; nothing of the chats shows behind it, and the lock stays until its
  PIN, password or Windows Hello.

### 9.5 Links

`khandaq:`, `tox:` and `https://khandaq.org/…` links wait while the lock is up (as now), then go to the space that was
unlocked, as a card that changes nothing by itself. A link never picks or opens a space. Desktop IPC `activate` brings
up the lock screen, not the window; `save` (profile import) waits until unlock.

### 9.6 Share and extensions

Items shared into Khandaq wait until unlock and then go to the chat picker of the space that was unlocked.
- Android: `ShareActivity` waits for the unlock.
- Desktop (parity SYS-01, 14.12.2026): files another program hands over (Open With, Send to, a second start over IPC
  `share`) wait in memory while the lock is up, as links do, then go to the picker "Send to" of the space that was
  unlocked (docs/DESIGN-forward-multi.md §7).
- iOS: the share extension seals each item for the app (an ephemeral X25519 key, HKDF, ChaCha20-Poly1305, CryptoKit,
  iOS 13+) with a public key the app leaves in the app group; the private key stays in the app's own Keychain group. The
  inbox is emptied when read.
- iOS notification extension: it reads only what it needs for previews; the names it shows are kept for the main
  space only, and only at level normal or no text.
- iOS (I10, 8 December 2026, behind `LockSession.spaces`): the inbox's public key is `inbox.pub` in the app group; the
  extension seals the manifest whole and each file in chunks of 1 MiB under a key of its own (HKDF over the share's
  key and a random file id), and writes as before when the group holds no key. The second space's notifications use a
  category whose hidden preview is "New message": iOS gives an app no way to mark one notification private, so where
  the phone always shows previews its lock screen shows them, and the second space's level is what limits them. The
  extension's items of the second space (`master.2`, `allow.2`, `level.2`) are written by nothing since the lead's
  decision of 17 December 2026 (section 10, I4): the extension knows nothing of a second space, its reading of them
  finds nothing, and a wake of the second space shows as the main space's generic one (WAKE.md P9).

### 9.7 Recents and screenshots

Two rules, kept apart: the picture in the system's app switcher, which follows the lock, and Block screenshots, the
setting of SEC-02, which this task owns since 4 December 2026.

With the lock on, the system's app switcher never shows a chat:
- Android: `setRecentsScreenshotEnabled(false)` on API 33+, `FLAG_SECURE` on every window below that (which also stops
  screenshots, and says so in the setting); `PinActivity` always.
- iOS: the cover on `willResignActive` (as now), also during a call. The cover of a call is not the lock up: the
  call's picture in picture stays over other apps under it (CALL-ON-TOP.md 8.1, task 53).
- Desktop: a locked window draws only the lock screen, so Alt-Tab, Mission Control and the taskbar preview show it.

**Block screenshots** (SEC-02) keeps Khandaq's windows out of screenshots and screen recordings where the system lets a
program ask for it. It sits in Settings > Privacy (13.2), per space: off in the main space, as Android has it today,
and on for a new second space, as its notifications start at off (F9, F17).
- Android: `FLAG_SECURE` on every window of the app, set from one `ActivityLifecycleCallbacks` in
  `onActivityCreated`, so no screen is missed and the setting is known before the first window draws; `PinActivity`
  always (A12).
- iOS: no API keeps a window out of a screenshot or a recording; the setting is not shown (n/a).
- Windows: `SetWindowDisplayAffinity(hwnd, WDA_EXCLUDEFROMCAPTURE)` on every top-level window, when it is made and when
  the setting changes (Windows 10 version 2004 and later; `WDA_MONITOR`, a black window, before it). The MinGW headers
  may lack the constant (0x11): defined beside the call if so.
- macOS: `NSWindow.sharingType = NSWindowSharingNone` on every window, in an Objective-C++ file beside
  `src/platform/*_osx.mm`. Assumption, checked by hand before PARITY says yes: captures through ScreenCaptureKit on
  recent macOS may not honour it; the setting's note says "most screen captures", not all.
- Linux: neither X11 nor Wayland lets a program ask for it (n/a).

### 9.8 Search, widgets, shortcuts, system search

In-app search covers the live space only. No client puts anything into Spotlight, Android app search, Windows Search,
widgets, quick actions, Siri suggestions or Handoff today; none may for the second space, and none
for the main space while the lock is on.

### 9.9 Files leaving the app

A file opened in another app or shared out of the second space is a temporary copy, removed when the space closes;
Android revokes its `FileProvider` grants then. Saving to the device's gallery or Downloads is the person's act and
leaves the space for good; the confirmation says so.

### 9.10 Clipboard

Text copied in the second space is marked sensitive (Android 13+ `EXTRA_IS_SENSITIVE`; iOS `localOnly` and an
expiry of 2 minutes) and is cleared when the space closes, if it is still ours and the system lets us.

### 9.11 Logs

No log line carries a space id, a profile name, a path of a space or a contact; the desktop log never names the
second space's profile.

## 10. Push and the relay

- Each space has its own preview key `M`, relay capability and push address. The main space keeps its `M` and
  capability.
- Today's push address carries the device's push token, so two spaces giving out the same address could be linked
  by any contact of both. **No push address given to a contact carries the
  token any more, for every space of every client (F10).** Each space gets a **route id** instead: the device asks the
  relay for one (`POST /route` with the token and the space's capability), gets 128 random bits, and publishes
  `https://push.khandaq.org/wake?r=<route id>`; a wake names the route id and the relay looks the token up. The relay
  can still link the spaces of one device, being the holder of the token; contacts cannot. A route id is revoked by
  the space that owns it, and a new one replaces it when the token changes.
- This changes the peer-to-peer push address, so it goes in stages by `PUSH_AUTH_ROLLOUT.md`:
  - **R1:** the relay serves `/route` and `wake?r=`; every client accepts the new shape from contacts (and the call
    kind of 9.4 in a preview). Nothing publishes it yet.
  - **R2:** phones publish route ids per contact (WAKE.md 2.1): a contact that says it wakes a route address
    (packet 190/04) gets the space's route address in place of the token address; the others keep the main
    space's token address and get nothing from the second space, which registers push only this way. Until
    16 December 2026 R2 waited for the accept share of the fleet, which the relay cannot measure.
  - **R3:** when no contact still sends wakes to a token address (measured at the relay), the old `/toxfcm/fcm.php`
    shape is turned off.
  These are the three steps `PUSH_AUTH_ROLLOUT.md` already plans for moving from `/toxfcm/fcm.php` to `/wake`
  ("Why the clients have not moved yet"): the route id rides on that move, so the fleet takes one accept step, not
  two. Until R2 the second space registers no push: its notifications exist only while it is open.
- Every change on the relay's server is made under `flock /run/lock/khandaq-deploy.lock` and through the lead.
- At level off nothing is registered, and any route id of the space is revoked at the relay.
- iOS: the notification extension cannot hide a push it received (that needs Apple's filtering entitlement), which is
  one more reason a space at off registers nothing. I10 planned that it find the space by trying each space's `M` (the
  tag of the preview tells which), from the second space's items in the Keychain group it shares with the app. **Taken
  back by the lead on 17 December 2026 (I4):** those items would tell anyone who copies the device's data that a second
  space exists, and its secret weighs more than its previews; the app writes none, the extension knows nothing of a
  second space, and a wake of the second space shows as the main space's generic one, as on Android (WAKE.md P9). A
  wake without a preview shows the generic text by WAKE.md P9, never more than the main space's level allows and nothing
  at its Off. Until the route ids of R2 the main
  space's address carries the token, which no revocation at the relay can take back, so at off the phone gives no
  address and deletes its push token (SEC-05, both phones since 16 December 2026): the address contacts hold then
  wakes nothing, and leaving off takes a new token, given to the contacts online as a new token always is. Android
  also drops a notification message that still comes at off before the FCM SDK draws it, and deletes the token the
  same way at Delete profile and Erase everything, before any is given out again (13.3). Apple's
  `com.apple.developer.usernotifications.filtering` entitlement, granted on request, would let the extension drop a
  push at off; it is not requested, which is the owner's call.
- Group wakes (packets 190/02, 190/03) are per space as the push address is.

## 11. A forgotten PIN

| Way | Opens | Shown on the lock screen |
|---|---|---|
| The profile password | The main space, where it has one (Android manual password, iOS password, desktop password): it opens the profile, and the person sets a new PIN. | Only when the main space has a password, which says nothing about a second space. |
| A recovery key | Its own space: the person sets a new PIN. | "Use a recovery key", always. Both recovery slots are tried, like the unlock slots. |
| Erase everything | Nothing: every space, the vault and the keys are erased, after a confirmation that holds the button for 3 s. | Always. |

The recovery key is 16 random bytes and one check byte (the first byte of their SHA-256), written as 28 characters
of Crockford base32 in seven groups of four. Reading it ignores case, spaces and hyphens, takes O as 0 and I or L as 1,
and maps Arabic-Indic digits as 5.2. It is offered when a space is made, and when the main space goes to level 2;
the person can decline, and is then told in one sentence that a forgotten PIN means that space is lost. A new key can
be made from inside the space; it replaces the old one.

The `.kbk` backup of Android (PRF-02) keeps data, not access, and stays as it is; a backup per space is PRF-02's next
step, not this task.

Android since 23.12.2026: the steps after a check count the app's absence as the lock does. Back after the
interval, a step after the check goes back to it, and what the check opened is overwritten: the new PIN after
Forgot PIN goes back to the PIN with Forgot PIN? under it; in Settings, the new PIN of Change the PIN, of another
format or of a second space goes back to the current PIN, as does a current PIN typed before the absence and
answered after it. The recovery key's page goes and the key stays held: the PIN of its space, as it is now, is
asked, and once it is right the same key shows again; on a page, Back leaves the key unseen, as Back on the key's
page does. The page of the lock takes no absence of the app, so before, it went on at its step, and whoever held
the phone after the interval chose the new PIN or saw the new key (`LockAwayStepsTest`, `LockAwayCountTest`).

Android since 23.12.2026: a new recovery key that could not be written leaves the lock as it was, with the key the
person has, the second space's slots, `key.bin` and `lock/bio.bin`. The page says "Nothing was written. Try again."
and asks the current PIN again; once it is right, the key is tried again. Before, the page went on to Set a PIN, and
a new PIN typed twice made a whole new lock in place of the one there was: the person's key and the second space's
PIN and key opened nothing any more, and at level 2 `key.bin` stayed sealed under the space key that was gone, so
after the next start the profile opened only with its password, where it had one. A whole new lock is made on a new
lock's page only (`LockRecoveryKeyUnwrittenTest`). Known edges: after Forgot PIN with the profile's password at
level 2, a `key.bin` that could not be written under the new space key is only logged, and the profile does not open
until Forgot PIN with the password is taken again; biometrics open with the slot copied into `lock/bio.bin`, which is
not checked against the vault, and every way of the lock keeps that copy right (Change the PIN, another format and a
recovery key keep the space key; the password and turning the lock off turn biometrics off).

iOS since 23.12.2026: likewise, a new key that could not be written is tried again by the PIN in force; before, its
next right answer opened New PIN, a change of the PIN, and no key came (`AirLockSettingsTests`).

iOS since 23.12.2026: a new lock and its recovery key are one write, as on Android. When it is refused, Set a PIN
turns no lock on, and Forgot PIN with the profile's password leaves the lock as it was, with its key and `key.bin`;
each says "Nothing was written. Try again." Before, the lock was written first and its key after: a key refused left
a new lock without a key, which Set a PIN turned on without a word and Forgot PIN left under those words
(`AirLockSettingsTests`, `LockRecoveryTests`).

iOS since 23.12.2026: after a recovery key, the new PIN and the space's new key are one write too, as on Android. When
it is refused, the PIN and the key the person had still open, and the page says "Nothing was written. Try again."
Before, the new PIN was written first and its key after: a key refused left the new PIN in force under those words
(`LockRecoveryTests`).

iOS since 23.12.2026: with no second space, the new PIN after a recovery key makes the lock anew around the space's
key, as the desktop does: a new salt and a binding key that answers, the level `key.bin` says, and the new key in the
same write. On a phone the vault came to in a backup (5.4), or whose key store lost the binding's key, the recovery
key now gives a PIN that opens; `key.bin`, and the Face ID copy where there is one, still open with the space's key.
Before, the new PIN was sealed under the binding that stayed behind, and every try said "Nothing was written. Try
again." With a second space the header stays, as before (`LockRecoveryTests`).

iOS since 23.12.2026: after the profile's password a second space stays (D14): the main space takes its new key, PIN
and recovery key under the header in force, and the second space's slots, folder, PIN and key stay as they were.
While they are kept, a new PIN after Forgot PIN that opens the other space is refused with the words of a weak one
(7.2), after a recovery key too. Before, the password made the lock anew and erased the second space, and the new PIN
after a recovery key could be the other space's (`LockRecoveryTests`). The second space is off in every client's
build, so no one sees this yet.

Android since 23.12.2026: likewise. With a second space there, the main space's new PIN after Forgot PIN, after its
recovery key or the profile's password, seals only the main space's slots, under the header and the binding's key in
force, and makes no new binding key (5.1); the second space's slots, folders, PIN and key stay. A new PIN that opens
the other space is refused with the words of a weak one, after either space's way back. Before, the main space's lock
was made anew and the second space erased, and a refused new PIN of the second space said "Nothing was written. Try
again." (`LockSecondSpaceTest`, `LockRecoveryWiringTest`).

iOS since 23.12.2026: Forgot PIN with the profile's password turns Face ID off, as on Android. The main space gets a
new key, and the Face ID copy goes with the write, with a second space there or not and whichever space the copy
opened; biometrics are the main space's again (9.1), and Face ID is offered once the person turns it on. A recovery
key keeps the space's key, and Face ID with it. Before, the copy stayed after the password: at the lock of the open
profile Face ID still opened with the main space's key of before, and the Lock screen showed it on
(`LockBiometricTests`, `LockRecoveryTests`).

No server, e-mail or contact takes part in recovery, and no way back opens a space without its PIN, its recovery key
or (main space) its password.

iOS since 23.12.2026, at the start of a profile at level 2: nothing of the profile is open there, its interval
neither, so from the new PIN after Forgot PIN to its key seen, any leave of the app counts as one past the interval,
as does the app found in the background as the new PIN comes, gone while the recovery key or the password was
answered. What the way back opened goes, with the password held and the new PIN typed so far, and the start asks the
PIN again, Forgot PIN under it. A new key written already stays kept unseen, also one whose write was still on its
way as the app left: the PIN of its space, as it is now, shows the same key again, and the profile opens after it;
the PIN of the other space shows nothing of it. Before, the start went on at its step, and whoever held the phone
after the person left chose the new PIN or saw the new key (`LockRecoveryTests`). At the lock of the open profile a
leave puts the cover up, and back the PIN is asked again, so Forgot PIN starts over there. The cover takes the new
key's page with it, and whatever else was open over the lock; the key stays kept unseen as at the start: the PIN of
its space shows it again, the lock opens once it is seen, and Face ID is not offered until then. Before, the cover left
the page's way on as it was: "I wrote it down" on a page left up, or its end coming after the leave, opened the lock
without the PIN. This is checked by test, the page shown as the app shows it, the app leaving and back
(`LockRecoveryTests`).

Known edges, not closed: what is typed in the second or two before the app leaves and answered after it counts as
typed by someone still there. The PIN opens the lock (Android) or the profile at the start (iOS), and the return
asks nothing for it. On iOS, at the lock of the open profile, a leave in the moment the new key's page is still coming
up may leave it up after the return (by reading): its way on opens nothing, and the key stays kept for the PIN of its
space. The new PIN after Forgot PIN, with a second space kept, stays under the header in force (every client): a
binding key that was lost (iOS, Android) or a pepper DPAPI no longer gives back (the desktop, 5.5) is not made again
there, so that PIN is not written, while the recovery key still opens. On iOS a binding key whose Keychain item is
still there but no longer opens in the Secure Enclave is not made again at all (by reading; assumed after a phone is
erased and restored from its own backup): a new key cannot be added beside the item, so the new PIN after Forgot PIN
is never written ("Nothing was written. Try again."). With no second space, Android makes a new binding key beside
the one in use and lets it take over only once the vault is written (5.1).

## 12. Moving chats between spaces

Not possible as a move. A contact is a friend of one keypair, and the history is in that space's database. What can
be done is to remove the contact in one space and send a friend request from the other: the contact then sees a new
ID asking, and, if they knew the old one, learns that both are the same person. That is the linkage the second space
exists to avoid, so the app offers no "move"; its help says how to re-add a contact and what the contact learns.
Copying the history along would need both spaces unlocked at once (D3) and is not proposed.

## 13. Settings

### 13.1 Per device and per space

| Setting | Scope |
|---|---|
| Lock on or off, input format, erase after 10 wrong tries | Device: the same in every space. |
| Biometrics | Device-wide target, one space at a time: turned on in the main space, or taken by the second space with "Unlock this space with biometrics" (9.1). |
| Its PIN, auto-lock interval, notification level, privacy (Block screenshots included, 9.7), themes, its account, recovery key | Per space. |
| Create a second space | Main space only. |
| Delete this space | Second space only. |

Auto-lock intervals, the same list on every client: immediately, 1, 5, 15, 30 minutes, 1 hour. A lock turned on for
the first time starts at 1 minute; an install that has a lock keeps its interval (14, F16). Today the clients differ:

| | Android | iOS | Desktop |
|---|---|---|---|
| Today | Immediately, 1, 5, 30 minutes; 1 minute by default | At once, 30 seconds, 1, 2, 5 minutes; at once by default | No lock |
| After A4, I4, D3 | The list above; 1 minute for a first lock | The same | The same |

Leaving the screen and the screen turning off both start it ("immediately" locks at either). On the desktop, leaving
the screen is the window minimized or closed to the tray, or the person idle for the interval, and the screen turning
off is the session locked or the computer asleep (D3). A lock is due when the monotonic or the wall clock says so,
whichever is first: early, never late. A manual Lock in every space: Android in the chat list header beside Settings (the redesign left it no main menu;
A4), iOS in the chat list
header, desktop in the menu, the tray and a shortcut.

The app leaving the screen between two sessions counts as any leaving (iOS since 23.12.2026). A restart of the
network, the second space opening, and a profile opening at a start at level 2 or at the sign-in start the next
session without asking, once the app is back or the profile opened; no session's lock sees the app leave meanwhile.
The moment is owed to the next session, which asks for the PIN as the interval says, as a lock that saw it would, and
a lock that asked at a restart still asks there. The PIN of a start at level 2 and the password typed at the sign-in,
once they opened the profile's secret or the profile, answer a leaving before them; a profile opened at the sign-in
by its key on this phone, moved in, restored or made answers none. A lock that left with its session watches nothing
more (`LockQuietTests`). Before, that session started open however long the app was away. Android keeps the moment
the app left for its whole process, and its network settings apply at the next start, which asks for the PIN: it has
no such gap.
Log out on You, the one way out of a profile after which the Android process goes on, counts for its lock as the end
of the process (26.12.2026, `LockAfterLogOutTest`): a profile opened again at the sign-in by its key on this phone
asks for the PIN first, whatever the interval, and its password typed there stands for the PIN, as at a start of the
app; before, the profile opened at Log in without the PIN. iOS does the same at every sign-in by the key (26.12.2026,
`LockQuietTests`): `LoginCoordinator.signIn` owes the session of a profile opened by its key a lock of long ago,
which the session puts up first, as it does for a lock that asked at a restart of the network (7.1); before, that
session started without the PIN at level 1. With a lock on, My profile says under Log out and in its question, for a
profile without a password, that only someone who knows the PIN, or the lock password, can get back into it
(`LogOutWordsWithLockTest`, iOS `YouScreenSnapshotTest`).

The desktop gets the lock the phones get: the same formats, delays, intervals, manual Lock, and biometrics where the
system has them (9.1). The profile password stays what it is: it encrypts the profile's file and is asked at sign-in,
unless Log in automatically keeps it in the system's key store. The PIN is the lock over an open profile; with both on,
the window opens at the lock screen.

### 13.2 Where they go

One entry on every client: **Settings > Privacy > Lock** (F15), a row with no value at its end that opens a screen
of its own (on the desktop a page in the pane of Settings, with Back, as Your colours opens), with the rows of 13.1
and 13.3 in the order of the table below; Privacy itself follows "One order, one set of names" of
[PARITY-settings.md](PARITY-settings.md). Settings > Privacy also carries Block screenshots (9.7). The profile
password stays in You > Password and PIN.

- Android: the PIN rows of `ProfileDetailsActivity` (App lock, Lock timeout) move to the Lock screen; the profile
  password stays where it is. The notification level in the notification settings. Done in A4
  (`AirLockSettingsActivity`), with Change the PIN of A3 and a note on what the lock keeps out of the recent apps.
  Redesign v2 (C11, 17.12.2026): the rows that open something carry the kit's glyphs, and Lock now (the lock by hand
  of the header of Chats) stands as the screen's main button under the first group while a lock with its PIN is on;
  the rows, their order, their groups and their words stay as the table has them.
  Password and PIN (26.12.2026) has a row Lock, in the words of the row of Privacy and with the lock's glyph, on a
  plate of its own under the profile password, which opens the same Lock screen (`PasswordAndPinLockRowTest`); in the
  second space Password and PIN opens the Lock screen itself, as before.
- iOS: the PIN, Lock and Face ID rows of `ProfileDetailsController` move to the Lock screen; the password stays, and
  Export profile is no longer repeated there (it stays in Settings > Profile transfer). The level replaces "show
  message preview" in `AirSettingsScreens`. Done in I4 (`AirLockSettingsController`, Lock timeout with the list, a note
  on the app switcher), with Change the PIN of I3; Lock by hand in the chat list header beside Settings, shown while a
  lock is on; during a call the PIN waits for the call's end, and the app switcher still sees the cover (9.7).
  Password and PIN (26.12.2026) has a row Lock, in the words of the row of Privacy and with the lock's glyph, on a
  plate of its own under the profile password, which opens the same Lock screen (`AirLockSettingsTests`); in the
  second space You has no Password and PIN, as before.
- Desktop: Settings > Privacy > Lock; the password stays on the "You" page (`airyou.cpp`). The level in the notification
  settings. "Open the profile only with the PIN" (level 2, 5.6) is a row of a lock that is set. Until the contract of
  10.12.2026 the rows stood in Privacy itself, after Hidden in groups, with no screen of their own.
- Themes are per space, and the lock screen follows the system in the default palette (7.1). Task 16 stores every
  appearance setting in the profile's store (Android `TRIFADatabaseGlobalsNew`, iOS `ProfileSettings`, the desktop's
  `Settings::savePersonal`), never in Android's default `SharedPreferences`, iOS `UserDefaults` or the desktop's
  `khandaq.ini`. The Lock screen sits in Privacy, apart from task 16's appearance screen, and the lock adds no
  appearance setting of its own.

**The Lock screen, row by row, on every client** (contract of 10.12.2026, item X-2 of the parity wave; approved by
main the same day, decision X-7). One order and one set of words; a row a platform cannot have is left out and
the rest keep their order. Every word in it is in the translation memory in all 37 languages but those marked new;
the desktop takes the phones' choices of row 2 as they are, its digits in the app's numerals (K5, 12.12.2026, in place
of "After %1 minute", "After %1 minutes" and "After %1 hour" with a placeholder).
A phone row opens a sheet or a list; a desktop row holds its control at its end (a switch, a menu, a button with the
verb: Change, Make, Create and Import, Delete, Erase everything). No heading over the first group: a heading "PIN" is
wrong for a lock that takes a password, and the screen is called Lock.

| # | Row | Line under it, choices | Shown | Today |
|---|---|---|---|---|
| 1 | App lock (switch) | "Khandaq asks for a PIN or a password when it opens, when you lock it and after the time below." | always; main space | Android until A4: "Ask for a PIN" under it and the sentence under the group, the heading "PIN" over it; iOS: "Ask for a PIN" with no line, "Khandaq asks for the PIN when you come back to it." under the group, the heading "PIN"; desktop: "Lock" until K5 (12.12.2026) |
| 2 | Lock timeout | Immediately, After 1 minute, After 5 minutes, After 15 minutes, After 30 minutes, After 1 hour (13.1); a phone's list of them ends with "Counted from the moment you leave Khandaq." | a lock is set | iOS: "At once"; desktop until K5: "Lock after" with "Immediately", "1 minute", "5 minutes" and so on |
| 3 | PIN or password | 6 digits, 4 digits, Password (in this order, 6 digits for a new lock) | set; main space | iOS: none (SEC-01, item I1) |
| 4 | Change the PIN; Change the lock password, when the lock takes a password | | set | iOS: Change the PIN only (I1) |
| 5 | Unlock with biometrics (Android), Unlock with Face ID or Unlock with Touch ID (iOS), Unlock with Touch ID (macOS) and Unlock with Windows Hello (Windows, new) when they come (SEC-03); in the second space Unlock this space with biometrics | "Your fingerprint or face, as the phone knows it, opens Khandaq. Khandaq never sees or keeps it."; in the second space the warning of 9.1 | set, where the system has them | Android until A4: after Erase after 10 wrong tries; desktop: none yet (O2, O3) |
| 6 | Open the profile only with the PIN | the phones: "After a restart, Khandaq stays offline until you enter the PIN. A copy of this phone's data cannot open the profile without the PIN."; the desktop: "... The profile's password is not kept in this computer's system credential store.", or "Set a password for the profile first, in My profile, Password." | set; main space | Android until A4: last of the group; desktop: after PIN or password until K5 |
| | the note under the group | what the lock keeps out of the recent apps (Android) or the app switcher (iOS); none on the desktop | set | the same |
| 7 | New recovery key | "Any earlier key will open nothing." | set | Android until A4: in the first group; desktop until K5 |
| 8 | Erase after 10 wrong tries (switch, off by default) | "After ten wrong tries in a row, everything Khandaq keeps on this device is erased." ("this computer" on the desktop: new) | set; main space | iOS: none (I1); desktop until K5: "... every profile on this computer is erased." |
| 9 | Create a second space; in the second space Delete this space, in the danger style | Create: "Its own chats, contacts and Khandaq ID, opened by its own PIN on the same lock screen."; Delete: "Its chats, contacts, files and settings are erased, and Khandaq returns to your other space, locked." | set, the spaces switch on (SEC-04); Delete in the second space only | Android until A4: "Its own PIN, ID, chats and settings" and "Its chats, contacts, files and settings on this phone"; desktop until K5: "Second space" with its own sentence, and Delete's question as its line |
| 10 | Erase everything, in the danger style | "Every profile on this device goes, with its chats, contacts, files and settings, and the lock." ("this computer" on the desktop) | always; main space | Android until A4: "This erases the lock and everything Khandaq keeps on this device. This cannot be undone.", before Create a second space (the question keeps those words) |

Rows 1 to 6 are one group, 7 and 8 the next (what a forgotten or guessed PIN leads to), 9 and 10 one group each, Erase
everything last as every destructive row of Settings is. The question each row asks is not part of this table.

**Setting and changing the lock, the words** (10.12.2026, main's word on the contract of that day). A phone asks in
steps with the keypad or the field, the desktop in a dialog with its fields; the title of a step or of the dialog, and
the label of a field, are these words, Android's set, which has a PIN and a password in every place and is in the
translation memory in all 37 languages:

| Where | PIN | Password | Today |
|---|---|---|---|
| A new lock, the title | Set a PIN | Set a password | iOS "Set PIN"; the desktop "Turn on the lock" until K5 (its verb stays Turn on) |
| Under it | "Choose a PIN of %1 digits. Later you can make it %2 digits or a password." | | iOS "After five wrong tries in a row, entry waits, longer each time." |
| A change, the new one | New PIN | New password | the same |
| The repetition | Repeat the PIN | Repeat the password | iOS "Confirm PIN"; the desktop "The same again" for both until K5 |
| The two differ | "The PINs do not match. Set it again." | "The passwords do not match. Set it again." | iOS "PINs did not match. Try again"; the desktop "The two do not match." for both until K5 |
| Before a change, the one in force | Enter the current PIN | Enter the current password | iOS "Enter your password" for the password; the desktop "Current PIN" and "Current password" until K5 |
| A new one refused (7.2) | "This PIN cannot be used. Choose another." | "This password cannot be used. Choose another." | the same |

Android's `air_pin_set_note`, the words of the PIN record before the vault ("A PIN cannot be recovered. If you forget
it, Khandaq opens again only after its data is cleared in the phone's settings, and that deletes the profile from this
phone."), shows no more: with the vault on, `PinActivity` shows it whenever a lock is set in another format than 6
digits, while a recovery key and the profile password now pass a forgotten PIN (11).

### 13.3 Making, changing, deleting

- **Create a second space** (main space): a new PIN of the device's format, refused by 7.2 if weak or the main one;
  a new ID or an imported profile (3.1); the recovery key; the notification level, at off. The entry looks the same
  whether a second space exists or not, and its warning, shown every time, says what will be erased and not whether
  anything is there: "This erases any other space on this device, with its chats, contacts, files and settings. Your
  current space is not touched." Making one when slot 1 holds a space erases that space: its slot is overwritten,
  which takes its key, and every folder under `spaces/` is deleted (F11).
- **Change the PIN** of the open space: its slot is re-wrapped under the same salt.
- **Forgot PIN** (11): the space a recovery key opened, or the main space after its password, takes a new PIN and a
  new recovery key in one write; the other space's slots stay as they are, and a new PIN that opens them is refused
  (7.2). With no second space the lock is made anew. Nothing of a space is erased.
- **Change the input format** (main space): every slot needs its PIN again, and the main space cannot ask for the
  second's, so it erases any second space, with the same warning shown every time.
- **Turn the lock off** (main space): the same; the vault, the binding and biometric keys go, and main returns to
  level 1 behaviour without a lock.
- **Delete this space** (second space): its PIN once more, then its folder, its slot (refilled with random bytes),
  its recovery slot and its route id at the relay are erased. When biometrics opened it, they are turned off, not
  moved to the main space. The app returns to the main space, locked.
- **Erase all data** (main space settings, and the lock screen): everything, with a warning shown every time: "This
  erases every space on this device, with its chats, contacts, files and settings, and the lock." Everything includes
  the photos chosen as chat wallpapers (task 16, stage 3, part 3, design/DESIGN.md "Your photo"), wherever each client
  keeps them: on the desktop the folder `wallpapers` under the local application data, which on Windows lies outside
  the settings, data and cache folders, so the erase takes it by itself (06.12.2026), and in a portable copy the
  folder `wallpapers` beside its profiles, whatever the copy's folder is called (13.12.2026: before, a portable copy's
  erase took the `wallpapers` of the local application data, an installed Khandaq's photos with it); on
  Android the folder `wallpapers` under `noBackupFilesDir`, outside the profile's folders, which Erase everything and
  deleting the profile take whole, with the lock (A11, 08.12.2026). On Android both leave one folder, empty: the start
  that finishes them asks whether a profile is there through `Context.getDir`, which makes the folder of the database,
  `app_dbs`, again, as on a new install, with nothing of the profile in it (23.12.2026). Deleting the main space's
  profile on Android (Delete profile) takes the lock whole too: the vault goes, and with it the second space's slots,
  so its PIN and its recovery key open nothing any more. Nothing in this design keeps a second space for a main
  profile deleted under it, and no way is left to reach it, so with the switch of S2 on it erases the second space as
  well, as Erase everything does (11): its folder `files/spaces/<id>` (its database, IOCipher container, Tox save,
  `key.bin` and settings), its wallpaper photos, its caches and its temporary copies; data that nothing can open any
  more does not stay on the phone (23.12.2026; before, its folder stayed until making a second space again erased
  every folder under `spaces/`). Without the switch nothing of it runs, as with the lock's own erase of the second
  space; the switch is off in every build. The sign-in page deletes nothing any more (level B of docs/KEEP-HISTORY.md,
  01.01.2027; its Delete and create new was the second such delete): Set aside and create new moves the profile into
  a folder of its own, at level 2 with the lock's folder, at level 1 with the lock dropped as with a delete, the keys
  of the Keystore kept either way; a second space is no part of it (below). Nothing a set aside takes with a profile
  as its own (`KeptProfiles.carried`) stays after Delete profile (level F of docs/KEEP-HISTORY.md, 02.01.2027; before,
  the note of level 2 and that of a password change that stopped stayed, and the next profile read them as its own).
  A profile set aside takes its pins with it (level H1 of docs/KEEP-HISTORY.md, 02.01.2027): the chats it pinned,
  Saved Messages unpinned and the pinned messages of its chats go into its profile.json as the member `pins`, beside
  its preferences and never among them (the version stays 1), leave the stores of the app with its preferences, and
  are put back, exactly those, when it opens. A profile.json of an earlier version holds no pins, and the pins stay
  as that version left them; an earlier version opens a profile.json with pins whole, without its pins. The state
  of its chats goes with it as well (level H1b of docs/KEEP-HISTORY.md, 02.01.2027): the stars of the chats, the
  places the chats were left, the topics of a group shown as messages, the circles played, what its groups show a
  new member, their hidden lists and their moderation go into its profile.json as the member `chatState`, file by
  file, each with the keys its store writes, and come back when it opens, only those keys, each into its own file;
  the mark of an import whose chats no start loaded yet goes with its preferences. profile.json is no copy: while
  the profile is set aside, what it holds is in no store of the app. Delete profile and Erase everything take the
  pins and the state of the chats of the profile in use, that mark, and the notification channels of the chats
  with a sound of their own, every chat's; a profile set aside keeps its pins and its state in its profile.json.
  What the profile left outside its folders goes as well (level H1c of docs/KEEP-HISTORY.md, 02.01.2027): Delete
  profile and Erase everything take the notifications of the main space, which name its chats and show the words of
  their messages (those of the second space stay, under tags of their own), the crash files, whose log of the app's
  process named its contacts and which no profile marks as its own, and the plain copies of the files it sent
  (`outgoing`). Delete profile leaves those copies while a profile is set aside, whose messages may point to its own
  copies in the same folder; Erase everything takes them whatever its delete of the profiles set aside left, with the
  link that waits for sign-in, but not the mark that Play was asked for the link of the install, so that link does
  not come a second time. A profile set aside takes the notifications of the main space away too, and the temporary
  plain copies of its files (`tmpdir`), which before stayed until a profile started. Delete profile and Erase
  everything delete the device's push token as well (Android, 02.01.2027), as Off does (10): the addresses the
  contacts of the profile hold carry it, and before, the next profile took the same one. The first step puts a mark
  in the device's preferences, in the commit of its own marker; each start of the main space deletes the token
  before it asks for one, and while the mark stands no token is kept or given out, the one a profile stored
  included, and no route id is asked for. A deletion that did not go is tried again at the next start; once one
  went, the mark goes and a new token is given out as a new token always is. A wake to an old address then answers
  410, and its sender marks it dead (WAKE.md W7). A Delete while a profile is set aside takes that profile's
  addresses too: its contacts wake nothing until it is opened again and its new token reaches them, each as it
  comes online. The second space reads no mark.
  The flag of Delete profile
  goes last, so a start cut short in the middle deletes the rest at the next start; a wipe that an exception stops,
  or a file the system refuses to delete, takes the flag all the same, since a flag kept there would delete the
  profile made after it at the next start, so what that wipe left stays on the phone, no later start tries again,
  and the person sees the first launch as after a whole delete (the sign-in page asking for a password, when the
  database itself stayed), with no word of what stayed (a known edge, 23.12.2026).
- **Before the switch of S2 goes on** (Android): the question of Delete profile says that the second space goes too,
  and Set aside and create new on the sign-in page takes the second space with the profile or says what becomes of
  it; today the question names this profile alone, and a profile set aside leaves the folder of its second space
  where it is.

## 14. Existing users

- Nobody's behaviour changes until they open the new settings, except that a PIN gets the delays of section 6 and the
  lock's rows move to Settings > Privacy > Lock (13.2).
- An install that has a lock keeps its interval. Every Android interval is in the new list; iOS 30 seconds and 2 minutes
  are not, and become immediately and 1 minute, so a lock never comes later than the person chose (F16).
- Android with a PIN: at the first right PIN after the update the vault is made (format 4, level 1, the Keystore
  binding, the current interval mapped down to the nearest new one), and the old PIN record is removed. A lock by the
  profile password alone stays as it is until the person sets a PIN.
- **Not before the way back.** Until a client has the recovery key and Forgot PIN (11), a binding key the key store
  loses would leave the person nothing but erasing the app's data: some phones invalidate Keystore keys when the
  screen lock is removed or changed, and restores and bugs of the phone lose them too. So the vault, the move above,
  new vaults, Change the PIN, biometrics (A5, which unwrap a slot of the vault) and level 2 (A7, whose `key.bin` opens
  with the main slot's `SK`) are behind a switch of the build, off by default, as the sending of large group files is
  (`LargeFileRules.GROUP_V2_SEND`): Android `AppLockHelper.LOCK_VAULT` since A3, iOS `LockSession.lockVault` since
  I3. With it off, the old PIN works as before.
  A11 turns it on together with the recovery path (done 08.12.2026), and I11 does the same on iOS (done: the
  recovery key, Forgot PIN at the lock and at the start of a profile at level 2, and Erase everything, LockErase); the
  device tests run with it on. The waits of section 6 apply before the vault: the old PIN waits too, since lock/state
  can cost a wait at most, never the lock, and a 4-digit PIN without waits is tried through in an afternoon.
- iOS with a PIN: the same at the first right PIN; the old PIN record is removed; the old attempt counters are
  carried into `lock/state`; intervals 30 s and 2 min map to immediately and 1 min; Face ID asks
  once to be bound. Since I3 the old counters go into `lock/state` at its first record whether the vault is on or off:
  the attempts of the current batch of ten as n, and what was left of the old lockout as the wait. The lockout of the
  builds before (a wall-clock deadline after each ten wrong PINs, and a log out) gives way to the waits of section 6.
  The vault counts by its file being there, not by reading it: with the file protection Complete it cannot be read
  while the phone is locked, and a start in the background must still find the lock. `lock/state` is readable from the
  first unlock on, so that a record kept from the app is never taken for one that failed.
- Desktop: no lock exists; nothing to move.
- The main space's data stays where it is, with its key as today (level 1). Level 2 is a separate choice with its
  own warning (5.6).
- Downgrading to a build without the vault: Android and iOS lose the lock (the old PIN keys are gone) but keep the
  data; a second space is unreachable from an older build. Said in the changelog under "important". A main space at
  level 2 keeps no copy an older build can read: it opens there with the profile password where it has one, and a
  "device key" profile does not open, so the way back to level 1 comes before a downgrade.

## 15. Vectors (`tools/spaces/`)

As `tools/updates/`: `spaces_reference.py` is the reference, `build_spaces_vectors.py` writes `spaces_vectors.json`
only when the reference and the answers written by hand agree, and `--check` fails on any difference. CI runs
`--check`; `--slow` also runs the Python Argon2id on the cases with the real parameters (two minutes and 150 MB
on a Mac), which CI leaves to the answers written by hand and libsodium.

- The reference is plain Python: Argon2id on `hashlib.blake2b`, ChaCha20, Poly1305 and HChaCha20 written out, HKDF
  on `hmac`. When a libsodium is found through `ctypes` (Homebrew here), every KDF and AEAD case is also checked
  against it, so the vectors stand on two implementations.
- Cases:
  - `normalize`: ASCII, Arabic-Indic, Extended Arabic-Indic and fullwidth digits; a wrong length. `passwords`: the
    bytes the KDF reads (NFC, UTF-8, nothing trimmed) and the rule of 5.2, a password in NFD among them.
  - `weak`: the refused PINs, and neighbours that are allowed.
  - `kdf`: Argon2id with small parameters (1 pass, 8 MiB) and with the real ones (3 passes, 64 MiB), against fixed
    salts. One anchor, computed while writing this contract with libsodium 1.0.22: PIN `123456`, salt `00 01 … 0f`,
    t = 3, m = 65536 KiB → `9b0a9f24be07d83998f657d86a216621de37af21b9d3133fab03035e94fd58ec`.
  - `hkdf`: the slot and recovery labels, and RFC 5869's case with an empty salt. The reference is also checked
    against RFC 9106's Argon2id vector, RFC 8439's ChaCha20 and Poly1305 and the HChaCha20 vector of the XChaCha draft.
  - `aead`: XChaCha20-Poly1305 seals, as libsodium's `crypto_aead_xchacha20poly1305_ietf`.
  - `vault`: whole 456-byte vaults with binding = none, of 6 digits, 4 digits and a password: the main PIN opens
    slot 0, the second PIN slot 1, a wrong PIN nothing, a random slot nothing, the recovery keys their slots; a PIN
    that would open the other slot is refused when set; a changed header byte fails every slot; `key.bin` under each
    `SK`. Their Argon2id parameters are small (1 or 2 passes, 256 KiB to 1 MiB) so that every client runs them quickly:
    a client reads the parameters a vault holds, and keeps the floor of 5.2 only when it makes one.
    In the file: `vaults`, `unlock`, `recovery_unlock`, `tampered`, `set_pin` and `key_bin`.
  - `recovery_key`: bytes to text, text with typos to bytes, a wrong check character.
  - `delay`: sequences of wrong and right tries with times, the wait after each, the 24-hour budget, the erase.
  - `clocks`: tries and lock-screen shows on boots one after another, with the monotonic and the wall time of each:
    the wall clock moved either way, a reboot in the middle of a wait, reboots with the wall clock forward, the time
    since the last write, reboots the boot id misses, the budget's day across days off, n kept across reboots.
  - `autolock`: interval, monotonic and wall time, due or not, clocks moved both ways. Either clock having counted
    the interval locks the space: the wall clock moved forward locks it sooner, moved back it does not keep it open,
    and a new boot finds it locked.
  - `notify`: level and event to title and body keys.
- Binding has no vectors (hardware); each client tests it with a round trip and with the key removed.
- Android's JVM unit tests have no native library: the `kdf` and `vault` cases run as an instrumented test on the
  emulator, the others in `src/test`.

## 16. Test plan

**Vectors** on every client (15).

**Unit tests** per client: vault write and read; slot re-wrap on a PIN change; refusal of a PIN that opens the other
slot; `key.bin`; the state file and its HMAC; migration of the old PIN record on each phone; the handoff file on
Android (expired, read twice, wrong key).

**Attempts to get around the lock**, by hand and, where it can be driven, by a test. Each on Android, iOS and one
desktop at least, with the second space present and absent:

1. A notification tap while locked: the lock first; then the chat only if the notification belongs to the space that
   was unlocked; a main notification is not opened inside the second space.
2. A link, a `tox:` URI, a shared file, a profile file opened while locked.
3. Back, Home and Escape on the lock; a process killed while locked; a reboot while the second space is open (main,
   locked, after it).
4. The app switcher and a screenshot of the recents screen.
5. A call to the main space while the second is open; a call to the second while it is open in the background, at
   each level; on the desktop, a call while the window is locked.
6. The clock moved forward and back during a wait and during an interval; the time zone changed; the device asleep
   for longer than the interval.
7. A new fingerprint or face enrolled; biometrics after the binding key is gone; the target moved to the second space
   and back, and the second space deleted while it was the target (biometrics off, not moved); the lock screen the
   same, button and timing, whichever space is the target; a cancelled prompt never opens a space.
8. The state file restored from an older copy; the vault restored from an older copy.
9. The binding key removed (Android key store loss, as on some MIUI updates): the lock says the key store failed and
   offers the recovery key and the profile password, naming no space.
10. Desktop IPC `activate` and `save` while locked; a second desktop instance started while locked.
11. In the main space: search, the badge, the notification history, the call log, Android's system notification
    settings, iOS Recents: nothing of the second space.
12. Timing: 200 wrong PINs, 200 main PINs and 200 second PINs on the emulator and on the desktop; the time to the
    verdict has the same distribution (the 600 ms floor).
13. A screen reader on the lock: nothing about spaces.
14. Memory, debug builds: after the second space locks, a heap dump holds neither its `SK` nor its profile secret
    (Android: the process is gone; iOS and desktop: checked).
15. An update from 0.2.98 with and without a PIN; with the old 4-digit PIN; with an iOS PIN interval of 30 s.
16. Block screenshots: on Android, every screen and a dialog from the first window on, by a test of the window flags
    and by hand with the system's screenshot; on Windows and macOS by hand with the system's screenshot, a screen
    recording and, on macOS, a recorder built on ScreenCaptureKit.
17. The lock screen, the password field and the biometric prompt in the system's light and dark, whatever the theme of
    either space; on iOS a test that the lock window's style follows the system, not the profile (7.1).

What cannot be tested in a container or an emulator is named in each pull request (real biometrics, StrongBox,
Secure Enclave, Windows Hello, a real reboot of a phone).

## 17. Commits

Each item is one commit (or pull request) for the lead, with its tests, its PARITY change and the language audit
clean.

**S0** (approved 3 December 2026):

- **C0** This contract and the PARITY rows of section 18: one docs commit.
- **V0** `tools/spaces/`: the reference, the vectors, `scripts/check-spaces-vectors.py` (15).
- Fixes that stand on their own, each a commit with a test that reproduces the problem, in any order:
  - **X1** Android: decrypted media never reach an unencrypted cache.
  - **X2** iOS: the notification extension reads only what it needs. No algorithm or key format changes: this is not
    the iOS crypto that waits for the owner (F4).
  - **X3** Desktop: removing or changing the profile password keeps the personal settings whole.
  - **X4** Desktop: deleting a profile that has a password asks for it.

**S1, the lock** (no second space yet):

| Android | iOS | Desktop |
|---|---|---|
| A1 JNI `crypto_pwhash` and XChaCha20-Poly1305 in `jni-c-toxcore`, native rebuild, instrumented vector test, Argon2id timed on real devices | I1 libsodium 1.0.18 for iOS, after the owner's yes (F4); full regression of toxcore; Argon2id timed. I2 to I7 wait for it | D1 `LockVault` in C++ on libsodium, DPAPI pepper on Windows, vector tests |
| A2 `LockVault` with the Keystore binding; `lock/state` | I2 `LockVault` with the Secure Enclave binding; `lock/state` | D2 Lock screen over the main window: keyboard, RTL, screen readers, the system's light or dark (7.1) |
| A3 `PinActivity`: 4, 6, password; delays; equal reactions; haptics; migration of the old PIN | I3 `EnterPinController`: the same; migration of the old PIN; monotonic clocks; the system's mode and the default palette, not the profile's theme (7.1) | D3 Triggers: idle, minimize to tray, screen lock (Windows `WTS_SESSION_LOCK`, macOS `com.apple.screenIsLocked`, logind `Lock`), wake from sleep; Settings > Privacy > Lock with the intervals |
| A4 Settings > Privacy > Lock: intervals, manual Lock, recents and `FLAG_SECURE` | I4 Settings > Privacy > Lock: intervals, manual Lock, the cover during calls; Export profile only in Profile transfer | D4 IPC and notifications gated by the lock; in-app banner by level |
| A5 Biometrics: the platform `BiometricPrompt` with a `CryptoObject`, API 28+; the PIN only on 8.x (F7); the target of 9.1 | I5 Face ID and Touch ID bound to a Keychain item; the target of 9.1 | D5 First a check that the MinGW build reaches Windows Hello (WinRT `KeyCredentialManager` or NCrypt's Passport provider) and a TPM key; Windows Hello if it does, else the PIN only and a PARITY note. macOS Touch ID once signed (owner) |
| A6 The four notification levels for the main space, lock-screen visibility | I6 The four levels; the extension's names by level | D6 The four levels; level 2 for the main space (the profile password under `SK`) |
| A7 Level 2 for the main space: no device-bound copies of the database key | I7 Level 2: no copy that opens the profile without the PIN | |

**SEC-02, Block screenshots**, at any time of S1, apart from the vault:

- **A12** Android: `FLAG_SECURE` on every window from one `ActivityLifecycleCallbacks`, the setting read before the
  first window draws (9.7); the switch in Settings > Privacy.
- **D11** Desktop: `WDA_EXCLUDEFROMCAPTURE` on Windows, `NSWindowSharingNone` on macOS, on every top-level window; the
  switch in Settings > Privacy, not shown on Linux.
- iOS: nothing to build (n/a).

**S2, the second space:**

| Relay and all | Android | iOS | Desktop |
|---|---|---|---|
| R1 `/route` and `wake?r=` on the relay (under the deploy lock, through the lead); every client accepts the new push address and a call kind in a preview | A8 Data roots per space: database, IOCipher, savedata, `SharedPreferences` backed by the space's database, caches | I8 The second space's profile folder outside `Documents/saves`, not listed; `UserDefaults` items into the profile; every file of the space in its folder, encrypted (F12) | D7 A profile in `spaces/<id>/`, not listed, never `currentProfile`, never in `CredentialStore` or the log |
| R2 Phones publish route ids for every space; calls send the call kind | A9 Create, delete, replace; `key.bin`; the automatic restart and its handoff (F14) | I9 Create, delete, replace; the switch by teardown; singletons reset | D8 Create, delete, replace; the switch through `Nexus` without the sign-in screen |
| R3 The token address turned off at the relay when no contact uses it | A10 Push identity per space; notification rules per space; neutral channels | I10 Push per space; the notification extension by space; CallKit per level; the sealed share inbox | D9 Files, voice notes, pasted images, avatars of the space in its folder and encrypted (F12) |
| | A11 Recovery keys and Erase everything | I11 Recovery keys and Erase everything | D10 Recovery keys and Erase everything |

Order on each client: the S0 fixes first; then S1 in its order; R1 before any client's S2 step that registers push;
S2 in its order. On the phones the vault of A3 and I3 is behind a switch of the build until A11 and I11 bring the
recovery key and Forgot PIN, which turn it on (14). iOS S1 starts only after the owner's yes on libsodium; X2 does not wait for it.

## 18. PARITY rows

[PARITY.md](PARITY.md) carries the task from this commit: SEC-01 now names the lock of this contract, and SEC-03 to
SEC-07 are new. Every mark is "no" until a client's step lands and is used by hand: the 4-digit PINs that Android and
iOS have today guard the screen only and do not meet SEC-01. SEC-02 (screenshots) joined the task on 4 December 2026:
Android is `part` until A12, Windows and macOS `no` until D11, iOS and Linux `n/a`.

| Id | Feature | Moves with |
|---|---|---|
| SEC-01 | Lock: PIN of 4 or 6 digits or a password, the vault, delays | A1 to A4, I1 to I4, D1 to D4 |
| SEC-02 | Keep the windows out of screenshots | A12, D11 |
| SEC-03 | Biometrics bound to a key, one target space | A5, I5, D5 |
| SEC-04 | A second space behind its own PIN on the same lock screen | A8, A9, I8, I9, D7, D8 |
| SEC-05 | Four notification levels per space | A6, A10, I6, I10, D4, D6 |
| SEC-06 | Forgotten PIN: profile password, recovery key, Erase everything | A11, I11, D10 |
| SEC-07 | Auto-lock and a manual Lock | A4, I4, D3 |

## 19. Forks

Decided by the lead on 3 December 2026:

| # | Question | Decision | Cost accepted |
|---|---|---|---|
| F1 | Is a locked second space online? | Offline. On the phones its wakes show by its own level; a call is a notification, answered by opening the space with its PIN (9.4) | Its messages wait on contacts' devices; a call connects only if the caller is still waiting |
| F2 | Is the main space online while the second is open? | Offline; the main space's push stays registered and shows by its level | Main contacts wait while the second space is open |
| F3 | Two spaces in one account | Not built: no isolation at any of the levels of 3.2, and the owner's condition is isolation at every level | None |
| F4 | KDF | Argon2id (64 MiB, 3 passes) and a step in the key store per guess; no PBKDF2 or Argon2i fallback | A native rebuild on Android; libsodium 1.0.18 under toxcore on iOS, which waits for the owner; iOS crypto is not touched until then |
| F5 | Main space protection | Level 1 by default, level 2 by choice | At level 1 the data key depends on the device, not on the PIN |
| F6 | Biometrics and the second space | The person decides: the main space by default; the second space can take them, one target at a time, key-bound, after a warning; the lock screen does not show the target | Whoever can make the person use their face or finger opens the target; the main space's own row tells whether it is the target (8) |
| F7 | Android biometrics | The platform's `BiometricPrompt`, API 28+, no `androidx.biometric` | No biometrics on Android 8.0 and 8.1; written in PARITY SEC-03 |
| F8 | Forgotten PIN | The profile password (main), a recovery key per space in fixed slots, Erase everything | A recovery key to keep somewhere |
| F9 | Second space's default level, and the levels | Off by default; the owner's four levels exactly: off, no text, no sender name (the text without the name), normal | A second-space user turns notifications on |
| F10 | Push addresses | Route ids for every space of every client, so no contact holds the device token; R1 to R3 by `PUSH_AUTH_ROLLOUT.md`; relay changes under the deploy lock, through the lead | The accept-before-emit staging before the second space gets any push |
| F11 | A second space made from the main one | Erases any earlier one; the warning, shown every time, says what is erased | A careless "create" loses the earlier space |
| F12 | Files of the second space on iOS and the desktop | Encrypted (iOS: under the space's key in objcTox's file storage and every reader, video through a resource loader; desktop: as avatars are) | The largest single piece of S2 on iOS |
| F13 | Erase after 10 wrong tries | Offered, off by default, erases every space (the owner's rule: no erasing without the person's own setting) | |
| F14 | Android switch | An automatic process restart, shown as a short transition | 1 to 3 s per switch; a call or a transfer ends with it (asked first); a same-process switch waits for a re-entrant TRIfA core, a project of its own |
| F15 | Where the lock sits in the settings (4 December) | Settings > Privacy > Lock on every client, in the order of the twelve sections; the profile password stays in You > Password and PIN | A person with a PIN today finds it in a new place |
| F16 | The interval of an existing lock, and the default (4 December) | An install keeps its interval; 1 minute only for a lock turned on for the first time; the iOS intervals missing from the list go to the next shorter one | An iOS lock at 30 s locks at once, one at 2 min after 1 min |
| F17 | Block screenshots by default (4 December) | Off in the main space, as today; on in a newly created second space | A second-space user who wants screenshots turns it off |

Still open:

| # | What | Who or when | What waits for it |
|---|---|---|---|
| O1 | libsodium 1.0.18 on iOS | The owner's yes | I1 to I11 |
| O2 | Developer ID signing of the macOS app | The owner (`DESKTOP-SIGNING.md`) | Touch ID and the Secure Enclave binding on macOS; binding 0 there until then |
| O3 | Windows Hello and a TPM key from the MinGW build | Checked in D5 (7 December 2026) as far as the computers at hand allow. MinGW-w64 has NCrypt and not WinRT's `KeyCredentialManager`, so the way is NCrypt's Microsoft Passport Key Storage Provider. `tools/spaces/hello-probe`, built with the Windows builder image's MinGW, opens that provider on the Windows node (Windows Server 2022, no TPM, Windows Hello not set up) and can make no key there (`NTE_BAD_KEYSET`). Left: the probe on a Windows 10 or 11 PC with Windows Hello (the owner's), and a TPM key on a computer that has a TPM | Windows biometrics: the PIN only until the probe passes (PARITY SEC-03); a per-guess binding on Windows: the DPAPI pepper until then |
| O4 | Argon2id time on phones | A1, I1 | The calibration of 5.2 |

## 20. New dependencies

None is added by this contract; each needs the owner's yes.

| Name | Version | Licence | Size | Why it cannot be done without it |
|---|---|---|---|---|
| libsodium for iOS (now 1.0.12, pulled by the toxcore pod) | 1.0.18, the version Android and Windows use | ISC | About the same as 1.0.12 | Argon2id came in 1.0.13, and F4 takes no fallback. CommonCrypto and CryptoKit have no Argon2. The CocoaPods trunk stops at 1.0.12, so a local podspec in `local_pod_repo/libsodium`, as toxcore has, at commit 45b09a607d596e40adbff9ab812e47d85175c053 of github.com (Android's). The owner said yes (O1); done in I1. |
| JNI functions in `jni-c-toxcore` | — | GPL, the project's | A few KB in the native library | Not a library: libsodium is linked already. Needs a native rebuild for every ABI. |
| macOS `LocalAuthentication.framework`, Security `SecAccessControl` | system | — | — | System frameworks; usable for keys only once the app is Developer ID signed with a Keychain access group (O2). |
| Windows Hello: WinRT `KeyCredentialManager`, or NCrypt's Microsoft Passport key storage provider; DPAPI (`crypt32`) | system | — | — | System libraries. NCrypt and DPAPI are in MinGW-w64; WinRT's `KeyCredentialManager` is not (D5, O3). |
| `androidx.biometric:biometric` | — | — | — | **Not added** (F7): the platform's `BiometricPrompt` from API 28 needs nothing. |
| libsecret (Linux) | — | — | — | **Not added**: a login-keyring secret is no hardware binding and adds little to the KDF. |
| Argon2 for the Python reference | — | — | — | **Not needed**: written on `hashlib.blake2b`; libsodium through `ctypes` only cross-checks when present. |
