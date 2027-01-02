# Keeping the history through updates (SYS-08)

The rule (the owner, 01.01.2027): an update never loses the history of a profile or resets its settings. No update,
downgrade or failed open makes them vanish, and no client destroys a copy of the history it kept. This document holds
the rules every client follows and, for each platform, how it follows them and what it leaves. The sections of the
clients are below, each added with its own change ([PARITY.md](PARITY.md), SYS-08).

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

## Android

A profile on Android is its database (`main.db`, SQLCipher), which holds its history and the settings kept in it
(`g_opts`), its file store (`files.db`, IOCipher), its Tox save, and the preferences of the app that are its own: the
copies of the key of its database, the salt of its password, its identity anchor and its name. Android takes no copy
back by itself and merges none (rules 4 and 5): a profile that does not open is set aside whole, and comes back whole
when the person opens it. The one save it puts back by itself is the save from before an import whose new save did not
open, over tables that still hold its chats (level W8b). The levels below carry the names the code gives them. In
[PARITY.md](PARITY.md) the Android cell of SYS-08 is part: reads of the profile's settings
that still take a read that failed for a value that is not there come with later levels.

### A profile that does not open (levels A and B)

- Copies of the key of the profile that open nothing stay while its database is there (`DbSecretKeyStorage`); with no
  database they go as before. Before, a start that found no copy opening the database took all of them away with the
  flags of the first launch, and the next start could begin a first launch over an existing profile.
- Only a database with no `orma_schema` table is new. A table that is there and does not read, or a database that
  does not say whether it is there, stops the open with nothing written, and the next start reads the version again.
  The steps from 0 refuse a database whose tables hold rows; empty tables (a first start cut short) still go through
  them.
- A profile whose files do not open gets its page at sign-in: "Update Khandaq and try again.", Update (the page of
  Khandaq on Play for a copy Play installed, the downloads on khandaq.org for any other) and Set aside and create new.
  Forgot the password? sets the profile aside too. Both questions say that the profile stays on the phone with its
  contacts and history.
- A set aside (`KeptProfiles`) is noted by the screen, which ends its process; the next start, before anything of the
  profile opens, writes `profile.json` into a folder of its own under `app_kept`, named by section 3
  (`profile.kept-<time>`), and moves the parts of the profile there by renames: the file store, a staged restore, the
  Tox save and its copies, the first photo, the chat wallpapers, at level 2 the folder of the lock (its only key), and
  the database last. `profile.json` keeps the preferences that were the profile's own, which leave the preferences of
  the phone before any file moves. Nothing of the history is copied or deleted. Every step can run again and the note
  goes last, so a start cut short finishes the move; meanwhile nothing starts Tox by itself.
- The database moves last when a profile is set aside and first when one comes back. A profile found in the places
  while a move waits is never moved, cleared or written over, and the one waiting stays listed.
- No key of the Android Keystore goes while a profile is set aside: not with Delete profile, not when level 2 drops
  the copies of the key on the device (`DbSecretKeyStorage.wipeUserProfile`, `dropDeviceCopies`).
- The first launch (over Move a profile) and the foot of the You screen list every profile set aside: "Set-aside
  profile", its name and when. A tap: Open, which brings it back at the next start as it was, the profile in use set
  aside the same way first (a place that holds anything is never written over: that part stays set aside, listed), or
  Delete, asked once more in the words of deleting a profile. Nothing goes by itself, however old.
- No start takes the identity anchor away or lets the core make a key pair, however many starts find no save. From
  the tenth the profile is noted as one that does not open, and the next start asks the person on its page
  ([DESIGN-start-without-screen.md](DESIGN-start-without-screen.md)).
- The manifest says `android:hasFragileUserData="true"`.

### The schema (level C)

- A step of the schema that fails stops the open, at any start: the step goes back whole and is counted, the start
  goes to the page of a profile that does not open, and the next start runs the step again. The third start of a step
  that failed twice, which runs it one statement at a time, passes over a statement that adds a column or makes a
  table only when SQLite says it is there already ("duplicate column", "already exists").
- The version of the schema is never written lower. The highest version written is kept also in
  `PRAGMA user_version`, written first in the transaction of each step, so a step that fails takes it back; the open
  takes the higher of the two, and one that does not read fails the open. The database of a newer build keeps its
  version, and the open writes nothing of it.
- A database whose tables hold rows and that says no version opens from the first schema of Khandaq (10242) when its
  tables have the column of that schema; the steps after it run again, and every row stays. Rows without that column
  open nothing.
