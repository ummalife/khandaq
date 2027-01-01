# Keeping the history through updates (SYS-08)

The rule (the owner, 01.01.2027): an update never loses the history of a profile or resets its settings. No update,
downgrade or failed open makes them vanish, and no client destroys a copy of the history it kept. This document holds
the rules every client follows and, for each platform, how it follows them and what it leaves. The section of iOS is
below; Android and the desktop add theirs with their own changes ([PARITY.md](PARITY.md), SYS-08).

| File | What |
|---|---|
| `docs/KEEP-HISTORY.md` | this document |
| `tools/keep-history/build_keep_vectors.py` | the reference of the rules: the names of the copies, the copies a start takes back, what a start does with each, the rule of duplicates and, for iOS, how a failed open reads; `--check` holds `keep_vectors.json` to it |
| `tools/keep-history/keep_vectors.json` | the cases the tests of the clients read |
| `tools/keep-history/check_store_schema.py` | the builds of iOS that went to TestFlight with the schema of their database, and the checks before a build goes to testers or to the App Store (section 6) |
| `tools/keep-history/ios_builds.json` | the records of those builds |

The words MUST and MUST NOT are used as usual. Where this document and the reference disagree, the reference and its
cases win and the document is corrected.

## 1. Why

On 01.01.2027 a person on iOS wrote that after an update from the App Store, reached through the site, all their
conversations were gone. Read in its source, the build the App Store sold that day (1.4.45, schema 56 of the database)
does this with a database that a build of TestFlight of a higher schema (57 or 59) wrote: Realm opens no file with a
schema below the one that last wrote it, and the build then moved the file aside as `database.corrupt` and started with
an empty database; a second failed open of the same build removed that copy before it moved the next file aside. The
person's phone was not looked at: that their history went this way is what the code does on that path, not something
seen on the phone.

## 2. The rules

Every client MUST:

1. **Remove nothing of the history by itself.** The database of a profile, a copy of it and the key that opens them go
   only by a step the person takes to remove the profile or its data (Delete profile, Erase everything, a space the
   person deletes), never because an open failed, an update came or a start ended.
2. **Replace nothing silently.** A database that does not open is kept under a name of its own before an empty one
   takes its place, never over an earlier copy, and the person is told once, in the app.
3. **Leave a database a newer version wrote as it is.** The start stops and says that a newer version wrote the history
   and that updating opens it; nothing in the folder of the profile changes.
4. **Bring back what was kept aside.** Each start tries to take a kept copy back, into the database or in its place with
   what the database held since, and tells the person once when it came back. A copy that cannot come back now (no
   room, a newer version wrote it, tries that did not end) stays for a later start. The copy itself stays after it came
   back.
5. **Keep a message once, and lose none for it.** A message of a copy that the database holds goes in no second time,
   by the rule of duplicates (section 5); in any other case both stay: a message shown twice is better than one lost.
6. **Keep the settings with the history.** The settings of the profile that live in its database come back with it: a
   copy taken back in place of the database keeps its own, and the database adds what the copy lacks.

## 3. The names of the copies

The reference's "names" and "candidates":

- A copy kept aside is `<database>.kept-<time>`; a copy taken back, kept as it was, `<database>.restored-<time>`; a
  database made in place of a copy, kept once the copy took its place again, `<database>.fallback-<time>`. The time is
  UTC to the second, `YYYYMMDDTHHMMSSZ`. A name that an entry of the folder has, whatever its case, takes a number:
  `-2`, `-3` and on.
- The copy an earlier build moved aside is `<database>.corrupt`. A start gives it a name of its own (`kept-`) before it
  takes it back.
- A start tries to take back `.corrupt` and every `kept-` copy, never a side file of one.

## 4. What a start does with a copy

The reference's "recovery", in this order:

1. **Wait for room.** The folder has less free space than the size of the copy and 200 MiB: no try is counted.
2. **Wait for a later build.** Two tries of this build did not end (the app ended in them). On iOS two is one fewer
   than the starts that did not end after which the app forgets the profile it signs in to by itself
   (`LaunchRecovery`), so a copy that ends the app at every start never costs the person their sign-in.
3. **Wait for a newer version.** The copy has a schema above the one this build writes.
4. **Swap.** There is no database, or the database was made in place of this very copy (it names the copy). The
   database goes into a clone of the copy, the clone takes its place, and the database stays beside it (`fallback-`).
5. **Merge.** Anything else: the copy goes into the database.

The copy itself never opens: a clone of it does. Once it came back, the copy takes the name `restored-`.

## 5. Duplicates

The reference's "duplicates". A message of the copy is the message the database holds when one of these holds:

- the same key;
- in the same chat (the chat of the copy found in the database: a person by their key, a group by its id, Saved
  Messages as itself), the same hash of the message (msgV3) or of a group's message, compared whatever its case;
- in the same chat, for a file, the same id of the file, compared whatever its case;
- in the same chat, for a text or an action with no hash on either side, the same author, kind and words, and the same
  time to the second.

