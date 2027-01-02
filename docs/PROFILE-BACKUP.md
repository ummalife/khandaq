# The encrypted backup of a profile: one file for every Khandaq client (PRF-02)

Version 2 of the file, 12.12.2026, written against master `93f79e0b4` for item L1 of the parity audit of 10.12.2026
(PRF-02 "Encrypted backup of the whole profile", and the section of the backup that APP-07 waits for). It says what
the file holds, byte by byte, how it is protected, what a person sees when it is made and restored, and what each
client changes. Android's backup (`.kbk`, `BackupHelper.java`) is the start: its magic, its header first and body
after, its stream, its password sheet and its words stay; what only Android could read (its own database and media
store, carried as they are on disk) is replaced by content every client reads.

| File | What |
|---|---|
| `docs/PROFILE-BACKUP.md` | this document |
| `tools/profile-backup/profile_backup.py` | the reference (Python, standard library): version 2 written and read, every refusal, and version 1 as Android writes and reads it |
| `tools/profile-backup/build_profile_backup_vectors.py` | the cases; `python3 -I tools/profile-backup/build_profile_backup_vectors.py --check` checks the file below (`--slow` also runs the pure-Python Argon2id on the parameters a client writes) |
| `tools/profile-backup/profile_backup_vectors.json` | the vectors every client runs in its unit tests: 5 key derivations, 7 chunk streams, 5 whole backups with what a restore reads from them, 49 refusals, 4 edits of a stream of three chunks, Android's version 1 file with 9 cases |
| `tools/profile-backup/made_by_clients.json` | backups the clients' own writers made, with what the reference reads from them; every client restores or reads them in its unit tests; `python3 -I tools/profile-backup/made_by_clients.py --check` checks it, `--add` adds one |

The words MUST, SHOULD and MAY are used as usual. Where this document and the vectors disagree, the vectors win and
the document gets fixed. `docs/KHANDAQ_PASSWORD_BACKUP_DESIGN.md` was the plan of version 1 (its manifest was
planned as JSON and is binary in the code); section 2.6 here is version 1 as built.

## 0. What each client does today

Paths: A = `khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/`, Asorm =
`.../java/com/zoffcc/applications/sorm/`, I = `khandaq-ios/Antidote/`, O = `khandaq-ios/local_pod_repo/objcTox/Classes/`,
D = `khandaq-desktop/src/`.

| | Android | iOS | Desktop |
|---|---|---|---|
| Export profile | A sheet (A `SettingsTabFragment.java:1578-1611`): Make an encrypted backup (the verb), or Export the plain .tox file behind a warning and the device's credential (`PlaintextExportGate`) | The stored `save.tox` through the share sheet (I `SettingsTabCoordinator.swift:211-245`, O `Private/Manager/OCTManagerImpl.m:93-112`): encrypted with the profile's password (toxencryptsave); refused for a profile without a password, which opens only with this iPhone's key | `<name>.tox` copied as it is (D `model/profile/profileinfo.cpp:313-336`, `widget/air/airyou.cpp:1694-1730`): toxencryptsave with a password, plain without |
| The backup | `.kbk` version 1 (A `BackupHelper.java`): PBKDF2-HMAC-SHA256 (210,000) and AES-256-GCM over a binary manifest (the database key, the plain Tox save, two SHA-256), then the SQLCipher database and the IOCipher media store as they are on disk (A `PasswordBackupHelper.java:115-237`); file `khandaq-backup.kbk`, password of 8 characters at least | none | none |
| What it carries | The tables of the profile (messages, groups, the appearance document with its per-chat map, the block list, hidden members, drafts) and the received files and avatars in the media store. Not: files we sent and the files of Saved Messages (outside the media store, A `MainActivity.java:966`, `FavoritesChatHelper.java:418-475`), message pins, chat pins and favourites (SharedPreferences, A `MessagePins.java:25`, `ChatPins.java:31`), the photos of wallpapers (A `KqPhotoFolder.java:20-24`), the settings of the phone | | |
| Import profile | One row for both (A `ToxProfileImportHelper.java:327-417`): a file that begins with the magic asks for its password and restores (A `PasswordBackupHelper.java:276-368`, `HelperGeneric.java:5450-5556`); else a plain `.tox` replaces the profile; an encrypted `.tox` is refused | A `.tox` file (I `SettingsTabCoordinator.swift:249-294`): logs out, previews the file, asks a password or this iPhone's key, writes it (I `LoginCoordinator.swift:490-552`) | A `.tox` file (D `widget/air/airsettingspage.cpp:2885-2938`, `widget/loginscreen.cpp:1469-1570`): logs out, previews, copies only the `.tox` under a name of its own; never replaces a profile |
| Crypto linked and used | JCA (PBKDF2, AES-GCM, HMAC); libsodium 1.0.18 in `libjni-c-toxcore.so` through `khandaq_argon2id`, `khandaq_xchacha_seal`, `khandaq_xchacha_open` (A `MainActivity.java:4848-4868`, `LockCrypto.java`); HKDF-SHA256 (A `LockVault.java:320`) | libsodium (Argon2id, XChaCha20-Poly1305: O `Private/Manager/Lock/OCTLockCrypto.m:54-101`), CryptoKit (AES-GCM, HKDF, SHA-256: I `LockVault.swift:250`), toxencryptsave; iOS 15 | libsodium 1.0.18 on Windows and macOS (Argon2id, XChaCha20-Poly1305, HMAC-SHA256, SHA-256: D `persistence/lockvault.cpp:127-371`), toxencryptsave; no AES-GCM (`crypto_aead_aes256gcm` is not used and needs AES instructions, which libsodium 1.0.18 takes only on x86), OpenSSL linked on Windows alone, no PBKDF2 |

Restoring version 1 on Android had faults that this contract's rules (section 6) close; they are listed with the
Android work in section 10.1, closed there on 12.12.2026.

## 1. Decisions

| # | Decision | Why |
|---|---|---|
| B1 | One file, `.kbk`, made and read by every client; the first 7 bytes stay Android's magic `KHQBK1\n` and the byte after it says the version (1 Android's, 2 this one), the place Android's own design kept for a second key derivation | Import profile already tells a backup from a `.tox` file by these bytes on Android; an Android that knows only version 1 (0.2.108 and every build before Android's version 2) takes a version 2 file for a backup, asks its password and then refuses it ("Restore failed: unsupported KDF id 2", `BackupHelper.java:336-340`); it never takes it for a profile file |
| B2 | Version 2: Argon2id v1.3 (3 passes, 64 MiB, 1 lane) and HKDF-SHA256 make the keys; XChaCha20-Poly1305 (IETF) seals the content in chunks of 64 KiB | The lock's primitives, already linked and used on all three clients with shared vectors (`tools/spaces`); AES-GCM is not available to the desktop on every computer, and PBKDF2 nowhere but Android; no native rebuild of Android's library is needed |
| B3 | The content is the profile in a form every client writes and reads: the Tox save, the person's choices about people and chats, the appearance, the history as lines of JSON (a text as it travels), and the files by their SHA-256 | Android's database and media store open only in Android; a backup from one client restores on the others with its chats (PARITY rule 5, "Data made by one client is read by the others") |
| B4 | Only Android reads version 1 | It carries Android's own database; reading only its identity on the others would need AES-GCM on the desktop. A person with a version 1 file restores it on Android and makes a version 2 backup there (section 12, question 1) |
| B5 | Nothing of the device, and nothing a person does not hold, is in the file (section 5) | A backup is a copy of the person's identity and of what they hold, no more: no lock, no keys of the device, nothing of the second space, no push addresses of other people, no device settings |
| B6 | A restore reads, checks and stages everything before the profile on the device is touched, then swaps it in as one step | Android's version 1 restore wipes first and reports success after failed copies (section 10.1) |
| B7 | Files are in the backup by default (Include files, on); the photos of wallpapers only when the person ticks Include my photos (off) | Android's backup has always carried the received files; DESIGN.md: a photo leaves the device only when ticked |
| B8 | A new backup password follows the rule of every new password (at least 8 characters with a letter and a digit, `spaces_reference.password_problem`) | One rule for every password a person sets; Android asked only for 8 characters |

## 2. The file

### 2.1 Its first bytes