- After the steps, the open adds each column that a step after 10242 adds and the database lacks, with the statement
  of that step; a column that does not go in fails the open
  ([DESIGN-start-without-screen.md](DESIGN-start-without-screen.md) section 6).

### The appearance (levels A and F)

- A read of the appearance that fails writes nothing over it and deletes none of its photos: the open counts it as
  not read, and a later open reads it again.
- A stored document of the appearance that this version does not read (a text that is not JSON, not an object,
  without the format of the appearance or with another format) is in force as none, and stays stored as it is. The
  first change of the appearance writes the document of now in its place; a choice of the mode in force writes
  nothing. A document of the format of the appearance, of any version, is read whole, with the keys it does not know
  kept.
- No wallpaper photo is swept in a session whose opening found no document of a profile from before, or one this
  version does not read.

### The settings of the profile (levels H2a, H2b1 and R)

- A read of a value of the profile's settings tells a read that failed from a value that is not there
  (`HelperGeneric.read_g_opts`, `SettingRead`). Nothing is kept or written for a read that failed; the next access
  reads again, one not asked for by the person once a pause is over. The blocked keys, the marks of a key check and
  the values of level H2b1 are read again by themselves, the timers while something waits for them, after a pause of
  a second, doubled each time, a minute at most.
- Level H2a: the blocked keys, the marks of a key check, the marks of Khandaq Community and the auto-delete timers.
  Level H2b1: the requests that wait for an answer, the offers of members, the marks of the requests accepted, the
  offers answered, the marks of the contacts a restore brought, and the invitations to groups.
- While one of them does not read, what shows it shows none. Block, Unblock, Verify and its undo, a change of a
  timer, Accept, Decline and Join read it again at once and, while it still does not read, change nothing and say
  "Messenger is still loading. Try again in a few seconds."; Block does all or nothing. A mark of Khandaq Community
  that does not read never joins by itself, and what the person or the group did is written all the same.
- A request, an offer of a member or an invitation that comes meanwhile waits unseen in memory, 64 at most, and is
  judged once the value reads, in the same profile only. What the app changes by itself waits for the read and is
  made then.
- Level R: a read that ends with another database open is one that failed (`HelperGeneric.read_g_opts_still_open`),
  for the blocked keys, the marks of a key check and the values of level H2b1: what waited for the value of the
  profile before is not done in the one open.
- A value this version cannot read stays as it is, and is set aside under a key of its own before a change is written
  over it (`HelperGeneric.set_g_opts_aside`).
- A backup fails while a value of level H2a does not read, as a backup that cannot be written does.

### Hidden members, drafts and who sees the person online (level H2b2)

- The members of groups this profile hides (`GroupHiddenMembers`), the drafts of the chats (`ChatDraftHelper`) and
  who sees that the person is online (`OnlineAsks`) read through the reader of the settings (`SettingRead`), as the
  values of levels H2a and H2b1 do, and none of them is taken for none while its read fails.
- While the hidden members do not read, nobody counts as hidden. Hide and Show read the list again at once and are
  refused in the same words; an offer of a member and the notification of a text wait, and go once the list reads,
  in the same profile only and unless the member is hidden then; the texts of a member hidden that came meanwhile are
  kept read.
- A chat opened while the drafts do not read waits, and gets its draft once they read. A change of a draft whose
  stored value is not known yet waits for the read and is written then, a stored value it goes over set aside first;
  an empty leave or a clear leaves a draft that does not read as it is.
- While who sees the person online does not read, everybody counts as asking, so nobody is shown online, and nothing
  is told. The choice in Settings is refused; what a contact or a member says, and a profile that came from a file,
  wait; everybody is told the setting again once it reads. A setting this version cannot read counts as Nobody.
- A backup fails while any of the three does not read.

### A new password (level G)

A change of the password re-encrypts the database and the file store at the next start (`DbRekeyHelper`): copies on
the new key take the place of the originals, which wait beside them, both are opened with the new key and the save
moves; only then does the last step write the salt of the new password and delete the originals and the staging.
Once that salt is written, the start finishes the change whatever stops it, and nothing says that the password was not
changed. Before it, every start whose staged keys do not read, and every abort, goes back to the old password.

### The pins and the state of the chats (levels H1 and H1b)

- Only a build of the chat list whose lists of chats all read takes a pin away (`AirRepository.ListReads`, sorm's
  `toListOrFail` beside `toList`). A pinned message whose read does not go through keeps its pin
  (`MessagePins.NotRead`); the plate and its count leave it out until it reads.