In any other case both stay. A row of the journal of calls goes as any message does. A row that a push put in its chat
and that waits for its text (NOT-06, [PUSH_PREVIEWS.md](PUSH_PREVIEWS.md)) and that text are one message: the text
takes the place of the row, whichever side holds the text, with every field of the text; a row from a push of the copy
goes into no database that holds its text.

## 6. Releases

iOS, `tools/keep-history/check_store_schema.py`. A build of the App Store installed over a build of TestFlight keeps
the database the TestFlight build wrote. So:

- A build goes to the App Store only when its schema is at least the highest schema of every build recorded (each
  build uploaded, which testers may have), its Realm at least the highest Realm of them, and it keeps a newer database
  as it is once a build on the App Store did (`prepare-appstore.py --build` runs `--candidate` before it changes
  anything).
- Testers get a build whose schema is above that of the build the App Store sells only when that build keeps a newer
  database as it is (`keepsNewer` of its record). Until then such a build goes to the App Store first:
  `APP_STORE_FIRST=1 scripts/upload-testflight.sh` uploads and records it, gives it to no tester and writes so in
  `build/app-store-first.log`, after it checked that no internal group gets every build by itself;
  `distribute-testflight.py` gives it to testers once it is there, and checks that again against the version App Store
  Connect sells. Without `APP_STORE_FIRST=1`, `upload-testflight.sh` refuses such a tree before it builds
  (`--testers-preflight`).
- A build that keeps a newer database as it is says so by `kOCTKeepsNewerDatabase = 1` beside `kCurrentSchemeVersion`
  in `OCTRealmManager.m`, which `OCTKeepHistoryTests` holds to that behaviour; its record has `keepsNewer: true`.
- Two builds of one schema number add the same properties: a number taken by two schemas is refused.
- A record behind the App Store refuses more, never less: a build not recorded is refused.

The first build with the iOS section below goes to the App Store first, and to testers once it is out.

## iOS

### A failed open

`OCTRealmManager` opens the database. When Realm refuses it, `OCTKeepHistory` reads why (the reference's
"realmErrors"):

| Realm says | What it is | What the start does |
|---|---|---|
| `RLMErrorSchemaMismatch` (10), or a message that holds "is less than last set version" | a newer version wrote the file | stops with `OCTManagerInitErrorDatabaseNewerThanApp` (20); nothing in the folder changes |
| `RLMErrorFilePermissionDenied` (3), `RLMErrorFileExists` (4), `RLMErrorFileNotFound` (5), `RLMErrorIncompatibleLockFile` (8), `RLMErrorAlreadyOpen` (12), an error of the system (`NSPOSIXErrorDomain`, `RLMUnknownSystemErrorDomain`) | the file cannot be reached now | stops with `OCTManagerInitErrorDatabaseUnavailable` (21); nothing in the folder changes; a later start tries again |
| anything else: `RLMErrorFail` (1), `RLMErrorFileAccess` (2), `RLMErrorFileFormatUpgradeRequired` (6), `RLMErrorAddressSpaceExhausted` (9), no error, another domain | the file does not open | kept aside as `kept-<time>`, never over an entry of the folder; an empty database takes its place, names the copy (its row `kqkeep_fallback`) and tells the chat list once (`kqkeep_notice`); a file that cannot go aside stays, and the start stops with 21 |

The side files (`.lock`, `.note`, `.management`) that a failed open which stops, or a read of a schema, made where
there were none go again. When the database made anew does not open either, the file goes back to its place and the
start stops with 21.

The key of the database stays while a copy of the history is beside it (`.corrupt`, `kept-`, `restored-`, `fallback-`,
the clone or the file of a compaction): the key that a sign-in with a wrong password removes from a profile with no
database (`ProfileAccess.removeKeyWithoutHistory`) is the one that opens them.

### Before the open

`+[OCTKeepHistory prepareDatabaseAtURL:encryptionKey:error:]` runs first, in `OCTManagerFactory`, off the main thread:

1. A database open now, in this process or another, is left as it is with every file beside it, and a later start
   takes its copies back. Open is read from Realm's lock and, on a device, from the fifo with which Realm emulates that
   lock there.
2. The database, and the file of a compaction that did not end (`.precompact`, task 48), are read first: one of a newer
   version or one that cannot be reached stops the start as above, before anything in the folder changes.
3. The clone of a copy that a start did not finish (`.restoring`) goes; its copy stays, with its try counted.
4. The file of a compaction that did not end goes back in place of the database, and the file it replaces is kept
   aside (`kept-`) and named by the database put back, so that a start swaps it back. A `.precompact` that no open
   reads stays aside as a copy.
5. A database that does not open is left to the open (above).
6. `.corrupt` takes a name of its own; the database that the earlier build made in its place names it.
7. Each copy once, the newest first and the one the database names before the others: section 4, on a clone of the
   copy. A try is counted beside the copy (`<copy>.attempts`, the count and the build) before it starts, and the count
   goes when it ends, whatever it came to, but for a try in which Realm threw: that one, and one the app did not live
   through, stay counted. A try that cannot be counted is not made.

### Taking a copy back