| Bytes | A file that is |
|---|---|
| `4B 48 51 42 4B 31 0A` (`KHQBK1\n`), then `01` | a version 1 backup (Android's, until it writes version 2) |
| the same 7 bytes, then `02` | a version 2 backup (this document) |
| the same 7 bytes, then any other byte | a backup of a newer version: refused as `newer` before a password is asked |
| `00 00 00 00 1F 1B ED 15` | a plain Tox save (`.tox`) |
| `toxEsave` | a Tox save encrypted by toxencryptsave |

Import profile (section 8) decides by these bytes alone, whatever the file is called (`kindOfFile` in the vectors).

### 2.2 Version 2: the header (64 bytes)

| Offset | Size | Field |
|---|---|---|
| 0 | 7 | magic `KHQBK1\n` |
| 7 | 1 | version `02` |
| 8 | 4 | Argon2id passes `t`, unsigned, big endian |
| 12 | 4 | Argon2id memory `m` in KiB, unsigned, big endian |
| 16 | 16 | salt, random |
| 32 | 16 | nonce prefix, random |
| 48 | 16 | password check (2.3) |

A writer writes `t = 3`, `m = 65536` (64 MiB), as the lock vault does (docs/DESIGN-spaces.md 5.2). A reader takes
`1 <= t <= 10` and `8 <= m <= 262144` (libsodium's own floor, and a ceiling that keeps a made-up header from asking a
phone for more memory than it has) and refuses anything else as `damaged` before running the key derivation. The
floor is low on purpose: only the writer's choice protects a file, and the vectors use small parameters.

### 2.3 Version 2: the keys

```
password bytes  P = UTF-8 of the password in Unicode NFC (nothing trimmed), spaces_reference.normalize_password
X               = Argon2id v1.3 (P, salt, t, m KiB, parallelism 1, 32 bytes)      libsodium crypto_pwhash, ALG_ARGON2ID13
data key        = HKDF-SHA256 (X, salt empty, info "khandaq backup v2 data", 32 bytes)
password check  = HKDF-SHA256 (X, salt empty, info "khandaq backup v2 check", 16 bytes)
```

HKDF is RFC 5869 with an empty salt, as the lock's `unlock_key` (`spaces_reference.hkdf_sha256`). The reader compares
the check with the header's in constant time: different means `wrong_password`, and no chunk is opened. The check
tells nothing a guesser could not learn from the first chunk; it lets the reader say "wrong password" apart from
"damaged".

### 2.4 Version 2: the chunks

After the header come the chunks, one after another, until the last:

| Size | Field |
|---|---|
| 1 | flag: `00` another chunk follows, `01` this is the last |
| 4 | `L`, the length of the plain text of this chunk, unsigned, big endian |
| `L` + 16 | the plain text sealed: XChaCha20-Poly1305 (IETF) ciphertext, then its 16-byte tag |

```
nonce of chunk i   = nonce prefix (16 bytes) || i as 8 bytes big endian       i = 0, 1, 2 ...
associated data    = the 64 bytes of the header || the flag byte
key                = the data key
```

- Every chunk but the last holds exactly 65536 bytes of plain text; the last holds 0 to 65536. Content whose length
  is a multiple of 65536 ends with an empty last chunk; empty content is one empty last chunk.
- The file ends right after the last chunk. A reader refuses as `damaged`: a flag other than 0 or 1, `L` above 65536,
  a chunk that is not last with `L` other than 65536, a chunk whose tag does not hold, a file that ends before a last
  chunk, any byte after it.
- What this gives: a changed byte anywhere (the header included, through the associated data and the check) is found
  at its chunk; chunks cannot be dropped, repeated, reordered or moved between files (the index is in the nonce, the
  header with its random salt and prefix is in every chunk); a cut file cannot pass for a whole one (the flag of the
  last chunk is sealed).
- The content is read and written as a stream: a client never holds more than a chunk of it in memory.

### 2.5 Version 2: the content and its sections

The plain text of the chunks, joined, is the content: sections one after another, nothing between them.

| Size | Field |
|---|---|
| 1 | kind |
| 1 | flags: bit 0 "needed" (a reader that does not know the kind refuses the file as `newer`); the other bits 0, ignored when read |
| 8 | length of the body, unsigned, big endian |
| length | body |

| Kind | Name | Times | Needed | Body | Largest body read |
|---|---|---|---|---|---|
| 1 | meta | once, first | yes | JSON object (4.1) | 64 KiB |
| 2 | identity | once, second | yes | the plain Tox save (4.2) | 64 MiB |
| 3 | profile | at most once | no | JSON object (4.3) | 4 MiB |
| 4 | avatar | at most once | no | the person's own picture, PNG or JPEG (4.4) | 1 MiB |
| 5 | appearance | at most once | no | a `.khandaq-appearance` file (4.5) | 2,162,688 bytes |
| 6 | chat-looks | at most once | no | JSON object (4.6) | 4 MiB |
| 7 | chat-picture | once a chat | no | 64 bytes of the chat's key in ASCII, then a JPEG (4.6) | 2 MiB + 64 |
| 8 | chat | once a chat | no | lines of JSON (4.7) | none |
| 9 | file | once a file | no | 32 bytes of SHA-256, then the file (4.8) | none |

- After meta and identity the known kinds come in the order of their number (3 before 4, every 8 before any 9).
  A known kind out of that order, twice where once is the rule, a chat or a file twice, or a section that runs past
  the end of the content is `damaged`.
- A kind this version does not know is skipped when its bit "needed" is 0, wherever it stands after the identity, and
  refuses the file as `newer` when it is 1. This is how the format grows without a version 3: a new kind of section,
  needed or not, and new keys in the JSON, which readers that do not know them leave out.
- Every JSON body and line is read as untrusted input, as Import appearance reads its file: UTF-8, no byte order mark,
  nesting at most 16 deep counted over the bytes before a parser runs, no NaN or Infinity, the last of two equal keys
  kept (as `json.loads`, `JSONSerialization`, `QJsonDocument` and `android.util.JsonReader` keep it), an object at
  the top; integers up to 2^53 - 1; no string holds a lone surrogate (`\ud800` without its pair is `damaged`). Keys this version does not know are left out, never kept and written again.

### 2.6 Version 1 (Android's until it writes version 2), frozen

No client writes version 1 once version 2 is in its release. Android goes on reading it, exactly as
`BackupHelper.readHeader` and `extractBlobs` read it now; the vectors pin it (`v1`), and Android's own `BackupHelper`
read the vector on a JVM when it was made.

| Field | Size |
|---|---|
| magic `KHQBK1\n` | 7 |
| version `01` (Android's "kdf id": PBKDF2-HMAC-SHA256) | 1 |
| PBKDF2 iterations, signed, big endian (written 210000; read 10,000 to 10,000,000) | 4 |
| salt length (written 16), big endian; salt | 2 + n |
| nonce length (written 12), big endian; nonce | 2 + n |
| length of the sealed manifest, signed, big endian (read 0 to 128 MiB) | 4 |
| the manifest sealed by AES-256-GCM (tag of 16 bytes); key PBKDF2-HMAC-SHA256 of the UTF-8 of the password as typed (no NFC), 32 bytes; associated data every byte before the length of the sealed manifest | n |
| length of the database, signed, big endian; the SQLCipher database as it is on disk | 8 + n |
| length of the media store, signed, big endian; the IOCipher store as it is on disk | 8 + n |

The manifest: version (2 bytes, 1), the time it was made (8, ms), Android's versionCode (4), the database key (2 +
UTF-8), the plain Tox save (4 + n, at most 64 MiB), SHA-256 of the database (32), SHA-256 of the media store (32),
every number big endian. A manifest that does not open is `wrong_password` (version 1 cannot tell a damaged header
from a wrong password); a manifest version other than 1, or a versionCode above the running app's, is `newer`; a
database that does not match its digest, or does not open with its key, is `damaged`. Bytes after the media store
are not read.

The media store (since 26.12.2026). Android wrote version 1 while the app ran: it hashed the database and the media
store in a pass of their own, then copied each to its end, so a store written to between the two (its journal
checkpointed as a file came in) never matched its digest, and one that grew went on past its length. Once the
manifest opened and the database matched, such a file is restored: a media store that does not match its digest,
is cut short or has a length that does not read comes as copied (exactly its length) only when IOCipher opens it
with the database key and SQLite's `integrity_check` says `ok`, and nothing else of it is ever read; otherwise, and
when a store that matches does not open with the key, the profile comes without its files: the first start makes
a new store, as for a new profile, and W27 says that the files were damaged. Only Android reads version 1 (B4).

## 3. Protection

1. **What protects the file is the password alone.** Nothing of it depends on the device: a backup opens on any
   device with its password, and without it on none. There is no recovery: no key is kept anywhere else, no hint is
   written into the file, and Khandaq can do nothing for a forgotten password. The sheet says so before the password
   is chosen (section 8).
2. **The cost of a guess** is one Argon2id run at 3 passes and 64 MiB (about half a second on a phone, as the lock
   vault), for each guess, offline: whoever holds a copy of the file can guess as long as they like, so the password
   rule (B8) and the sheet's sentence matter more than any count of tries. The app counts no tries for a backup and
   never waits between them: a wait would protect nothing a copy of the file does not already give away.
3. **A wrong password** is said under the field, in the words of the sign-in ("Wrong password. Check the keyboard
   language and Caps Lock."), the field keeps what was typed for the person to correct, and nothing else happens:
   nothing is read past the header, nothing is written, the profile on the device is not touched.
4. **Everything is sealed**, the names of the people and of the files included: before the password only the version,
   the two parameters of Argon2id, the salt, the prefix and the check can be read, and the size of the file.
5. **In memory:** the password is held in a byte or char buffer while the key derivation runs and then overwritten;
   `X`, the data key and the Tox save are overwritten when the backup is made or restored. No plain part of the backup
   is ever written to disk: the writer seals as it reads, the reader stages what it opens in a new profile in the client's own
   storage, encrypted as the client encrypts a profile (section 6), and removes it when the restore does not finish.
6. **Logs** name no password, key, path, file name, chat key, name or count of a person's things: at most the step
   that failed, a refusal code and a size in bytes.
7. **Where the file goes** is the person's choice, through the platform's own save (Android `ACTION_CREATE_DOCUMENT`,
   iOS the share sheet, the desktop `QFileDialog`): no automatic copy, no upload, no cloud folder by default. The
   iOS share sheet takes the sealed file from the temporary folder, which is removed when the sheet goes.

## 4. The sections

Keys are written as 64 hexadecimal digits in upper case: a person's public key, a group's chat id, a member's key in a
group, a file id, a SHA-256. Times are milliseconds since 1970-01-01 UTC, integers. Text is UTF-8.

### 4.1 meta

```json
{"format":"khandaq-backup","made":1765503600000,"client":"ios","app":"1.4.40","name":"User",
 "counts":{"chats":3,"messages":21,"files":2,"fileBytes":540}}
```

| Key | |
|---|---|
| `format` | `"khandaq-backup"`; anything else is `damaged` |
| `made` | when the backup was made |
| `client` | `"android"`, `"ios"` or `"desktop"` |
| `app` | the version of the app that made it, as its About says it, 1 to 64 bytes |
| `name` | the name the profile has on the device that made it (the desktop's and iOS's profile name; empty on Android), at most 255 bytes |
| `counts` | `chats`: chat sections; `messages`: lines after the headers of every chat, a line of a kind not known included; `files`: file sections; `fileBytes`: the bytes of those files |

Meta comes first so that a restore can show what the backup holds before reading the rest (section 8). The counts
must be those of the content; a reader checks them at the end and refuses the file as `damaged` when they are not.

### 4.2 identity

The plain Tox save of the profile as `tox_get_savedata` gives it (`00 00 00 00 1F 1B ED 15` first): the keys, the
nospam, the name, the status message, the contacts, the groups (NGC) and conferences with their own keys, the TCP
relays and nodes toxcore keeps. A reader checks the 8 first bytes, then loads it in toxcore without network (UDP, IPv6,
local discovery and hole punching off, TCP port 0: the desktop's `ProfileFile::read`) and refuses the file as
`damaged` when toxcore does not. The vectors' save is made from a secret key here and loads in toxcore 0.2.19 (its
public key and name read back).

Restored, the save is written the way the client keeps a save of a new profile: Android with `tox_pass_encrypt` under
a passphrase made from its database key (A `HelperGeneric.java:4234`), iOS with toxencryptsave under the profile's password or this iPhone's key, the desktop under the
profile's password (or plain for a profile the person makes without one, as today).

### 4.3 profile

```json
{"blocked":["919E1890...754E"]}
```

`blocked`: the keys this profile blocks, unique, at most 10,000 (Android `air_blocked_keys`, iOS the sealed part of
`air-local.json`, the desktop's local store). It is replaced as a whole by the restore.

`autoDeleteDefault`: the default timer of auto-delete in seconds (docs/AUTO-DELETE.md 8.3 and 10): 0 for off or a
period of auto-delete (whole minutes from 1 minute to 365 days).

`communityHintSeen`: `true` when the person pressed Got it on the card of Khandaq Community (docs/COMMUNITY-HINT.md
rule 9), and absent otherwise. A reader keeps it only when it is the JSON value `true`; any other value is left out and
the line is read without it (`communityHint.lines` of the vectors). A restore sets the mark and never clears it.

`onlineSeenBy`: who sees that the person is online, `"everyone"`, `"contacts"` or `"nobody"` (PRS-02,
docs/DESIGN-online-badge.md 12.9), written only once the profile changed the setting (its mark `changed`), and absent
otherwise. A reader keeps only these three values; any other is left out and the line is read without it
(`onlineSeenBy.lines` of the vectors), and an older reader skips the key. What contacts and members asked of us is not
in a backup: it comes again with their next packet.

### 4.4 avatar

The person's own picture as the profile keeps it, PNG or JPEG, at most 1 MiB. A client decodes it and writes it again
as it writes a picture the person chose (never the bytes as they come), and sends it to the contacts as after a
change of picture. Contacts' pictures are not in the backup: each contact sends theirs again when it connects.

### 4.5 appearance

The bytes of a `.khandaq-appearance` file, exactly as Export appearance writes one (`exchange.file_bytes`): the look
(`mode`, `theme`, `black`, `custom`, `background`, `density`, `type`), and `picture` with the photo of the wallpaper of
every chat only when Include my photos was on. A restore reads it with the reader of Import appearance
(`exchange.read_file`, its limits and refusals) and applies it as Apply does (`exchange.apply_look`). Its refusal does
not refuse the backup: a look of a newer version, or one that does not read, is not restored, the rest is, and the
end of the restore says so (section 8).

### 4.6 chat-looks and chat-picture

```json
{"chats":{"5F5A8619...4036":{"kind":"photo","photo":"a1b2c3d4e5f60718","dim":0.2,"blur":2},
          "88232141...1DC2":{"kind":"solid","colour":"#2F5D50","brightness":0}}}
```

`chats` is the per-chat map of the appearance document (design/DESIGN.md "Chat backgrounds"), which travels only in a
backup: its keys are the people one talks to. Each entry is read as a stored one is (`derive.read_background`): one
that cannot be drawn is none. A chat-picture section holds the photo of one chat's photo entry: the chat's key in 64
ASCII bytes, then the JPEG, written only when Include my photos was on. A restore decodes it and writes it again the
stage 3 way under a new id, and writes the entry with that id; a photo entry without its picture keeps its old id and
draws as none until the person chooses again, the rule of a photo entry without its file. At most 10,000 entries.

### 4.7 chat

One section per chat: lines of JSON, each ended by a line feed (no carriage return, no empty line, the last line ended
too), each at most 256 KiB. The first line is the chat; the lines after it are its messages in the order of their
`t`, equal times in the order the log shows them.

**The chat line**

| Key | Chats | Value |
|---|---|---|
| `chat` | all | `"person"`, `"group"` or `"saved"` (Saved Messages, at most one) |
| `key` | person, group | the person's public key, the group's chat id; never on saved |
| `alias` | person | the name the person gave the contact (Android `alias_name`, iOS `nickname`, the desktop's `alias`) |
| `note` | person | the desktop's note on a contact; a client without notes leaves it |
| `verified` | person | when the contact's key was checked |
| `name` | group | the group's title as this profile last knew it (toxcore brings the real one) |
| `selfName` | group | the name this profile uses in this group, when it differs from its own |
| `left` | group | true for a group this profile left and keeps in its list |
| `hidden` | group | the members whose messages this profile hides here (GRP-09) |
| `newMemberHistory` | group | `"visible"` or `"hidden"`: the founder's choice made on this device (DESIGN-history-new-members.md 1); only the founder's device has it |
| `signKey` | group | the seed (32 bytes) of this profile's history-signing key in this group (DESIGN-ngc-signed-history-sync.md), so that what it signs after the restore stays verified for the members; written by the clients that sign |
| `muted` | person, group | until when, or -1 for ever; absent: not muted |
| `sound` | person, group | the chat's own sound, by its id in docs/SOUNDS.md; an id a client does not know is the default |
| `pinned` | all | pinned in the chat list |
| `favourite` | person, group | among the favourites |
| `draft` | all | the words left in the field, without a reply |
| `topicDrafts` | group | the drafts of the group's topics (GRP-16): each topic by its id, 16 hexadecimal digits in upper case and not all 0, to the words left in its field, without a reply; 1 to 100 topics, each text 1 byte to 64 KiB, their words at most 64 KiB together. General's is `draft` |
| `autoDelete` | person | the timer of auto-delete (docs/AUTO-DELETE.md 8.3): its kept changes, oldest first, 1 to 16, each `{"period", "version", "at", "by", "default"}`: `period` 0 (off) or a period of auto-delete, `version` 1 to 2^32 - 1, `at` in Unix ms, `by` `"me"` or the person's key, `default` whether a default made it; the last is the timer of the chat |
| `autoDeleteOwn` | group | our own timer of auto-delete in the group, in seconds: 0 (off) or a period of auto-delete |

**A message line** is a text, a file or a call: exactly one of the keys `text`, `file`, `call`. A line with none of
them is a kind of a newer version: it is skipped and counted. A line with two is `damaged`.

| Key | Lines | Value |
|---|---|---|
| `t` | all | the time of the message: the one the client orders its log by and names in a reply's head (Android `sent_timestamp`, iOS `sortTimestamp` times 1000, the desktop's `timestamp`); of a row of a group's history that stands where it came (GRP-16, DESIGN-group-topics.md rule 33), the time it says (iOS `dateInterval` times 1000) |
| `from` | all | `"me"` for ours, else the author's key (a person's public key; in a group the member's key there); always `"me"` in Saved Messages |
| `name` | group | the author's name in the group when it came |
| `text` | text | the words as they travel, 1 to 65,536 bytes: a reply's head (`[KQ\|...]` to `[KQ/end]`) and the forward line (`↪ `) inside them as the sender wrote them; a restore reads them as it reads a text that came (tools/replies, tools/forwards) |
| `file` | file | `name` (1 to 255 bytes, as it came), `size` in bytes, `id` (the Tox file id of 32 bytes, which carries an album's or a circle's tag), and `sha256` when the file's bytes are in the backup |
| `call` | person | `seconds` it lasted, `answered` |
| `state` | ours, not saved, not calls | `"unsent"`, `"sent"`, `"delivered"` or `"read"` |
| `v3` | person, text | the message's msgV3 id (32 bytes) |
| `gid` | group, text | the group message id, 8 hexadecimal digits in upper case |
| `private` | group | the other member of a private line of the group: whom ours went to, whose came |
| `synced` | group, theirs | it came through the history of the group |
| `unconfirmed` | group, theirs | its author is not proved (shows "Author not confirmed") |
| `edited` | text | when it was last edited |
| `reply` | file | the head of the reply a file answers, as the client keeps it |
| `caption` | text | it is the caption of the file before it |
| `action` | text | a "/me" line (Tox's action type) |
| `pinned` | text, file | pinned in the chat |
| `reactions` | text, file | `[{"e": emoji, "by": [actor, ...]}]`, one entry an emoji, at most 64; at most 1,000 actors an emoji; an actor is `"me"`, a key, or a key by its hash (32 hexadecimal digits in upper case: the first 16 bytes of SHA-256 of the key in upper case, as the desktop and iOS keep actors in their local stores) when the writer holds no more than that |
| `expires` | person, group | the end of a message under auto-delete, Unix ms (docs/AUTO-DELETE.md 8.3); a backup never holds a message whose end has passed when it is written |
| `sentAt` | group, theirs, file | since 15.12.2026 (GRP-24, docs/LARGE-FILES.md section 12): the time the file said it was sent, Unix ms, not after `t`, which is when it came and where it stands; written by a client that keeps the two apart (the desktop's `file_transfers.sent_at`, iOS `tssent`); Android keeps the time the file said in `sent_timestamp`, its `t`, and writes none |
| `written` | group, theirs, text | since 16.12.2026 (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): the time the member's text said it was written (its author's `02 69`), Unix ms, not after `t`, which is when it came and where it stands; written when the client dated the text by it (Android `written_timestamp`, the desktop's `text_messages.sent_at`, iOS `tssent`), on no text of ours (its own `t` is when it was written), none of a person and none in Saved Messages |
| `captionWay` | group, ours, file | since 31.12.2026 (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): the way the caption of the file took as its first BEGIN went: the SHA-256 of the bytes it went in, in the fields of that BEGIN, 64 hexadecimal digits in upper case, or `""` when it went as texts, did not go, or there was none; none on a file that took no way. A restore applies it, `""` or the hash (4.7). Android writes it while the switch of the fields is on (off in its releases), and iOS while its own is on (since 01.01.2027, off in its releases); the desktop writes none |
| `captionOf` | group, text | since 31.12.2026 (GRP-37): on a row of such a caption, which never went as a text (no `gid`, not `"unsent"`), the `id` of the line of its file, in the same chat; written with `captionWay`; a restore applies it when that line is of a file of ours (4.7). Since 01.01.2027 on a member's text with no `gid` too, a row of the caption of a file of that member (`captionTail`): the `id` of the line of that file; a restore applies it when that line is of a file of the same member |
| `captionTail` | group, theirs, file | since 01.01.2027 (GRP-37, docs/LARGE-FILES.md section 11.4, The mark): the SHA-256 of the bytes the caption of the member's file came in, in the fields of a BEGIN or the tail of a record, 64 hexadecimal digits in upper case; none on a file whose caption did not come in them. A restore keeps it on the row of the file (4.7). Android writes it while the switch of the fields is on (off in its releases); iOS and the desktop write none |

Rules of a restore:

- A message is written as the client writes one that came or one it sent, with the time `t`, and never sent again:
  `"unsent"` is restored as not sent (the mark of a message that failed, with Send again), never into an outbox that
  sends by itself. A restored group message is never first-hand: the history of the group never serves it.
- A reply's head names the row it answers by the author's key tail and the time; on the new device the restored rows
  answer it as on the device that wrote it (the reply rules, tools/replies).
- A file with `sha256` takes the bytes of the file section of that hash, treated as a file that came from that chat
  (its name made safe as on receipt, its kind from its name and id as on receipt, never opened by itself). A file
  without `sha256`, or whose section is not in the backup, is restored as a file that is not here.
- An actor of a reaction given by its hash is made a key again where the client knows a contact or a member with that
  hash; where it does not, the reaction still counts it.
- Pins of messages are kept by the client in its own way (Android by row id, iOS by message id, the desktop by time
  and author): a restore makes them again for the rows it wrote.
- Keys of a line or a chat line that a client has no place for are left out (`note` on the phones); nothing else of a
  line is optional for a client that has the feature.
- A group's file of another member with `sentAt` is dated by it, never later than `t`, and stands at `t`; one without
  it is dated by `t` (docs/LARGE-FILES.md section 12). `sentAt` is kept when it reads (a whole number of 1 to `t`) and
  left out when it does not, on any other line too: never a refusal.
- A group's text of another member with `written` is dated by it, never later than `t`, and stands at `t`, as the text
  its author's `02 69` dated (docs/MESSAGE-TIME-AND-EDITS.md section 2.5); one without it is dated by `t`. `written` is
  kept when it reads (a whole number of 1 to `t`) and left out when it does not, on any other line too: never a
  refusal. A reader older than it (0.2.111 and before on the desktop and Android, 1.4.41 and before on iOS) leaves it
  out as a key it does not know and dates the text by `t`, as before.
- `captionWay` is kept when it reads (on a group's file of ours, `""` or 64 hexadecimal digits in upper case), and
  `captionOf` when it reads (on a group's text with no `gid` that is not `"unsent"`, of ours or, since 01.01.2027, of
  another member, 64 hexadecimal digits in upper case); each is left out when it does not, on any other line too:
  never a refusal. iOS keeps `captionOf` on a text of ours alone, as it applies none of a member's (`captionTail`,
  below). A restore applies the way, `""` or the hash, on every client that applies the keys. The device restored has
  none of the bytes a hash names (they are in no backup, docs/LARGE-FILES.md section 11.4): on Android that file goes
  as a file from before the switch goes, each BEGIN with no fields, and on iOS it goes to no one again, as no file of
  ours its restore writes does (section 11.4, One way a file). `captionOf` is applied when the line of the file it
  names, in the same chat, is of a file of ours; such a file whose line has no way, as in a backup made while a
  caption waited for the first BEGIN of its file, first takes the way `""`. While the switch of the fields is on,
  Android's restore keeps the way on the row of the file, the hash in small letters, and iOS's as its 32 bytes, or
  empty bytes for `""` (`beginCaptionTail`); at the end of the chat each gives each row of its caption the mark of
  the file's row (docs/LARGE-FILES.md section 11.4, The mark): a caption that went in the fields stands as sent, and
  one that did not go with its file as not sent, each with no Retry, Send again or Edit. A row whose file's line is
  not in the chat or is a member's, and every row with the switch off, is restored as a text of ours, as before, with
  no Retry or Send again: on its clock on Android, as delivered on iOS (10.3). The desktop leaves the keys out as keys
  it does not know (2.5) and restores such a row as a text of ours.
- `captionTail` is kept when it reads (on a group's file of another member, 64 hexadecimal digits in upper case) and
  left out when it does not, on any other line too: never a refusal. While the switch of the fields is on, Android
  writes it and `captionOf` for the caption of a member's file that came in the fields of a BEGIN or the tail of a
  record (docs/LARGE-FILES.md section 11.4, The mark), a row nothing proved too, with `"unconfirmed"` as before; its
  restore keeps the hash on the row of the file, in small letters, and, at the end of the chat, gives each row of a
  member whose `captionOf` names a file of that member in the chat, its line before or after it, the mark of that file's
  row. Such a caption stands under its file as before: a reply to the file or to a row of it quotes the label of the
  file's kind alone, a delete of the file takes the rows, no serve of the history sends them, and a later BEGIN or
  record of the file with the same tail writes the caption no second time, the author's proving the rows the restore
  wrote, those nothing proved too. A row nothing proved stays so, naming nobody. A row of a member whose line names a
  file of ours, of another member or one not in the chat, and every row with the switch off, is restored as a text of
  that member, as before. iOS and the desktop leave the keys out (2.5).
- The keys of auto-delete (`autoDeleteDefault`, `autoDelete`, `autoDeleteOwn`, `expires`) are kept when their value
  reads and left out when it does not, as a reader that does not know them leaves them: never a refusal. A restore
  writes no message whose `expires` is past at the moment it runs (an end exactly then is past) and says how many had
  ended ("%1 messages had been auto-deleted"); it writes the others with their end, and the timers as they were
  (docs/AUTO-DELETE.md 8.3; `auto_deleted` in the reference).
- `topicDrafts` (GRP-16, 27.12.2026) is kept whole when it reads and left out whole when it does not, one topic that
  does not read taking the others with it, as a reader that does not know the key leaves it: never a refusal. A writer
  puts the topics in the order of their ids, the smallest first, leaves out whole a draft that would make them more
  than 100 or their words more than 64 KiB and goes on with the next, and leaves out the drafts of the greatest ids
  while the chat line would be longer than 256 KiB. A restore writes each draft back as the draft of its topic, by its
  id; the topics themselves come again at the next join (docs/DESIGN-group-topics.md rule 21), and each draft is there
  when its topic is. An older Android, iOS (which keeps one draft a chat and shows no topic yet) and the desktop (which
  has no topics) leave the key out as one they do not know (2.5).

### 4.8 file

The SHA-256 of the file (32 bytes), then its bytes. A reader hashes them as they stream and refuses the file as
`damaged` when the hash is not the one written; a file whose hash no message names is not written anywhere. One
section per hash: the same photo forwarded to two chats is in the backup once.

## 5. What is in the backup and what is not

The rule: the backup holds the person's identity and what their device shows them of their own chats, no more. It
never holds what belongs to the device, what the person does not hold (another person's secrets, what was deleted),
or anything of the second space.

| In | Not in, and why |
|---|---|
| The Tox save: keys, name, status, contacts, groups and conferences with their own keys | The lock (PIN, password, vault, tries, recovery key, level 2): it belongs to the device; a restore leaves the device's lock as it is and never a lock that cannot open the restored profile (section 6) |
| The block list, hidden members, aliases, notes, mutes, chat sounds, pins, favourites, drafts | The settings of the device: notifications, sounds of the app, network, proxy, downloads, calls, language, interface size, read receipts and typing where the phones keep them per phone, Mirror video messages (SET-16), the double-tap reaction (MSG-45, docs/QUICK-REACTION.md section 4.4, though the desktop keeps it in `<profile>.ini`); nothing of `khandaq.ini` |
| The appearance and the per-chat map; the photos of wallpapers when ticked | The second space, all of it, not even that it exists (DESIGN-spaces.md); Export and Import are not offered in it |
| The history of every chat with its marks (edited, pinned, reactions, replies, forwards, captions, calls) | Messages deleted by their author or by the person (their marks of deletion too), the words an edit replaced (their author took them back; a restored message keeps its "edited" and no earlier versions, design/DESIGN.md "The history of an edit"), system lines (joins, leaves, renames), unread counts and the marks of the chat list, the place each chat was left at, a row from a push, which stands for a text that has not come yet ([PUSH_PREVIEWS.md](PUSH_PREVIEWS.md), "A text's preview in its chat") |
| The files that are on the device, when Include files is on; the person's own picture | Files that are not on the device (they stay "not here"), contacts' pictures (they send them again), files in transfer |
| | Push tokens and addresses, ours and other people's; relay lists; Khandaq Community's held files list; friend requests and group invitations not answered (they are sent again); the databases and caches as they are on disk; the history-signing keys of other members; logs |

## 6. Restoring

1. **Import profile** asks first, as today on each client (section 8), then the file picker. The file's first bytes
   decide (2.1): a `.tox` file goes the way it goes today; a backup of version 1 on iOS and the desktop is refused as
   `android_v1`; a backup of a version above 2 is refused as `newer`; a backup of version 2 asks for its password.
2. **The password**, checked against the header (2.3). Right: meta is read and the restore shows what the backup holds
   and what it replaces, and waits for Restore.
3. **Reading and staging.** The whole file is read and every chunk opened; every section is read and checked; the
   identity is loaded in toxcore; the history, the files and the pictures are written into a staging profile in the
   client's own encrypted storage (the profile's database and stores as the client makes them for a new profile),
   with a bar and Cancel. Free space is checked before (the size of the file, plus room for the staging copies) and
   a lack of it is said before anything is read. The profile on the device is not touched by any of this. Any
   refusal, Cancel, or an end of the app here leaves the device as it was and removes the staging profile.
4. **The swap.** When everything is staged, the profile is swapped in as one step: Android replaces its one profile
   (main space only, as Import profile does now): it stops toxcore and starts again, and at that start, before the
   database opens and before toxcore starts (where the password change's rekey runs), it sets the files of the profile
   aside, moves the staged database, store and save in by renaming, checks that they open, installs their key, sets
   the restored identity as the one this device expects, and only then removes the old files; a start cut short in the
   middle finishes the swap or undoes it. iOS and the desktop add the restored profile as a profile of its own and
   open it. A failure in the swap puts the old profile back. Nothing is reported as restored unless the swap finished.
5. **The same identity already here** (iOS, the desktop): the restore says so and asks to replace that profile; two
   profiles of one Tox ID never stand side by side.
6. **The password of the restored profile.** The backup's password is never stored and never made the profile's
   password by itself. Where the client keeps a profile password (iOS, the desktop), the restore ends in the step a
   profile coming in takes now: iOS a password or this iPhone's key, the desktop the password of a new profile (or none,
   which the desktop allows). Android keeps its database key as now.
7. **The lock** of the device stays as it is. A lock that holds the secret of the replaced profile (level 2) is moved
   to level 1 by the restore on Android and the person is told to turn level 2 on again; on iOS and the desktop a
   restored profile starts without level 2, as any new profile.
8. **At the end** the restore says what came back and what did not: the look of a newer version, the files the backup
   did not include, messages of a kind a newer version wrote.
9. **At the first start** the import of a profile on the first screen (Android's Move a profile from another device
   in `AirFirstLaunchActivity`, iOS's and the desktop's first screens) takes a backup as Import profile does: the
   same password sheet, the same staging, and the restored profile is the first one.
10. **Reading a newer or an older file.** Older: every version 2 file is read by every later reader. Newer: a version
   byte above 2 or an unknown needed section is refused as `newer` with the words of an update; an unknown section
   that is not needed, an unknown key or a message line of an unknown kind is skipped, and what was skipped is named
   at the end. A reader never writes back what it skipped.
11. **Khandaq Community** (docs/COMMUNITY-HINT.md section 6, 14.12.2026). A restored profile is not a new profile:
   it never joins the Community by itself, whether its save holds the group or not, and the mute the backup gives the
   group stays. Every client's restore sets the Community's marks `autoJoinDone` and `soundRestored` in the profile it
   writes, and `hintSeen` when the profile section carries `communityHintSeen`.
12. **Who sees that I'm online** (docs/DESIGN-online-badge.md 12.9, 22.12.2026). Every restore writes the setting the
   profile section carries, Everyone without the key, and its mark `changed`, before toxcore starts, so that every
   contact and member is told it again at the first connection; the import of a Tox save sets the mark too. What
   others asked is not restored. The time the Tox save kept of when each contact was last online shows approximately
   until their first link here, and a contact the save brought never reads as our own request that waits. Android
   (27.12.2026) keeps that time apart from its own dates, which it forgets then (`HelperFriend.forget_last_seen_dates`,
   `AirRequestStore.markRestored`).

## 7. Making a backup

1. **Export profile** offers the backup first and the `.tox` file under it (section 8), not during a call, only in
   the main space.
2. **The sheet**: the password twice, the rule of B8 said under the field it is about, Include files (N MB) on,
   Include my photos (N KB) off and shown only while a photo wallpaper's file is here; then Choose where to save.
   Android (27.12.2026): with the keyboard up, Include files stays whole in sight under the field that has the focus,
   from field to field; where the two do not fit together, the field comes first.
3. **A consistent copy.** The history is read in one read transaction (Android and the desktop: SQLite; iOS: one Realm
   read), the files that are being received or sent are left out (they count as not here), the Tox save is the live
   one (`tox_get_savedata`), all taken while nothing writes the profile's stores (the client pauses its own writers
   for the time of the read, not the network).
4. **Streaming.** Sections are written as they are read and sealed chunk by chunk into the place the person chose; the
   meta's counts are taken before (a first pass that counts) so that meta can come first. A file larger than the
   memory is never loaded whole.
5. **The file name** is `khandaq-backup-YYYY-MM-DD.kbk` (the date of the backup; nothing of the person in the name),
   offered to the person, who may change it. Android `ACTION_CREATE_DOCUMENT` with `application/octet-stream`; iOS the
   share sheet with a file of the type `org.khandaq.backup` (exported type, conforming to `public.data`, extension
   `kbk`); the desktop `QFileDialog` with the filter "Khandaq backup (*.kbk)". Import profile takes the file under any
   name.
6. **A backup that did not finish** (an error, Cancel, an end of the app) is removed where the platform lets the app
   remove what it wrote (Android `DocumentsContract.deleteDocument`, the desktop the file, iOS the temporary file),
   and is never reported as made; what came of it stands under Export profile (E21).
7. **Cost.** Argon2id runs once, off the main thread; the bar moves with the bytes written.

## 8. What a person sees

The words are English here; every one goes through the TM in 37 languages when the clients take them. "Exists" names
the string a client has today.

**Export profile**

| # | Where | Words | Exists |
|---|---|---|---|
| W1 | the sheet, title | Export profile | all three |
| W2 | its line | An encrypted backup carries the whole profile with its chats and files, under a password you choose. The .tox file carries only your ID and contacts, for moving to another Tox app. | new (Android's `settings_export_choose_message` says the `.tox` file has no password, untrue on iOS and the desktop) |
| W3 | its verb | Make an encrypted backup | Android `air_transfer_backup_verb` |
| W4 | under it | Export the .tox file | new (Android "Export the plain .tox file") |
| W5 | the backup sheet, title | Encrypted backup | Android `backup_password_title` |
| W6 | its line | This password protects the whole profile: messages, media and identity. If you lose it, the backup cannot be opened; there is no recovery. | Android `backup_password_warning` |
| W7 | fields | Backup password; Repeat password | Android `backup_password_enter`, `backup_password_confirm` |
| W8 | under the fields | At least 8 characters, with a letter and a digit. | desktop `StartPasswordRule` |
| W9 | refusals under the field | The password is shorter than 8 characters. / The password needs a letter and a digit. / The passwords do not match. | desktop `StartPasswordShort`, `StartPasswordWeak`, `StartPasswordMismatch` |
| W10 | switch | Include files (%1) | new; %1 a size such as 2.25 GB |
| W11 | its line | Photos, videos, voice messages and files of every chat that are on this device. | new |
| W12 | switch | Include my photos (%1) | new; %1 a size such as 340 KB |
| W13 | verb | Choose where to save | Android `air_backup_choose_place` |
| W14 | while it runs | Creating an encrypted backup | Android `backup_in_progress` |
| W15 | done, under Export profile | Backup created. | Android `backup_done` |
| W16 | failed, under Export profile | The backup was not made: there is not enough free space where it was to be saved. / The backup was not made: the file could not be written there. | new (Android says "Backup failed:" and a technical message) |

**Import profile**

| # | Where | Words | Exists |
|---|---|---|---|
| W17 | the question and the picker | as today on each client (Android `air_transfer_import_question`; iOS `import_profile` with `air_settings_import_message`; the desktop `SettingsImportTitle`) | all three |
| W18 | the password sheet, title | Restore backup | Android `restore_password_title` |
| W19 | its field; its verb | Backup password; Open | Android `restore_password_enter`; new verb |
| W20 | wrong password, under the field | Wrong password. Check the keyboard language and Caps Lock. | all three (sign-in) |
| W21 | what it holds, title | Restore this backup? | new |
| W22 | its line | Made %1 on %2: %3 chats, %4 files (%5). It replaces the profile on this device: its chats, files and settings of people go, and this one comes in their place. | new; %1 the day, %2 "Android", "iPhone" or "a computer", %3 %4 counts, %5 a size; iOS and the desktop say instead "It comes as a profile of its own; the profiles here stay." |
| W23 | its verb | Restore | new (danger on Android, ink on iOS and the desktop) |
| W24 | the same ID here (iOS, desktop) | This profile is already on this device. Replace it with the backup? | new; verb Replace (danger) |
| W25 | while it runs | Restoring the backup | Android `restore_in_progress` |
| W26 | done | Profile restored. | new (Android "Profile imported" / "Import complete. The app will restart now.") |
| W27 | done, what did not come | Your appearance was not restored: it was made by a newer version of Khandaq. / Some files were not in the backup; they show as not on this device. / %1 messages of a newer kind were left out. / The files in the backup were damaged and were not restored; they show as not on this device. | new; the last one Android's alone (a version 1 file, section 2.6) |
| W28 | the lock (Android, level 2) | Open the profile only with the PIN is off after the restore. Turn it on again in Settings, Privacy, Lock. | new; the row's words are `LockLevelTwo` of every client |
| W29 | the start after a restore that did not finish (Android) | The backup was not restored; the profile on this device is as it was. / The restore finishes the next time Khandaq starts. | new; Android's alone (its restore is finished by the next start); the second while the restore still waits, its last step failed after the swap (section 10.1); the step it stopped at goes to the log |

**Refusals** (section 9) under Import profile, each with Details (the code) where a client has it.

## 9. Refusals

| Code | When | Words |
|---|---|---|
| `not_backup` | a file that is neither a backup nor a Tox save | as today on each client for a file that is no profile ("The selected file does not look like a valid Tox profile (.tox)." Android; the desktop's `importProblemText` NotProfile) |
| `android_v1` | version 1 on iOS or the desktop | This backup was made by an older Khandaq for Android. Restore it on Android, then make a new backup there. (new) |
| `newer` | a version above 2, an unknown needed section; version 1 of a newer Android | This backup was made by a newer version of Khandaq. Update the app first. (Android `restore_too_new`, reworded) |
| `wrong_password` | the check does not match (version 1: the manifest does not open) | W20, under the field; the sheet stays |
| `damaged` | anything else: a header out of range, a chunk, a section, a line, a hash, the counts, a save toxcore does not load | The backup is damaged and cannot be restored. (new), Details: the code and the step |
| (space) | not enough free space for the restore | Not enough space: the backup needs %1, %2 free. (new, after the desktop's `FileNoSpace`) |

A refusal never changes anything on the device.

## 10. Per client

### 10.1 Android (first: it has version 1, the sheets and the words)

What changes:
- `BackupHelper.java:38-584`: keeps reading version 1 as it is (its `selfTest` and the `v1` vectors); version 2 in a
  class of its own beside it (header, keys, chunks, sections), on `LockCrypto.argon2id`, `LockCrypto.seal`/`open`
  (`MainActivity.java:4848-4868`, no native rebuild) and `LockVault.hkdfSha256` (`LockVault.java:320`); JVM tests on
  `LockVaultTestPrimitives` with every vector (the 64 MiB case on a device, as `LockCryptoNativeTest`).
- An exporter and an importer of the content: the orma tables (Asorm `Message.java`, `GroupMessage.java`,
  `FriendList.java`, `GroupDB.java`), the g_opts rows (`air_blocked_keys`, `group_hidden_members`, drafts,
  `appearance`), the SharedPreferences of pins and favourites (`MessagePins.java:25`, `ChatPins.java:31`), the files of
  the media store and the ones outside it (`outgoing/`, Saved Messages: `MainActivity.java:966`,
  `FavoritesChatHelper.java:418-475`), the wallpapers (`KqPhotoFolder.java`); Saved Messages' `rcvd_timestamp` in
  seconds (`FavoritesChatHelper.java:289`) read as such; `message_id = -1` rows restored as failed, never queued
  (`TrifaToxService.java:2926-2931`); group ids lower case in the database, upper case in the file.
- `PasswordBackupHelper.java:49-108`: the rule of B8 and its words (W8, W9), the two switches (W10 to W12);
  `:124-237`: version 2 through the exporter, the name `khandaq-backup-YYYY-MM-DD.kbk` (`:32`), the partial document
  removed on failure; `:255-270`: the restore's password in an `AirSheet` with W20 under the field (the old dialog
  goes); `:276-368`: version 1 as now, version 2 through the staging of section 6.
- The swap, against the faults of 0.2.108 (`HelperGeneric.java:5450-5556` of `946e6e2e0`): the restored identity was
  never re-anchored (`PREF_IDENTITY_REANCHOR_ONCE` was set only by the `.tox` import; `MainActivity.java:3626-3656` then
  blocked the session and the restored save stayed plain on disk); the tables were wiped before the copy and every
  failure was printed and followed by "Profile imported"; no rename into place; the wait for toxcore gave up after
  10 s and went on; the pins of the old rows stayed (`ChatResumeStore`, `MessagePins`). Closed on 12.12.2026
  (`ProfileRestore.java`): the version 1 file is read to its end and checked into staging beside the live files (its
  database and store opened with their key, the key and the save sealed by a Keystore key of their own) while the
  profile goes on; Khandaq then starts again, and the start, before the database and toxcore, renames the staged files
  in as section 6.4 says, the old ones set aside with their journals until the new ones open and their key is kept
  (`PasswordBackupHelper.finishPendingRestore`, `StartMainActivityWrapper.openProfile`); a failure, or a start cut
  short before the key, puts the profile back and says so; the restored identity is re-anchored once
  (`PREF_IDENTITY_REANCHOR_ONCE`), so its first start writes the save encrypted; the password's salt of the replaced
  profile goes unless the key is the same; the pins, the reading places and the played marks of old row ids go (the
  `.tox` import forgets the pins too); level 2 whose `key.bin` held another key goes to level 1 with W28.
- `ToxProfileImportHelper.java:353-358`: the version byte decides (2.1): 1 as now, 2 to the new restore, above 2
  refused before the password; at the first start too (`AirFirstLaunchActivity.onProfilePicked`, section 6.9), which
  had read every file as a Tox save.
- `SettingsTabFragment.java:1578-1611`: W2, W4; strings `strings.xml:40`, `:158-159`, `:667-683`.

What stays readable: every version 1 file Android wrote (restored as now, through the new swap).

On 26.12.2026 (a version 1 file of 0.2.108 or earlier was refused as "media (VFS) integrity check failed", the
exception's text shown as it was): its media store had changed between the writer's hash and its copy, the
database had not. Such a file is now restored as section 2.6 says (`ProfileRestore.stageV1`): the store as copied
only when `Probe.storeWhole` (IOCipher's page size, the database key, `PRAGMA integrity_check`) passes, at the
staging alone, never at the start; otherwise none, and the end of the restore says W27. Every refusal and failure
of a restore says its words of section 9, or W29 at the start after it, never an exception's text; the code and
the step go to the log. A manifest of another version is `newer`, as section 2.6 says (it was `damaged`). W29
says the second line when the restore still waits (`PasswordBackupHelper.restorePending`): the swap passed its
point of no return and the marks of the replaced profile were not written (the step `finishing`). The next start
of Khandaq finishes it: the start screen in a new process (`StartMainActivityWrapper.openProfile` calls
`finishPendingRestore`; in a process that has the profile open it waits for a cold start, and a start by itself
does not open the profile while a restore waits, `StartGate` row `WAITS`).

Done (12.12.2026): `BackupV2.java` (2.1 to 2.4: the header, the keys, the chunks written and read as a stream) and
`BackupContent.java` (2.5, 4: every section read with every rule, written as the reference lays it out) pass every
vector (`BackupV2Test`), and a file Android writes is read by the reference (`profile_backup.py --show`). The content
is laid out by `BackupExport.java` from `AndroidBackupSource.java` and built back by `AndroidBackupImport.java` into a
new database and media store at the start, then swapped in as section 6.4 says (`ProfileRestore.stageV2`, `build`).
Export profile writes version 2 only; Import profile reads both, at the first start too (6.9). Where Android differs, and why:
- A text of ours that was `"sent"` (no receipt yet) is restored as delivered: every row of ours without a receipt is
  sent again by Android's loops (`TrifaToxService`, `MessageDeliveryWatchdog`), and the rule of 4.7 says never sent
  again. `"unsent"` is restored as a text whose sending failed (Send again by hand), outside every loop; after the
  contact comes online it shows as waiting, never sent by itself. `"read"` is restored as delivered (the seen
  watermark of the conversation is not written).
- A "/me" line keeps toxcore's action type in its row as it comes (`TOX_MESSAGE_TYPE`: a text from a person, a live
  text of a group, a private one included), is written as `action` and restored as one (13.12.2026,
  `ToxVars.TOX_MESSAGE_TYPE.kept`, BackupActionLineTest); it shows as a plain text, as on iOS. A line of a group's
  history comes without a type and stays a text, as do the rows kept before: they lost the mark as they came, so a
  "/me" from the desktop or iOS was a text after a backup passed through Android. `note` has no place on Android.
- `signKey` is written but not restored: the app has no way to make the history-signing key from its seed, so the
  restored profile makes a new key in each group (its signed history goes on verifiable from there).
- The block list keeps Android's 1000 keys, the hidden members its 2000.
- A restored line of a group counts as synced, so the history of the group never serves it as first-hand.
- The identity is checked by its first bytes only before the swap (one toxcore runs in a process); the first start
  loads it, re-anchored once.

A long history: the export reads each chat once, 500 rows at a time (`AndroidBackupSource`), and what it lays out
waits until meta, which comes first with the counts, is written, in a file of the cache sealed with AES-256-GCM under
a key that lives only in memory (`BackupSpill`, 64 KiB a chunk), gone when the backup ends, made or not; so the
memory a backup takes is a page of rows and a chunk, whatever the history. A message that comes into the middle of a
chat's history while that chat is read (a group's history arriving) can be read twice or missed; one that comes at
its end cannot. Not tested by hand on a long history: the emulator had the demo world (30 messages) and a photo; the
JVM tests seal and read back several chunks.

On a device (14.12.2026): every backup of `made_by_clients.json` is built whole into the device's own database and
media store by the builder of the restore (`BackupRestoreDeviceTest`, androidTest): a row for every line, a call as the
call log keeps one, a text of theirs as one that came, a text not sent as failed, each group we are in active. It found
two faults of every restore of version 2, fixed then: a text of theirs came back as read (`read` is the receipt of
ours), and the list drew it in the holder it never fills, "..." in place of its words; a group we are in came back
inactive, and the first start of the restored profile left every group its save holds
(`HelperGroup.prune_stale_tox_groups`). The first start of the fixed version names the groups such a restore left, once (`RestoredGroupsHint`): toxcore dropped them from the save, so the person restores the same file again or joins an open group again by its key.

### 10.2 The desktop

What changes:
- A writer and a reader of version 2 on libsodium as `persistence/lockvault.cpp:127-371` uses it, and HKDF on
  `crypto_auth_hmacsha256` (the vault's); tests offscreen with every vector.
- The exporter and importer of the content: `persistence/history.cpp` (schema 19: `history`, `text_messages`,
  `file_transfers`, `system_messages` for calls, `notes` for Saved Messages, `deleted_messages` left out), the local
  store in `<profile>.ini` (`model/air/airlocalstore.cpp`: reactions with hashed actors made keys again from `authors`
  where they can be, edits and `editedAt` in seconds, pins, the group message ids of `wires`, delivered and read,
  blocked, mutes), `persistence/settings.cpp:1144-1272` (aliases, notes, favourites, pinned chats, hidden members,
  `selfNames`), `persistence/appearancedocument.cpp`, `persistence/wallpaperphotos.cpp`, the files at their
  `file_path` and in `<name>.saved/`.
- Export profile (`widget/air/airsettingspage.cpp:2858-2880`, `widget/air/airyou.cpp:1694-1730`): the sheet of W1 to
  W4 in place of the save dialog of a `.tox` file; the backup sheet.
- Import profile (`widget/air/airsettingspage.cpp:2885-2938`): the version byte decides; the restore stages into a
  new profile folder and ends in `LoginScreen::confirmMoveIn` (`widget/loginscreen.cpp:1544-1570`) with the name of
  meta made unique (`model/air/airstart.cpp:161-189`) and the step of a new profile's password; W24 for an ID that is
  a profile here (today a `.tox` file of a profile that is here comes in as a second profile of that ID).
- `platform/fileopenrouter.cpp:48` and `model/links/linkrouter.cpp:205`: a `.kbk` opened with the app goes to Import
  profile as a `.tox` does.
- Words in `widget/air/airstrings.cpp`.

What stays readable: nothing to keep (no backup before); `.tox` files as now.

As built (12.12.2026): `persistence/profilebackup.cpp` (the file and every rule of sections 2 and 4, on the strict
JSON reader `model/air/airstrictjson.h` that Import appearance reads with), `persistence/profilebackupexport.cpp`
(what goes in, taken on the main thread; hashed, counted and sealed off it) and `persistence/profilebackuprestore.cpp`
(the staging folder `restore-<id>.staging` in the folder of the profiles, held by a lock file while it stages, so
that one a crash or a kill left goes at the next restore; then the swap: a profile of its own, or in
place of the profile of the same ID, whose files are set aside and put back when the swap fails); the sheets in
`widget/air/airbackup.cpp` and the pages of the start window (`widget/loginscreen.cpp`), which ask the password of
the restored profile on the page of step 2. What the desktop has no place for, and leaves out: a chat's `draft` (the
desktop keeps drafts in memory only), `signKey` (it signs no history), `left` (it keeps no group it left), `name` of a
group (toxcore brings it), `private` of a file and the `caption` mark on reading (a caption is the album's: its tag
and its place say it). It knows a profile of the same ID by the profile the import began from, by the save of a
profile without a password, and by the owner file of the folder of a profile's wallpapers; a profile with a password
it never opened with a photo wallpaper is not known, and the backup comes beside it. Restored files of chats go to the
download folder of Settings under names of their own, as files that come; those of Saved Messages to `<name>.saved/`.
A text of ours "sent" to a person is restored as delivered (the desktop has no state between delivered and waiting
to go, and a restored text never goes again); a group text of ours "delivered" with one confirmation, the member unknown; hidden members the desktop
keeps for the profile, not for a group, go into the group whose history or members name them, the others into the
first group.

### 10.3 iOS

What changes:
- A writer and a reader of version 2 on `SodiumLockPrimitives` (Argon2id, XChaCha20-Poly1305) and CryptoKit's HKDF
  (`LockVault.swift:41-60`, `:250`); tests in the simulator with every vector.
- The exporter and importer: Realm (O `Public/Manager/Objects/OCTMessageAbstract.h`, `OCTMessageText.h`,
  `OCTMessageFile.h`, `OCTMessageCall.h`, `OCTChat.h`, `OCTFriend.h`; `dateInterval` and `sortTimestamp` in seconds made
  ms; `reactionsJSON` and its `-OWN-` as `"me"`; `editedTimestamp` in seconds; `groupSenderPubkey` upper case for
  texts, lower case for files), `air-local.json` (I `AirLocalStores.swift:262-342`: mutes, sounds, verified, and in its
  sealed part the block list and hidden members, which never leave the device otherwise: the backup is the way they
  travel), UserDefaults keyed by the local chat UUID (I `UserDefaultsManager.swift:27-160` pins and favourites,
  `ChatPrivateController.swift:5510-5533` message pins) re-keyed by the chat's key in the file, the appearance in
  `ProfileSettings` (I `ThemeAppearance.swift:918-926`) and `wallpapers/` (I `ChatWallpaperPhotos.swift:25-63`), the
  own avatar (`OCTSettingsStorageObject.userAvatarData`), the files under `files/`.
- Export profile (I `SettingsTabCoordinator.swift:211-245`): the sheet of W1 to W4 (a profile without a password can
  make a backup, which carries the plain save under the backup's password: the reason for "Set a password first" does
  not hold for it); the backup through the share sheet with `org.khandaq.backup` declared in Info.plist.
- Import profile (I `SettingsTabCoordinator.swift:249-294`): the document picker's file is told by its first bytes
  (today `url.isToxURL()`), then the restore of section 6, ending in the step a plain profile file takes now
  (I `LoginCoordinator.swift:490-552`, `AppCoordinator.swift:343-352`); W24 for an ID that is a profile here.
- Words in `en.lproj/Localizable.strings`.

What stays readable: nothing to keep (no backup before); `.tox` files as now.

As built (12.12.2026): the file in `ProfileBackupFormat.swift` (2.1 to 2.4 on `SodiumLockPrimitives` and
`LockVault.hkdfSha256`, read and written as a stream) and `ProfileBackupContent.swift` (2.5 and 4, every rule, the JSON on
`KQStrictJSON`, which now says which strings held a lone surrogate so that a text refuses them); a message as a line and
back in `ProfileBackupRows.swift` (seconds made milliseconds, `-OWN-` made `"me"`, keys in upper case); the export in
`ProfileBackupGather.swift` (Realm, air-local.json with its sealed block list and hidden members, the pins and stars of
UserDefaults by the chat's key, the look and its photos) and `ProfileBackupExport.swift` (every file hashed to be
counted, then sealed and hashed again; a file that changed fails the backup); the restore in `ProfileBackupRestore.swift`:
the file read to its end into `restore-staging/<id>` beside `saves`, laid out as objcTox keeps a profile (the save under
the new password or this iPhone's key, the database made by objcTox's `restoreDatabaseWithConfiguration` with the rows,
air-local.json, `files`, `wallpapers`, the look and the picture in the settings of the database), then moved into
`saves` as a profile of its own, or in place of the profile of the same ID, whose folder is set aside and put back when
the move fails; the pins and stars go into UserDefaults once the folder is in. Where iOS differs, and why:
- `"sent"` is restored as delivered and `"read"` as delivered (no loop sends a delivered text again); `"unsent"` waits
  in air-local.json as a text the network refused, with Send again, never as a row of Realm, and the export writes such
  a text back as an `"unsent"` line in its place by time.
- Every restored row is marked (`OCTMessageAbstract.restoredFromBackup`, schema 50) and the history of a group never
  serves one: not in the 130 minutes, not in a new member's history, not when it is asked for by its id.
- A group's row of theirs that came through the history (`synced`) is restored as one (`groupHistorySync`): until its
  author proves it, it shows "Author not confirmed", as such rows do on iOS. One that came live keeps its author's key in
  the place of a contact's sender, so it is never taken for ours.
- The same ID is found for the profile the import came from and for the profiles this iPhone's key opens; a profile with
  a password says nothing of its ID without it.
- `selfName`, `left`, `newMemberHistory` and `signKey` are neither written nor restored (the save holds the group's own
  name and keys; iOS keeps no choice of new members' history); `note` has no place on iOS.
- A restored profile never joins Khandaq Community by itself: it is not a new profile, and its groups come with its save
  (section 6, rule 11, for every client).

### 10.4 The order of work

1. This contract (docs and vectors), merged first.
2. Android (emulator): version 2 written and read, version 1 still read, the faults of 10.1 closed; a backup made
   and restored on the emulator, a version 1 file of 0.2.108 restored.
3. The desktop (offscreen, Windows, Linux) and iOS (simulator), in parallel: each passes every vector, then restores
   the Android backup of step 2 and makes one of its own.
4. By hand across the clients (the Definition of done): a backup made on each client restored on the two others, with
   chats of a person and of a group, Saved Messages, a photo, a voice message, a reply, a reaction, an edited message,
   a pinned chat, a muted chat, a blocked key, a look with a photo, and a wrong password on each.
5. APP-07's section of the backup is sections 4.5 to 4.6 of this file: it closes with step 4 on every client.
6. PARITY.md PRF-02 and APP-07 to `yes` per client as each is used by hand.

## 11. The vectors

`profile_backup_vectors.json`, made by `build_profile_backup_vectors.py` from plain bytes (fixed salts and nonces from
labels, a Tox save made from a secret key here):

- `kdf`: password, its NFC UTF-8, salt, `t`, `m`, `X`, the data key and the check; the last case has the parameters a
  client writes (its answer is libsodium's; `--slow` checks it with the pure-Python Argon2id). When the builder finds
  a libsodium, every case is checked against it too, with the chunks of a whole backup and the save's public key.
- `passwords`: the rule of a new backup password.
- `chunks`: content of 0, 1, 100, 65535, 65536, 65537 and 131077 bytes sealed with `sealedWith`; the whole file when
  small, else its size, SHA-256, header and last 40 bytes. A client seals the same content with its writer (a test
  hook gives it the salt and prefix) and compares, then reads it back.
- `backups`: whole files and what a restore reads from them (`reads`): the identity alone; everything (profile,
  avatar, look with its photo, chat looks, a chat picture, a person with texts, a reply, a forward, reactions by key,
  by hash and ours, a photo with a caption, a voice message answering it, a file not here, two calls, a line of a
  newer kind, an unsent text, an action; a group with a pinned text, ours delivered, a synced unconfirmed one, a
  private line each way, a file not here; Saved Messages; two files); an unknown optional section; a look of a newer
  version; no files.
- `refusals`: 49 files and their codes (wrong password, a space after it, a newer version, the header and its
  parameters, a changed salt, a changed byte, tag, flag or length of a chunk, a short chunk that is not the last, a
  cut, a byte after the end, every rule of sections 2.5, 4.1 to 4.8, a lone surrogate in a text); `multiChunk`: drop, swap, cut after and mark last on a file of three chunks.
- `kindOfFile`: the first bytes and what Import profile does with them.
- `v1`: Android's version 1 file (a password with a decomposed letter, read without NFC), its key, manifest and
  digests, and how each client takes it; when Android restores it, what comes of its media store (`store`: `kept`
  or `empty`, section 2.6).
- `autoDelete` (since 14.12.2026): `lines`, 34 lines of the profile section, chat lines and message lines with the
  keys of auto-delete and what a reader keeps of each (a default, a person's timer and our own timer of 0 and of
  periods; values under a minute, not whole minutes, above a year, of another type; 16 and 17 changes, none, a change
  by another key or by the person's key in lower case, of version 0 or 2^32, at 0, without `default`; a person's timer
  on a group and our own on a person; the end of a text, a file and a call, of 0, of 2^53, in Saved Messages);
  `backup`, a whole file with every key, what a restore reads from it, and what a restore at `now` writes (`written`,
  the `t` of the messages of each chat) and how many had ended (`autoDeleted`: one an hour before, one at that very
  millisecond, one a millisecond before; the one a millisecond after is written; Saved Messages keep theirs). 20
  mutants of the reader's auto-delete part (each bound, the key of `by` in any case, a timer on the other kind of
  chat, an end at `now` taken as alive, the count) each make `--check` fail. The desktop reads every line and the
  backup (`test_profilebackup`) and restores the backup at `now` (`test_profilebackuprestore`, the moment given by
  `Request::nowMs`): the rows written, their ends and the count; Android reads every line and the backup
  (`BackupV2Test`).
- `fileSent` (since 15.12.2026, GRP-24): `lines`, 9 message lines with `sentAt` and what a reader keeps of each: a
  member's file of a group that said a time before it came, or the time it came; after it came, 0, a string, a
  fraction; on a file of ours, on a member's text, on a file of a person.
- `textWritten` (since 16.12.2026, MSG-35): `lines`, 11 message lines with `written` and what a reader keeps of each: a
  member's text of a group written before it came, or the moment it came, with `sentAt` beside it (left out);
  after it came, 0, a string, a fraction; on a text of ours, on a member's file, on a text of a person, in Saved
  Messages. Android (`BackupGroupTextWrittenTest`), the desktop (`test_profilebackup`) and iOS
  (`ProfileBackupFormatTests`) read every line as the reference does.
- `captionWay` (since 31.12.2026, GRP-37): `lines`, 15 message lines of a group with `captionWay` or `captionOf` and
  what a reader keeps of each: kept, the way of a caption that went in the fields and of one that did not go there
  (`""`), each of which a restore applies, the file a row of such a caption names, sent and delivered; left out, a hash
  in small letters or of 63 digits, `true`, the way on a text of ours, the file named on a file of ours, the way on a
  member's file, on a text of ours with a `gid` or not sent, in small letters, in a chat with a person, in Saved
  Messages (the file named on a member's text: `captionTail`, below). `restore`, the 11 lines of a group's chat, what a
  reader keeps of them (`reads`) and what a restore applies of them (`applies`, by the index of each line): the way of
  each file of ours whose line has one, `""` or the hash, and `""` of a file of ours with no way that a row names; the
  mark of each row of the caption of such a file, one before its file's line too; a row that names a file not in the
  chat and one that names a member's file, each as before. Android (`BackupCaptionWayTest`) and, since 01.01.2027, iOS
  (`BackupCaptionWayTests`, `BackupCaptionWayRestoreTests`) read every line as the reference does and restore the chat
  of `restore` as `applies` says. 9 mutants of the reference's part (the way left out; the way kept on a member's file;
  the file named kept with a `gid` or on a text not sent; a hash not applied, or applied as `""`; no `""` for a file of
  ours with no way that a row names; the mark only of a file with the way `""`; a member's file with no way taken for
  one of ours) each make `--check` fail.
- `captionTail` (since 01.01.2027, GRP-37): `lines`, 14 message lines of a group with `captionTail` or `captionOf` on a
  member's line and what a reader keeps of each: kept, the tail of a member's caption on the line of its file, the file
  a row of that caption names, one nothing proved (`unconfirmed`) and one that came through the history (`synced`); left
  out, a tail in small letters, of 63 digits or `""`, the tail on a file of ours or on a member's text, the file named
  on a member's text with a `gid`, on a member's file or in small letters, in a chat with a person, in Saved Messages.
  `restore`, the 15 lines of a group's chat, what a reader keeps of them (`reads`) and what a restore applies of them
  (`applies`, by the index of each line): `ways`, none; `tails`, the tail of each member's file whose line has one;
  `marks`, the mark of each row of a member that names a file of that member in the chat, one before its file's line,
  one nothing proved, one whose file has no tail (a write cut short before its mark) and one of another member of its
  own file; a row of a member that names the file of another member, a file of ours or a file not in the chat, each as
  before. Android (`BackupCaptionWayTest`) reads every line as the reference does and restores the chat of `restore` as
  `applies` says; iOS (`BackupCaptionWayTests`, since 01.01.2027) reads every line as the reference does but for
  `captionTail` and the file a member's row names, which it leaves out. 10 mutants of the reference's part (the tail
  left out, kept on a file of ours or in small letters; the file named kept on a member's text with a `gid`, or left out
  on a member's text; no tail applied; no mark of a member's row; the mark by the file's id alone, whoever its author; a
  member's row taken for one of ours; the mark only of a file with its tail) each make `--check` fail.
- `topicDrafts` (since 27.12.2026, GRP-16): `lines`, 18 chat lines with `topicDrafts` and what a reader keeps of each:
  kept, two topics, a line feed and a word in Arabic, no draft of General beside it, 100 topics, one topic of 64 KiB;
  left out, 101 topics, 64 KiB and 1 byte together, no topic, an id in small letters, of 15 and 17 digits, of 16
  zeros, empty words, words that are not a text, one topic that does not read beside one that does, a list, on a
  person's line, in Saved Messages. Android (`BackupTopicDraftsTest`) reads every line as the reference does. 7
  mutants of the reference's part (the kind of chat, 101 topics, none, an id in small letters, of zeros, no bound
  together, a part of the key kept) each make `--check` fail.

`made_by_clients.json`, made by `made_by_clients.py` from files a client wrote (not from plain bytes): each backup
with its client, password, file, the public key of its ID and what the reference reads from it, in the shape of
`backups` above. The desktop restores each of the other clients' into a profile folder (`test_profilebackuprestore`:
the same ID, every line of every chat with its words and time, a text not sent as failed, the files it holds in the
download folder, one it does not as not here); Android reads each as the reference does (`BackupV2Test`) and writes
the lines of the other clients' into its database in memory (`BackupOtherClientsRestoreTest`: a row for every line but
a call, whose row is written in the app's strings, with its words, time and side, a text not sent as failed, never sent
by itself); iOS stages them in `ProfileBackupRestoreTests` (`testBackupsOfTheOtherClientsRestoreHere`, the paths and
passwords in `KHANDAQ_BACKUP_CROSS`, on the simulator: Android's and the desktop's every line a row, a text not
sent a failed send with Send again, as 10.3 keeps it). Since 12.12.2026: two backups iOS made, its Export profile by
hand in the simulator (the restored walk profile: two people, a group, Saved Messages, the look, two files, a text not
sent) and its writer in a test (a person with a file, an edit, a pin and reactions). Since 13.12.2026, each at its
writer's own cost (3 passes, 64 MiB, a random salt): one Android's writer made in a test (`BackupMadeByAndroidTest`:
AndroidBackupSource on Android's rows, a person with texts both ways, an edit, a reaction, a "/me" line, a photo of ours
pinned and a text not sent, a group with a member's text, a "/me" line of ours and our text, Saved Messages; no call,
which a unit test cannot read back; the two "/me" lines since 13.12.2026, once Android kept the action type; since
31.12.2026 the group has a photo of ours, its bytes in the backup, whose caption did not go with it, with `captionWay`
and `captionOf`, written with the switch of the fields on), and
one the desktop's writer made in a test (`test_profilebackupexport`, `aBackupForTheOtherClients`: the lines `gather`
lays out, a person with a note and a check of their key, a reaction, an edit, a photo pinned, a call, a "/me" line and a
text not sent, a group with a member hidden, a reaction by the hash of a key, a private line and a synced line not
confirmed, Saved Messages with a note and a file). The desktop's did not come out of its Export profile: `gather` needs
a running toxcore. Since 14.12.2026, one Android's Export profile made by hand on the emulator (the desktop's backup
restored there, then exported: a person with a call and a text not sent, a group with a member hidden, Saved Messages
with a file), which the desktop restores in `test_profilebackuprestore`; on a device Android builds every backup of
the file into its own database (`BackupRestoreDeviceTest`, 10.1).

How they were checked when made (12.12.2026): every KDF case, the chunks of the whole backup and the save's public key
against libsodium 1.0.22; the parameters a client writes by the pure-Python Argon2id (`--slow`); the version 1 file
read by Android's own `BackupHelper` on a JVM (its manifest and digests, and the password in NFC refused); the
made-up save loaded by toxcore 0.2.19 without network (its public key and name read back); the pure-Python AES-GCM
against an independent implementation; and 18 mutants of the reference (a label of HKDF, the flag left out of the
associated data, bytes after the end, a short chunk that is not the last, the nonce's byte order, the order of
messages and of sections, the counts, a needed section skipped, the password without NFC, Argon2id passes 0, version
1's associated data, the hash of a key in lower case, any avatar, a call in a group, a lone surrogate, a newer
version 1, a file's hash) each make `--check` fail.

## 12. Open for the owner

1. **Version 1 on iOS and the desktop.** This contract restores Android's old backups on Android only (B4). Reading
   their identity on iOS (CryptoKit has AES-GCM) and the desktop (libsodium's AES-GCM only on computers with AES
   instructions, or OpenSSL, linked on Windows alone) is possible but not planned; say if a person with only an
   iPhone or a computer and an old `.kbk` should be served.
2. **Include files on by default** (B7) makes large backups on phones full of media; the alternative is off by
   default with the size shown.
3. **The words** W2, W4, W10 to W12, W16, W19, W21 to W29 and the refusals are new and go through the TM.