- A mark among the preferences of the profile (`ImportHold`) says that an import came over the profile and no start
  has loaded its chats yet: written before the new save takes the place of the live one, and so before the start
  after it empties the tables of the chats (level W8b), read from its file after the process ended, and taken away by
  the start that loaded the friends, the conferences and the groups. While it holds, no build
  takes a pin away.
- A profile set aside takes into its `profile.json`, beside `prefs`, its pins (`pins`: the pinned chats and Saved
  Messages unpinned, the slots and lists of the pinned messages) and the state of its chats (`chatState`: the stars of
  the chats, the places the chats were left, the topics of a group shown as messages, the circles played, what its
  groups show a new member, their hidden lists and their moderation). It leaves none of them in the stores of the app,
  and Open puts exactly those back. A `profile.json` of an earlier version, without them, leaves the stores as they
  are. The version of the format stays 1.

### What goes with a profile (levels B, F, H1b, H1c and W5)

- Delete profile on the You screen deletes the profile in use; the profiles set aside stay. With it go the note of
  level 2 that the profile had no password of its own and the note of a password change that stopped (level F).
- Erase everything deletes every profile set aside first, then the keys go as before (level B).
- Delete profile and Erase everything take the pins, the state of the chats and the mark of an import of the profile
  in use, and the notification channel of every chat with a sound of its own; the channels of the app stay, and a
  profile set aside keeps its pins and its state in its `profile.json` (level H1b).
- Delete profile and Erase everything take every notification of the main space, the crash files, and the copies of
  the files sent while no profile is set aside. Erase everything then takes those copies whatever its delete of the
  profiles set aside left, and the link that waits for sign-in (level H1c).
- A set aside takes the plain copies in the cache and the push previews, as a delete does (level B), empties tmpdir
  and takes the notifications of the main space away (level H1c).
- Delete profile and Erase everything delete the push token, as Off does, before any token is given out again
  (`PushOff`, level H1c): their first step puts a mark in the preferences of the device, and while it stands each
  start of the main space deletes the token before one is asked for, and keeps or gives out none. A deletion that
  went takes the mark, then a new token is asked for; one that did not go leaves it, and the next start tries again.
- Delete profile and Erase everything revoke the route id of the profile in use before the process ends, by the route
  capability read while its database was open, and wait 3 s at most for the relay (`PushRoutes.Leaving`, WAKE.md 10,
  level W5).
- Removing a contact takes its draft, with the message the draft answers, and its star, as Delete of the
  conversation does (level H1c).
- The log names a row of `g_opts` with each run of eight hex characters or more as `*`, and the eight other calls of
  the log that named contacts no longer log a key, a part of one, a name or the bytes of a message (level H1c).

### An import over a profile (level W8b)

- The import of a `.tox` file over the profile in use (`ImportSwap`) runs only once toxcore is down; before, it went on
  after 10 s with toxcore still running, and only the restart waited for it. It writes the new save beside the live one
  (`savedata.tox.import`), synced to the disk and read back against the file chosen, byte for byte. One commit then
  writes the mark of the import (`ImportHold`) with the key before it, the one-time permission of the new identity and
  the state of the import (`kq_import_swap`). The live save is copied beside it (`savedata.tox.pre-import`) and read
  back, and one rename puts the new save in its place. The import wipes no table and writes nothing over the live save
  itself: a write, a read back, a copy or a rename that fails leaves the live save, the files and the marks as they
  were, and the import says it did not go through.
- A second import before a start loaded the chats of the first keeps the copy and the key from before the first.
- Before the core reads the save, the start takes back an import the process left before its rename, or whose rename
  did not reach the disk (the live save is still the copy, byte for byte), and finishes one whose state did not follow
  its rename. A new save no import goes on with is deleted: it was never loaded.
- A new save that does not open gives its place back to the save from before the import, whose chats the tables still
  hold, and every mark of the import goes; the toast says the import did not go through. The profile is not set aside,
  and no note of a profile not opened is written. This is not a copy taken back by rule 4: the save goes back only in
  the place of the save of an import, over tables that never lost its chats.
- A new save that opened, with its identity let in, wipes the tables of the chats in one transaction
  (`OrmaDatabase.delete_all_rows_in_one_transaction`), then what the import took beside them before
  (`ImportSwap.storesGone`: the marks of the chat list, the photos, member lists and moderation of the groups, the
  pins and the played marks, and the rest), then the state. A wipe that fails deletes no row. The start then ends as
  one whose profile did not open, without the note of one, and the next start tries again; so does a start whose
  identity was refused.