`OCTKeepMerge` finds contacts and the requests of contacts by their key or public key, chats by their contact, a
group by its id, Saved Messages as itself and a message by the rule of duplicates; anything else goes in with its parts,
in writes of 500 rows, each in a pool of its own. A key the target already uses is made anew, and the links
between the rows brought (the first part of a whole, the file of a caption) follow.

- Groups: in a merge, a group only the copy has comes in as a group left, with its history, since toxcore gives it no
  number now; when the save of the profile holds that group, the start takes the chat back by its id. In a swap, the
  groups both hold take the numbers of the database, and a group only the copy holds is left.
- Settings: the settings row of the profile stays the target's, which in a swap is the copy's: the settings as the
  person had them. The profile's keys and values join, the target's first, but for the marks of the rows from a push
  (`kq_push_mark:`), which stay the live database's in a swap too. The rows of this level (`kqkeep_`) go from no
  database into another.
- Not brought: a call going on (`OCTCall`) and the marks of the chat list (`OCTChatBadge`).
- The last message of each chat touched is read again.

### What the person sees

- **A database a newer version wrote** (D1): a screen over the sign-in page, at a start and at a sign-in, and for the
  second space to the one who gave its PIN: the title of a required update, "A newer version of Khandaq saved your
  chats, and this version cannot open them. Nothing in them was changed. Update Khandaq to open them.", the version of
  this app, Update on the ink button (the TestFlight app, where the newer version is) and Close. It writes nothing into
  the folder of the profile. As it shows, the start is marked as ended, as the sign-in page marks it, so that the app
  does not forget the profile it signs in to. Under the screen the second space is closed, and the main space starts
  again once the screen closes. A backup of a newer version that is restored shows it too.
- **A database that cannot be reached now** (D2): the sign-in page says "The profile did not open" and "Try again.",
  and marks the start as ended.
- **Kept aside** (D3), once, over the chat list: "Your earlier chats could not be opened, so Khandaq started with an
  empty list. They are kept on this device."
- **Back** (D5), once, over the chat list: "Your earlier chats are back."
- The two notices are said in the app only, never as a notification of the system; under a lock they wait until it
  goes. Every text is in the 37 languages of the app.

### Update on TestFlight

D10: on the TestFlight channel Update opens the TestFlight app only, never the App Store, whose version may be older
and not open what a build of TestFlight wrote. When TestFlight does not open, the words say to open it
([UPDATES.md](UPDATES.md) section 9).

### The second space

The sweep that seals what was left plain in the folder of the second space as it opens and closes
([DESIGN-spaces.md](DESIGN-spaces.md) 3.1) leaves what is kept with the history beside its database, at the top of its
folder: the copies, which the key of the database keeps, the clone being taken back, the counts of the tries and the
file and the mark of a compaction. A start reads each as it was written.

### Tests

objcTox: `OCTKeepHistoryTests` runs the cases of `keep_vectors.json` and the open of a file of a newer version, of one
that cannot be reached and of one that never opens, the swap, the merge, the room, the tries, a copy of a newer
version, a database open elsewhere, the groups, the compaction, the notices, the marker of section 6 and the rows from a
push. The app: `AirProfileAccessTests`, `OldProfileMigrationTests` (a profile a newer version wrote is left as it is;
the history an older build moved aside comes back at the next start), `UpdateCheckTests` (D10, and Update of D1 with no
profile open), `ProfileMemoryTests`, `ForumTopicIndexTests`, `GroupTextIdIndexTests`, `SpaceDataTests` (the sweep of
the second space), `ForumTopicWiringTests` and `PushRowsTests`. A profile of an older schema is written in the test
from the history of the schema, with no property or class added after its version. The schema this build counts as its
own is the code's (`+[OCTRealmManager currentSchemaVersion]`), never a number of a test.

### Not checked

- No phone: the path of section 1 (a build of TestFlight, then the App Store build over it), the screen of a newer
  database, the notices and a copy taken back were not used by hand.
- A database open in another process on a device: the lock Realm emulates there with a fifo is read as Realm's source
  reads it; a simulator holds a real lock.
- The marks of the rows from a push that stay the live database's in a swap: by no test of their own.
- A row from a push without a hash: both rows stay, and the rules of NOT-06 take the row from a push away later (an
  assumption from the code of NOT-06).
- The translations of the three texts were read by no second reader.

### Not handled

- The copies taken back (`restored-`) and the databases made in place of a copy (`fallback-`) are kept with no end;
  whether and when they go is for the owner to decide.
- A file that a newer Realm wrote in a format this Realm does not read is kept aside as a file that does not open, not
  left in its place; a start tries it again each time.
- A copy that never opens is tried at each start: a clone and an open each time.
- In a swap, the keys of signing of a group (`kqhsk`) that both databases hold stay the copy's.
- A call going on (`OCTCall`) in a copy is not brought.
- A contact removed after the copy was kept: the copy brings back its chat with its messages; its row goes again at
  the start, as any contact the save does not hold. How the chat list shows such a chat was not checked.
- A build uploaded with `SKIP_ARCHIVE=1` is not recorded; until it is recorded by hand, `--candidate` refuses it.