- The copy goes once a start loaded the chats of the new save, just before the mark of the import. A copy no import
  holds any more, left by a process that ended halfway or other than the live save when an import was taken back, is
  parked as `savedata.tox.pre-import.<time in ms>`. No start loads it (only `savedata.tox.broken` copies are taken
  back), and nothing but Delete profile and Erase everything deletes it.
- Delete profile and Erase everything take the new save, the copies and the state with the profile; a set aside moves
  them, the state in its `profile.json` beside `prefs`, and Open puts them back.

### What an import over a profile leaves (level H1c)

- An import over the profile in use writes the own key of the profile before it (its identity anchor) beside its
  mark (`ImportHold`), in the same commit. A second import before a start loaded the chats keeps the key before the
  first; a mark written by a build before this level keeps it not known. The load of the chats takes the key with the
  mark; Delete profile takes it and a set aside carries it, with the mark that the rule below ran.
- The start of toxcore that loads the save the import brought takes, once for the import and before anything reads
  those rows again, what is left outside the tables of the chats, which the same start wiped just before (level W8b),
  by the rule of the own key (`ImportLeftovers`):
  - With another own key, every row of `g_opts` kept by the key of a contact or of a group goes, with the records of
    contacts and groups kept under one key each, the stars and the pins of the chats, what the groups show a new
    member, the push previews with their master key, and the notification channel of every chat. The blocks stay,
    and so does whether Saved Messages is unpinned: a choice of the person, not a row of a contact.
  - With the same own key, or a key before that is not known, only what is kept for the chats the save does not have
    goes: their rows, their stars, what their groups show a new member, the keys of their push previews and their
    channels. The build of the chat list takes their pins (level H1).
  - The marks of Khandaq Community stay with any key, each under the start of its own key
    (`KhandaqCommunity.markKey`): one who left Khandaq Community is not put back in it by an import there and back.
  - The rows of messages and of files go either way, and so do the notifications of the main space and, while no
    profile is set aside, the copies of the files sent.
- The files of the chats in the encrypted store that no row names go, a map of the parts of a file with its file, and
  the folder of a chat the save does not have once it is empty. Each delete asks `DeleteGuard.allowsInChatFiles`,
  which lets one go strictly inside that folder, never the folder itself nor through "..", and writes a refusal to the
  log.
- The chats of the save are read from toxcore itself. Chats that do not read take nothing kept by a key and no folder
  with the same own key; with another, what is kept by a key goes all the same. A read of the rows or of a holder of
  files that fails takes none of them. The caches of those rows that the start does not read again forget what went,
  so that nothing writes it back. Nothing of it runs in the second space.

### The log of the app (level H1d)

- The log of the app leaves logcat through one reader (`ReportLog`): a crash file and a crash report read it from the
  opening of the profile in use only (`logcat -T`, at a mark in the preferences of the device). The opening of a
  profile writes the mark before its database opens, and an import over the profile writes it before its new save
  takes the place of the live one (level W8b: the start after it wipes the tables).
  Delete profile takes the mark with the flag of the wipe, a set aside with the preferences of the profile, and Erase
  everything with the preferences of the device.
- With no mark, a mark that does not read or one later than now (the clock went back), a crash file and a report
  hold the stack and no line of the log, never all of it. Before, both read logcat from its start.
- In each line that leaves the app (a crash file, a report, the log of the network on the screen and in the file it
  exports), each `content://` and `file://` uri, each run of eight hex characters or more and the name after the last
  slash of a path go: a path in the store of encrypted files goes without the key of its chat and the name of its
  file. The head of a line of logcat (the time, the process, the thread, the level and the tag) stays. The stack of a
  crash goes through the same rule before it is written, and the name of a row of `g_opts` follows it.
- The calls of the log that a release build keeps no longer name a group by its id, a file by its name, path or uri,
  or a hash of a message or of a file (27 methods). The logs only a debug build writes stay off.
- A set aside takes the crash files, as a delete does.

### Moving to another phone (level D)

- A copy of Khandaq keeps its profile over an APK published anywhere but Google Play only when that APK is signed with
  the key of Google Play. After a release, `scripts/published_apks.py` reads the signers of the APK on khandaq.org and
  of every APK of every release on GitHub, by range requests, and holds them to the rule of `scripts/site_apk.py`
  ([UPDATES.md](UPDATES.md) 12.5, step 7).
- The site says that Export profile makes an encrypted backup with the chats and files, that a copy of another key
  makes one before it is removed, that the new app takes it at its first start (Move a profile from another device),
  and that the `.tox` file carries only the ID and contacts.

### Tests

Level A: `OrphanedKeyEntriesTest`, `OpenCutShortTest`, `AppearanceReadFailsTest`. Level B: `KeptProfilesTest` (the
names of section 3 among them), `SetAsideFromSignInTest`, `KeptProfileScreensTest`, `KeptProfileWordsTest`,
`IdentityRulesTest`, `OneStartTest`, `AirFirstLaunchPagesTest`, `FragileUserDataTest`. Level C: `OpenCutShortTest`,
`ReaderConnectionTest`, check 13 of `scripts/check-main-thread-blocking.py`. Level D: `scripts/test_published_apks.py`
(`--self-test`). Level F: `AppearanceNotReadTest`, `ProfileAppearanceTest`, `KeptProfilesTest`. Level G:
`PasswordChangeCutShortTest`. Level H2a: `GlobalsReadOrFailTest`, `BlockListUnreadTest`, `ContactMarksUnreadTest`,
`CommunityMarksUnreadTest`, `TimersUnreadTest`, `DefaultTimerUnreadTest`, `BackupReadFailsTest`, `UnreadWiringTest`.
Level H1: `PinsReadOrFailTest`, `PinsKeptOnFailedReadTest`, `ChatPinsTest`. Level H2b1: `RequestsUnreadTest`,
`InvitesUnreadTest`, `RequestsInvitesWiringTest`. Level H1b: `ImportHoldTest`, `PinsKeptThroughImportTest`,
`ChatStateDeleteTest`, `KeptProfilesTest`. Level H1c: `ProfileTracesTest`, `RemovedContactTest`,
`LogsWithoutContactsTest`, `PushOffTest`, `DeleteProfileTest`, `ImportLeftoversTest`. Level R: `BlockListUnreadTest`,
`ContactMarksUnreadTest`, `RequestsUnreadTest`, `InvitesUnreadTest`, with a step that runs in a read of `InMemoryOrma`.
Level H1d: `ReportLogTest`, `ProfileStoreTest`, `DeleteProfileTest`, `KeptProfilesTest`.
Level H2b2: `HiddenUnreadTest`, `DraftsUnreadTest`, `OnlineUnreadTest`, `HiddenDraftsOnlineWiringTest`,
`HiddenMembersRowsTest`. A read that fails is made in the tests by a switch of the database in memory (`InMemoryOrma`)
or a hook in the SQLite of the JVM tests (`SqliteJdbcForTest`).
Level W8b: `ImportSwapTest` (on files and a SQLite file of the JVM), `IdentityRulesTest`, `KeptProfilesTest`, and the
wiring tests of what the start now takes beside the tables.

### Not checked

- No phone and no emulator: every level ran in the JVM tests. What makes a read fail on a phone was not looked for;
  the Keystore of a phone and Firebase were not run; the page of a profile that does not open, Update, a set aside,
  the rows and an open were not used by hand.
- The uninstall dialog with `hasFragileUserData` was not tried: by the documentation of Android it can offer to keep
  the data of the app on Android 10 and later.
- The way back: the version that does not know the pins or the state of the chats is `KeptProfiles` as it was before
  them, run in the tests; no earlier release was installed over a later one.
- The translations of the words of the site in 35 languages were checked by script, not read by a speaker of each.
- After an import, whether the screen shows the chats from before for a moment, until the start in the same process
  wiped the tables, was not looked at.
- The tests of Android do not read the cases of `keep_vectors.json`; the names of the copies follow section 3 in
  `KeptProfilesTest`.
- The reads of logcat ran against a reader of the tests: `logcat -T` with the seconds and milliseconds of the epoch
  was not run on a phone.

### Not handled

- A profile set aside at level 2 opens with its PIN only while the keys of its lock in the Keystore stay; a new lock
  or a delete of the profile in use replaces them, and then it opens only with its password, if it has one.
- A password change of the profile in use may replace the staging key of an unfinished password change of a profile
  set aside, and Delete profile deletes that key.
- A rename that keeps failing in the middle of a move leaves the note, and every start tries again (the profile stays
  whole, in two places); no word on the screen says so.
- A part whose place was taken on the way back stays in its folder, listed under the name of the profile.
- While a second space is live (the switch of S2, off in every build), `KeptProfiles.list` sees no profile set aside.
- A profile set aside because no save was found has its history but no save: opened again, it counts its starts
  without a save from nothing, and meets the same page from the tenth.
- The push previews of a profile set aside go at the set aside, with the previews of texts waiting for their chats
  (NOT-06).
- The way back: an earlier version brings a profile set aside by a later one back whole, without its pins and the
  state of its chats.
- A step of the schema that fails because the disk is full or the database is busy leads to the page that says
  "Update Khandaq and try again.". A table or an index of a step that the database lacks is not made again; only
  columns are added. A released build older than level C, opened after one with it, still writes its own lower
  version into `orma_schema`; the next start with level C takes the highest version again.
- After the first change of the appearance in a version that does not read the stored document, the document of now
  takes its place; the two are not merged. The sweep by a document read whole deletes every file of the folder that
  is not a photo the document names, one of a newer version too.
- A request, an offer of a member or an invitation that waits when the app closes is lost; a contact request comes
  again while the app of its sender still sends it.
- Words left over a draft that does not read wait in memory only: the app closing first, or another profile
  opening, loses them. Delete of a conversation, the removal of a contact and a text sent, while the drafts do
  not read, leave the draft stored; it shows again once they read. A draft set aside is shown nowhere.
- While the hidden members do not read, push previews and the sets that wake the phone count nobody as hidden,
  and the notification of a whole long text, of a file or of a reaction of a member hidden goes.
- While a value of the settings does not read, what shows it shows none (the badges of blocked keys, the timer in
  the header of a chat, the card of Khandaq Community).
- What waited for a value goes to the writer of its store once the value reads, and the block list, the requests
  and the invitations are written on it into the database open when the write runs: if another database opens in
  between, both go to that one. By the code, not reproduced.
- While a profile is set aside, the names of its chats with a sound of their own stay in the notification settings of
  the phone. Delete profile and Erase everything take the channel of every chat, those of the chats of a profile set
  aside with them.
- A set aside leaves the exports the person made (`vfs_export`, `fullexport`). Delete profile leaves the link that
  waits for sign-in, and the copies of the files sent while a profile is set aside.
- The buffer of logcat is the system's, and the app does not clear it: the lines the app wrote before a delete, an
  erase or a set aside stay there while the system keeps them (not tried on a phone). The calls of the log write the
  messages of errors there as they are, and those can name a path; the rule of the log takes them only where they
  leave the app.
- The logs only a debug build writes (the native one, the traces of the database and the others a flag turns on)
  can name a profile; a test holds their flags off.
- The state of the network that the log of the network shows and exports with its lines (the relays and the
  connections toxcore lists) does not go through the rule of the log.
- A push token whose deletion did not go is tried again only at the next start of the process; until then the
  profile in use gives out no token. A profile set aside keeps the token it gave out: its contacts still wake this
  phone while another profile is in use, and the next profile takes the same token.
- The route id of the profile in use stays on the relay when its revoke had no answer within 3 s, when the erase came
  from the lock before the profile opened, and when the relay makes one after the revoke for a request that was under
  way; so do the route ids of the profiles set aside, at Delete profile and at Erase everything
  (`KeptProfiles.deleteAll`). Each names the token that the step deletes (WAKE.md 10).
- `scripts/published_apks.py` runs by hand after a release. Versions before 0.2.10 (`org.khandaq.messenger`) have no
  encrypted backup: their history cannot move.
- After an import over a profile, what the document of the appearance keeps for each chat stays, with another own key
  too.
- With a key before that is not known, the records of contacts and groups kept under one key each stay, whether the
  own key changed or not.
- The rows of a group the save has and the start lets go of later, after the rule ran, stay.
- A part of the rule whose read does not go through leaves its rows, and the rule does not run again for that import.
- The import at the first start writes its save straight in place (`ToxProfileImportHelper`, first launch): there is no
  live save there, and no history to lose.
- A copy parked as `savedata.tox.pre-import.<time in ms>` cannot be opened from the app (level W9).
- A password change between an import and the start that loads its chats moves the live save to the new key, not the
  copy. By the code, not reproduced.
- A second import over one whose tables a start wiped and whose chats no start loaded yet, whose new save then does not
  open, brings back the save from before the first import; the identity anchor, moved to the key of the first, then
  refuses it, and the rules of a profile that does not open apply. By the code, not reproduced.
- A process that ends between the marks of an import and its rename leaves the one-time permission of the new identity
  until the next start takes the import back. The open of the profile before that reads the live save as one that
  came from a file: the contacts are told the online setting again, and the times they were last seen are forgotten.
  By the code, not reproduced.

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
