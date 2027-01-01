# Starting Khandaq on Android without a screen (v1)

On Android 10 and later Khandaq is offline after every update and every restart of the phone, until the person opens
it. Updates come often: 19 builds got Play notes from 1 to 21 December 2026
(`khandaq-android-trifa/scripts/release-notes/`), so a phone that updates by itself at night is offline on most
mornings.

**Status:** decided by main, 21.12.2026; the owner is told and may change 1 to 6 (§14). Built: commit 1, the
notification (§9); commit 2, the settings read in one place with the proxy first in every process (§5, §8);
commit 3, what a running Tox needs made by `ToxStart` from a context (§8); commit 4, the file store opened with the
database, off the main thread (§8); commit 5, the start of Tox taking a context, not an activity (§8); commit 6, one
start at a time (§6, §8); commit 7, the lock before an open profile (§4, §8); and commit 8, Khandaq starting by itself
after an update, after a restart and under the PIN of the first screen, with the switch (§2, §4, §6, §8, §10). The
rest is not built.
**Clients:** Android; iOS and the desktop are in §12. **PARITY:** SYS-03.

"Today" below is Khandaq before commit 1. Paths are short: Android files stand under
`khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/`, and a line without a file
(`:1726`) is of `MainActivity.java`. Line numbers are those of master `2196ba93b`.

## 0. In one screen

**Nothing between a finished profile and a running Tox needs a screen** (§1). A person is needed only at the first
launch, after Log out, at level 2 of the lock, and when something of the profile does not open.

**The way** (§8, Q1): one class, `ToxStart`, owns the start, for the screens and the service alike. The service
starts Tox after an update (`MY_PACKAGE_REPLACED`) and after a restart (`BOOT_COMPLETED`), which Android allows to a
service of our type on every version (§7). One start runs at a time (§6). Where a person is needed, one silent
notification says so (§3). Ten commits; the first, the notification alone, ships ahead of the rest (§9).

| What happened | Today | With this design |
|---|---|---|
| An update | offline until opened | online by itself |
| A restart of the phone | the same; on Android 8 and 9 a screen opens if the switch is on, and it is off by default | online by itself after the first unlock; the switch is on by default |
| The system killed the process | offline until opened | online by itself (the last commit) |
| A wake push with a preview while Tox is off | the preview, or "A contact is trying to reach you" | the preview, and Tox starts; those words only when it does not get online |
| Level 2 of the lock, or a profile that does not open | offline, nothing said | offline, and the notification says so |
| Log out, Force stop, a profile never finished | offline | the same |

Four things differ from the first description of the problem:

1. **No password is asked at each start.** A logged-in profile opens by itself, with a password too
   (`CheckPasswordActivity.java:359-364`). Only level 2 of the lock asks each time.
2. **There is no Quit:** `exit_application_from_menu` (`:10764`) has no caller. Khandaq is stopped by Log out, Force
   stop and, since Android 13, Stop in the system's list of active apps.
3. **The silence is not complete.** With Google services a contact's message or call still notifies; the message
   itself, the call, and what group members who are not contacts write wait for the app. Without Google services, or
   with notifications at Off, nothing shows.
4. **Only a wake with a preview reaches our code.** In the background Google's library draws the plain wake by itself
   (`infra/push/relay/app.py:1204-1249`).

## 1. From onCreate to a running Tox

**N**: needs neither a person nor a screen. **S**: needs a screen. **P**: needs a person. "N, else P": neither, unless
the step fails.

| # | Step | Where | Needs |
|---|---|---|---|
| | **Before MainActivity** | | |
| 1 | Every process, also one made for a receiver or a push: the space it runs, the notification level, push, the language, the repair of the key after an update (on a thread), the lock's callbacks, channels, the network watch, the 15-minute worker | `MainApplication.java:86-236` | N |
| 2 | Finishes an Erase everything, a Delete profile, a password change; a restore, whose page waits for Continue | `StartMainActivityWrapper.java:139-229`, `StartMainActivityWrapper.java:301-367` | N, the restore P |
| 3 | Where to go: the open profile, the first launch or the sign-in page. With a PIN the lock comes before that page: it guards the screen, the start does not need it | `StartMainActivityWrapper.java:385-490` | N, the first launch P |
| 4 | The sign-in page goes on by itself when the profile is logged in and its key opens; else it asks for the password, for Log in, or for the PIN of level 2 | `CheckPasswordActivity.java:328-486` | N, else P |
| 5 | Opens the database with its migrations (`:1775-2943`), takes the look of the profile, hands the key over | `CheckPasswordActivity.java:909-941`, `ProfileStore.java:76-141` | N |
| | **MainActivity.onCreate** | | |
| 6 | Native libraries, in every process (step 1 touches the class already) | `:10611-10699` | N |
| 7 | `resources` and `metrics` | `:748-749` | N |
| 8 | Layout, toolbar, header; the page for a missing library | `:764-819` | S |
| 9 | The emoji | `:826-830` | N |
| 10 | Takes the key handed over or resolves it; no key: a page | `:837-846` | N, else P |
| 11 | `main_handler_s`, `context_s`, `main_activity_s` | `:848-853` | N |
| 12 | Opens the database itself when nobody did; it does not open: a page, then the sign-in page | `:855-917` | N, else P |
| | **onCreateContinue** | | |
| 13 | Saved Messages, a push token that waited, the push route | `:929-933` | N |
| 14 | Version, package info | `:946-955` | N |
| 15 | The waiting views | `:972-977` | S |
| 16 | The folders for files | `:978-984` | N |
| 17 | `audio_manager_s`, `nmn3`, the volume, the notification channels and their ids | `:985-1014` | N |
| 18 | 46 settings into statics, the proxy among them (`:1121-1129`) | `:1016-1441` | N |
| 19 | Asks Orbot to start; its waiting line | `:1131-1256` | N, the line S |
| 20 | The own push token; pictures and the status spinner | `:1472`, `:1494-1547` | N, S |
| 21 | Asks for the notification permission, Android 13 and later | `:1552-1558` | P |
| 22 | The pages and the navigation bar | `:1563-1564` | S |
| 23 | The state of calls reset, versions logged | `:1566-1588` | N |
| 24 | Opens the file store, on the main thread; it does not open: makes a new one; not even that: a page, then the sign-in page | `:1590-1686` | N, else P |
| 25 | The bar of the profile | `:1688` | S |
| 26 | Empties the temporary folders | `:1691-1695` | N |
| 27 | The folder of the profile's save | `:1712` | N |
| 28 | Asks for the service, which makes itself a foreground one | `:1716-1724`, `TrifaToxService.java:256-264`, `TrifaToxService.java:2071-2084` | N |
| 29 | The thread of the start waits for the service (10 s at most) and for Orbot (about 21 s at most) | `:1726-1730`, `:3221-3311` | N |
| 30 | The network hold, then `init` with the rules that guard the identity | `:3313-3342`, `:3374-3492`, `:3601-3655` | N |
| 31 | The thread of Tox. No profile came out: the save set aside or kept, a toast, the process ends | `TrifaToxService.java:946-1015` | N |
| 32 | The session: `is_tox_started`, callbacks, old data, name, contacts, bootstrap, groups, the loop | `TrifaToxService.java:1018-1579` | N |
| 33 | Headset receivers, the state of the call | `:1735-1750` | N |
| 34 | A link that waited, the install referrer | `:1754-1755` | S |
| | **onResume** | | |
| 35 | The settings again, without the proxy and with seven more | `:3982-4509` | N |
| 36 | The questions asked once; the notification of a wake taken back; push tokens that waited | `:3936-3968`, `:4523-4527` | P, N, N |

So a person is needed in steps 2, 3 and 4 and where an open fails (10, 12, 24). Step 21 asks, and the start does not
wait for the answer.

**What the rest of the code expects to be there**, counted outside `MainActivity.java`:

| Expected | Used by | When no activity ever ran |
|---|---|---|
| `context_s` | 226 lines in 30 files, 51 of them in `HelperFriend` without one null check | null: the first of them throws |
| `main_handler_s` | 160 lines in 27 files, most behind a null check | the work is dropped in silence: a message comes in and no notification shows (`HelperMsgNotification.java:1187`) |
| `audio_manager_s` | 25 lines in 6 files, the call screen and its service | a call that is answered throws |
| `metrics` | `HelperGeneric.java:2432`, `HelperGeneric.java:2451` | sizes are wrong, or it throws |
| `SD_CARD_*`, `app_files_directory` | files sent and received; the save of Tox | without its folder the start finds no profile and counts one of ten failures (§6) |
| The settings (step 18) | everywhere | defaults: no proxy (until 21.12.2026, §5), UDP and the local network on, read receipts on |
| The channel ids | `HelperMsgNotification.java:475-520` | null |
| `PREF__DB_secrect_key` (`:491`) | the file store, the save, `TrifaToxService.java:1274` | a dummy: the save would be written again under it (`:3479`) and the dummy kept as the last key that worked |
| `PREF__DB_secrect_key__user_hash`, the look of the profile | `AppLockHelper.java:180`; the first screen | a lock without a PIN sees no password; the first screen comes in the system's colours. The sign-in sets both (`CheckPasswordActivity.java:936`, `CheckPasswordActivity.java:945`) |
| `tox_service_fg` | the start itself (`:3232`, `:3346`) | there: the service sets it (`TrifaToxService.java:246`) |
| The headset receivers (step 33) | a call | not there, as today once the screens are gone (`:3850-3884`) |
| `main_activity_s` | 16 lines in 11 files | null, which is right: they check it or run from a screen |

**`init` is a native method of an instance** (`:4733`), and the C code takes only the class from it
(`khandaq-android-trifa/jni-c-toxcore/jni-c-toxcore.c:3105-3110`). Without an activity it gets a `MainActivity` made on
the main thread and never shown. One line of C would do without it, at the price of a new native library for every
ABI (Q8).

## 2. When Khandaq may start by itself

`StartGate` is a function of facts on disk: no Keystore, no database. A receiver can ask it in its few seconds, a test
can ask every row. The first row that holds answers.

Commit 1 starts nothing yet, so there a start is a notification too, and rows that would say so anyway are not in it.

| # | Fact | Answer | In commit 1 |
|---|---|---|---|
| 0 | A screen of Khandaq is open, or the service with Tox runs | nothing | yes; later §6 answers it |
| 1 | The process runs the second space, which never starts by itself ([DESIGN-spaces.md](DESIGN-spaces.md) 3.3) | nothing | yes |
| 2 | An Erase everything or a Delete profile waits to be finished | nothing | yes |
| 3 | A profile never finished: no database, or neither an identity anchor nor a save of Tox | nothing | yes, by the database and the anchor: a save alone is a profile no Khandaq since 0.2.40 has opened |
| 4 | The profile did not open last time (`kq_profile_not_opened`), or a password change waits for its next start (`DB_rekey_pending`). Both log the profile out, so they are asked before row 5 | notification | yes |
| 5 | Logged out (`DB_session_logged_in`) | nothing | yes |
| 6 | The switch is off: after a restart, and after an update too unless Tox ran since the phone started | nothing | no: Android 10 and later have no switch yet. Instead, below |
| 6a | Tox did not run for more than 30 days (`kq_tox_ran_ms`) | nothing | yes |
| 7 | The own proxy cannot be used: the network would be held (§5) | nothing | yes |
| 8 | Level 2 of the lock (`DbSecretKeyStorage.java:96`): only the PIN opens the profile | notification | as row 12 |
| 9 | A restore or an imported profile waits for its first start | notification | as row 12 |
| 10 | The identity was refused at the last start (`kq_identity_block_count`), or only one of the anchor and the save is there | notification | as row 12 |
| 11 | Two starts by itself of this version did not reach a running Tox | notification | no such starts yet |
| 12 | None of these | **start** | notification |

**Built** (commit 8): every row, in this order; row 12 starts. The start under the PIN of the first screen (§4) asks
them too, but not 6 and 6a: the person opened the app, whatever the switch and however long it was not used. For it,
row 0 holds only when the start was taken: a screen of ours, the PIN's, is open anyway.

**That Khandaq was online before** is read from two facts older versions write already, so the first update that
brings this works at once:

- the identity anchor `kq_own_tox_pubkey`: written each time the profile has loaded (`:3635`, since 0.2.40), removed by
  Delete profile (`DbSecretKeyStorage.java:749`), and taken along by a profile set aside (`KeptProfiles`, level B of
  docs/KEEP-HISTORY.md, 01.01.2027); before level B the tenth start in a row without a profile removed it too;
- the session flag: off at Log out, on at the sign-in.

Three marks are new. Commit 1 writes the day Tox ran last, at each of its starts and from the 15-minute worker, once a
day (row 6a). No older version wrote it, so with nothing noted the profile counts as in use, and the first update asks
everyone. Commit 8 adds the phone's own count of its starts
([`BOOT_COUNT`](https://developer.android.com/reference/android/provider/Settings.Global#BOOT_COUNT)), noted when Tox
runs (row 6), and the starts by itself of this version, counted before the database opens and cleared when Tox runs,
whoever started it; a new version counts from none (row 11).

**Stopped by the person.** After Force stop Android sends the app nothing (§7). After Stop in the list of active apps
Khandaq stays off until the person opens it, the phone restarts or an update comes (Q3): the worker and the push below
first ask why the last process ended
([`REASON_USER_REQUESTED`](https://developer.android.com/reference/android/app/ApplicationExitInfo)). Two more things
give that reason: an update on Android 13, and a swipe out of the recent apps where it ends the process, which Android
itself does not do while the service runs (`TrifaToxService.java:3114-3129`).

**Killed by the system.** Today nothing starts it again: the service is `START_NOT_STICKY`
(`TrifaToxService.java:252`), and the 15-minute worker does nothing until a screen has started Tox
(`NetworkKeepAliveWorker.java:33-37`). The worker will ask the gate where Android lets it start a service: 8 to 11,
later with the battery exemption. `START_STICKY` comes last (commit 10, Q12); it also brings main back after the second
space closed with the screen off (`SpaceKeeper.java:514-518`), as DESIGN-spaces.md 3.3 wants.

**A wake push** starts the service only when it came with high priority (§7, Q4). The preview shows as today; without
one, "A contact is trying to reach you" shows when the start is refused or is not online after 30 seconds.

## 3. The database key

One key opens the database, the file store and, by its hash, the save of Tox (`:3450`). Copies of it are in the app's
shared preferences, wrapped by keys of the Android Keystore that ask for no person (`DbSecretKeyStorage.java:473-479`),
with a backup sealed by `ANDROID_ID` for phones that lose such keys at a restart or an update
(`DbSecretKeyStorage.java:192-233`). All can be read with the screen locked, once the phone was unlocked after its
restart. The start resolves the key as the sign-in page does (`ProfileStore.java:133`), on its own thread: after an
update that waits up to 30 s for the repair of the copies (`DbSecretKeyStorage.java:587`), too long for a receiver.

**Copies that open nothing** (docs/KEEP-HISTORY.md, 01.01.2027) stay while the profile's database is there
(`DbSecretKeyStorage.recoverInconsistentUnlockStateIfNeeded`). After the preferences came back onto another phone, or
while the Keystore does not give its key, they are the only way into that database, and a later start that reads one
opens it. Before, the start cleared them all, and the database never opened again. Without a database they go as
before, and the first launch comes back (`OrphanedKeyEntriesTest`).

**When a person must type something** (level 2, Q7), or no copy opens the database, Khandaq does not start, and says:

> **Khandaq**
> Open Khandaq to receive messages again.

It is silent, names nobody, counts nothing, and shows only when notifications are on (`WakePush.java:119`). A tap opens
the app's first screen, so the PIN comes first; the first screen of Khandaq to open takes it away, the PIN's too. One
sentence fits every reason. After Log out nothing shows: the person chose it.

## 4. The app lock

The start never marks the process as unlocked (`AppLockHelper.java:619`), so the first screen with content asks for the
PIN, as after every cold start. Commit 7 closed the two gaps there were before Khandaq starts by itself. **Built**
(the lines here are those of commit 7):

- **The first screen** puts the lock in front of the main screen of the open profile whenever the lock is due
  (`StartMainActivityWrapper.java:406-421`; `isLockDue`, `AppLockHelper.java:649`): in a process not yet unlocked,
  and after the interval in one unlocked before. Before commit 7 it did so only for the sign-in page: the main screen
  started and the PIN came over it, so the list could show for a moment, also when Khandaq ran on without screens past
  the interval. It starts the main screen and the PIN at once, the PIN on top; only the PIN is made then, the main
  screen once the PIN is in. With that PIN the gate counts as up (`markGateRaised`), as under a PIN the gate raised,
  so the chat of a message notification waits for the PIN. When Tox starts does not change: the first screen goes to
  the main screen only where the profile is open in the process already, its file store mounted
  (`StartMainActivityWrapper.java:445-473`), which only the open of the sign-in page or of the main screen does
  (`ProfileStore.java:67`), and both go on to start Tox. A cold start by the icon goes to the sign-in page, which came
  after the PIN before commit 7 too, so Tox starts once the PIN is in, before this commit and after it. One case
  changes: where a main screen the system brought back opened the profile and was closed before its start
  (`MainActivity.java:887-891`, "onCreateContinue skipped (activity gone)"), the next start by the icon makes the main
  screen once the PIN is in, where before it made it under the PIN. The sign-in page keeps its rule, while the gate
  is up (`isGateUp`): it shows nothing of the profile, which is still closed, and its password is a stronger lock
  than the PIN, so after the interval in a process unlocked before it comes first, as before. The second space is as
  it was: its lock ends its process (`SpaceKeeper`).
- **A screen that does not pass the first screen**, a chat the system brings back from the recent apps or the main
  screen it makes again after the process died, drew before the PIN came over it. Now the code that raises the PIN
  hides what the screen shows (its `android.R.id.content`) until the PIN is in, and shows it again when the screen
  comes back (`AppLockHelper.java:670-704`); a screen back after the interval is hidden the same way. Never the screens
  a person must reach under the lock: the calls and the crash screen. A tap on the service's notification opens the
  first screen now, not the main screen (`HelperToxNotification.java:124-130`), with a request code of its own. What
  the recent apps show was covered already: with the lock on they take no picture of a screen
  (`ScreenshotGuard.java:33-35`).
- **Tox starts under the PIN** (commit 8, **Built**). Where the first screen puts the PIN in front of the sign-in
  page, it asks the service at once to start Tox by itself, as after a restart, where the gate lets it (§2;
  `StartMainActivityWrapper.startUnderLock`). So Khandaq is online while the PIN is typed, and the sign-in page after
  the PIN takes the profile that start opened (§6). The PIN page never goes from under the person's fingers. A start
  that fails before its init gives the start back in silence, and the sign-in page starts as a person's start does.
  An init that brings no Tox ends the process only where no screen of ours is open and the PIN is not in: the PIN
  page keeps it; after the PIN the sign-in page goes on as a person's start does now; a person who leaves without the
  PIN ends it in the background (`ToxStart.screensGone`, from `AppLockHelper` when the last screen of ours goes). It
  is tried once until Tox runs again (`kq_start_alone_under_lock`), and counts toward row 11.

A lock without a PIN, older than PINs, asks nothing at a cold start (`AppLockHelper.java:754-762`), today and after
this, and hides nothing: its page opens a session still logged in by itself.

**Notifications** are those of a running Khandaq whose screens are gone: by the level (Off, No text, No sender,
Normal), which every process reads (`MainApplication.java:120`). A call rings over the lock as today
(`AppLockHelper.java:609-613`).

## 5. Orbot and the proxy

**The order is the rule.** The proxy stands in three statics (`:1121-1129`), read by what we send over HTTP
(`KhandaqPushCapability.java:482-496`) and by the lookup of nodes' names (`TrifaToxService.java:2340-2361`). Unset, they
mean "direct". Since 21.12.2026 `SocksProxy.load` sets them at the start of every process (`MainApplication`), before
anything can ask, and again as Tox starts.

- **Tox** gets the proxy before it is made; with one, toxcore has no UDP, no local network and no hole punching
  (`khandaq-android-trifa/jni-c-toxcore/jni-c-toxcore.c:697-716`).
- **Orbot does not run:** as today, the start asks it to come up, waits about 21 s at most on its own thread, and makes
  Tox with Orbot's address all the same (`:3269-3311`). Tox tries 127.0.0.1:9050 and nothing else, and connects once
  Orbot is up.
- **An own proxy that cannot be used** holds the network ([NETWORK.md](NETWORK.md), rules 47 to 52): no start (row 7).
- **Google's library** may ask for its push token whenever a process starts, by its own connection, proxy or not
  (`MainApplication.java:209`): so today, and nothing is added.

**Two older faults found on the way:**

1. Khandaq asked before it had read the proxy, and as the code reads such a request went past Orbot and mostly past the
   own proxy too (not measured). At a start: `PushRoutes.started()` (`:933`) asks our relay for a route id when there is
   none or it is 30 days old, and a push token that is new asks at once (`HelperRelay.java:530`). On a screen the system
   brought back without `MainActivity`: the check for updates, past Orbot alone (`UpdateFlow.java:304`). Closed on
   21.12.2026 by two commits of their own: the route id is asked for once the proxy is read, and every process reads
   the proxy first.
2. On Android 11 and later Khandaq cannot see Orbot, which no `<queries>` names (`AndroidManifest.xml:127`,
   [package visibility](https://developer.android.com/training/package-visibility)), so its call to start most likely
   never goes out. Not tested. A task of its own (Q10): once Orbot is seen, the library we use registers a receiver in
   a way Android 14 refuses, and the start could crash.

## 6. The first start after an update, one start at a time

**Migrations** run inside the open of the database (`OrmaDatabase.run_schema_steps`, `com/zoffcc/applications/sorm/`):
since Q9 (22.12.2026) each step in a transaction of its own, which writes the step's version too. A step that fails is
rolled back and not counted: the version stays at the step before it, the steps after it wait, and the next start
runs the step again. Since level C (docs/KEEP-HISTORY.md, 01.01.2027) the open stops there: once the failure is
counted, `run_schema_steps` throws (`ERR:STEP:010`), and the start goes to the page of a profile that did not open.
Before, the open went on at the version before, and the code of the new version wrote into columns and tables that
were not there: the rows it stored then did not go in.
A kill in the middle of a step leaves it uncommitted, and SQLite rolls it back at
the next open. Before, each statement went by itself and the version was written once, at the end: a step that
failed was only logged and never run again, and a kill ran every step again at the next start. What a kill left so,
steps done under an older version, the steps meet again, and they repeat: a column that is there is not added again, an
index or a table is made only if it is not there, the UPDATEs after 10242 give the same rows again, and a rebuild of a
table (a copy, a drop and a rename, in steps older than 10242) that a kill cut short is finished, or its copy dropped,
before the first step. Nothing in the steps has to run outside a transaction; the PRAGMAs of the journal do, before the
steps, and set the same values at every start. A step that failed two starts in a row runs the old way at the third,
each statement by itself, one that fails logged (`ERR:STEP:005`) and passed over, and the step counted: a mistake in a
step, or rows it did not expect, holds the steps after it for two starts, not until the next build. Since level C it
passes over an ALTER TABLE or a CREATE TABLE only when SQLite says that what it makes is there already ("duplicate
column", "already exists"), and an update, an index or a trigger whatever the failure, as before; any other failure
stops the open, as at the starts before; before, it counted the step without that column or table, for good. The
count is kept outside the step's transaction (`orma_schema_failed_step`), the start that runs the step through drops
it, and a kill counts nothing. The long work on old messages comes later, on the thread of Tox, in slices
(`TrifaToxService.java:1160-1173`).

**The version is never written lower** (level C, docs/KEEP-HISTORY.md, 01.01.2027). `set_new_db_version` writes
neither `orma_schema` nor the highest version written, kept as `PRAGMA user_version`, below what is there, and the
highest version first, in the transaction of the step: a failure after it takes it back with the step. The released
builds before level C write their own version into `orma_schema` at every open, lower than a newer one, and never
write `user_version`; the open takes the higher of the two, so that no step runs again when a newer build opens the
database again. A newer build's database keeps its version, and the open of an older build with level C writes
nothing of it (`update_db`). A database that says no version, whose tables hold rows and have the column of 10242
(`Filetransfer.transfer_start_ts`), opens from 10242, a profile of Khandaq whose version went; rows without it
are still refused. After the steps, the open adds the columns that the steps after 10242 add and the database
lacks, as each step adds them (`add_missing_columns`): the builds before level C counted a step whose column did
not go in. It gathers the statements of the steps and runs none of them; a column that does not go in fails the
open. The steps that run again over a version a build before level C lowered leave the rows the app wrote since
as they are, all but one: 10255 takes the role away from a file of the founder stored since, which shows the
founder's role again once the founder is in the group, as the live role is asked first. 10249 makes muted for good
only a chat whose old switch is on, and the app turns it on only with a mute for good (`ChatMuteStore`), so it
needs no guard of `muted_until`: with one, a chat that a build before 10249 muted over a mute for a time would stay
muted for the paths that read the switch and not for the others.

**A version that does not read** (docs/KEEP-HISTORY.md, 01.01.2027) is no new database. `get_current_db_version`
gives 0 only for a database with no `orma_schema`, a new one. Where the table is there and its read fails, or
`sqlite_master` does not say whether it is there, the open fails at that start and writes nothing, and the next start
reads the version again. Before, any failed read gave 0, and every step ran from nothing over the profile: the rebuilds
of the tables before 10242 put the columns of every step since (edits, reactions, replies, mutes, the captions of
groups, topics) back to what a new row holds, with nothing left to tell. The steps from 0 also refuse a database whose
tables hold a row (`refuse_steps_over_rows`), before any step and with no failed step counted: such a database is a
profile whose version went. A new profile's tables hold none, nor do those of a first start that was cut short. The
failed open leads to the page of level B (docs/KEEP-HISTORY.md), the page of a profile that did not open
(`OpenCutShortTest`).

**The appearance of the profile**, read as it opens (`ProfileAppearance.open`): a read that fails is no profile
without a document. Nothing is written over the document, and the sweep deletes none of the photos it names; the
profile opens as in the system at that start, and the next start that reads the document opens it with its photos.
Before, such a read came back as no row, and a document of defaults took the profile's place
(`AppearanceReadFailsTest`).

**One start.** Khandaq has one process (the manifest names no other), so one lock in `ToxStart` is enough. A receiver
and a screen do meet: an update taken inside the app opens it again as the broadcast comes, and on Android 15 the first
opening after a force stop brings `BOOT_COMPLETED`.

- The states are off, opening, starting and running. The first to come moves it from off; whoever comes later waits for
  the start under way. **Built** (commit 6) as far as the screens need it: the start is taken once in a process
  (`ToxStart.claim`) by the main screen, which then asks for the service and runs the thread of the start; a start after
  it starts nothing, while the first is in its init or before its service is up. Opening is `ProfileStore`'s (below);
  starting and running are told apart by `is_tox_started`, as before. A later screen does not wait: it needs nothing of
  the start; the wait of a screen for a start by itself came with commit 8 (below). A start that failed keeps the
  start taken, as `TOX_SERVICE_STARTED` kept it: where the start fails and the process lives on (an exception before
  the init or in it, or no service after 10 s), the code before commit 6 did not start again in that process either,
  until Log out, an import or a crash; an init that brings no Tox ends the process. So the rules of the identity run
  once in a process, and the starts in a row without a profile are counted no faster than before.
- `ProfileStore` opens the database and the file store once, for everyone; meanwhile the sign-in page shows "Opening
  the profile", as today. Before commit 6 a second caller opened the database again (`ProfileStore.java:165`) and took
  the connection from the first. **Built**: one that comes while an open is under way waits for it and takes what it
  found, when it was for the same key and the same kind of start; otherwise it opens after it, never beside it. Its
  callers are threads of their own, the main screen's and the sign-in page's `kq-open`; the main thread waits for no
  open of another thread (an ANR comes after 5 s), it is refused at once.
- A failed open is not kept: the person's start tries again and goes today's way to the sign-in page and its reason.
  **Built**: one that waited for it opens itself, and the next open opens again.
- **A start by itself** (commit 8, **Built**) takes the one start before it opens the profile (`ToxStart.alone`), on
  the main thread, in the service's `onStartCommand`, and opens on a thread of its own, `kq-start-alone`, with the key
  read as the sign-in page reads it. A main screen made meanwhile waits for it (`ToxStart.screenStarts`) and takes what
  it opened: one open of the database, one core. A person's open takes the open of a start by itself with the same key
  while its database stays open, and the reverse (`ProfileStore`). When the start by itself brings no Tox, the screen
  that waits starts as a person's start does; a core the rules of the identity refused goes on when the person opens
  Khandaq, as a person's start went on after a refused identity before.
- A screen the system brings back without `MainActivity`, after it ended the process, asks for the start too. Today such
  a chat is empty, and Khandaq offline, until the person goes back to the main screen (as the code reads; not tested).
  Not in commit 6, nor in commit 8: a task of its own after commit 8 (§8), where such a chat asks for the start and
  loads its content again.
- `TOX_SERVICE_STARTED` goes. It says both "the service is there" and "Tox was started", so a service the system made
  by itself keeps `MainActivity` from ever starting Tox (`:1718-1730`; seen on 08.12, `SpaceKeeper.java:521-525`). What
  sets it back tells `ToxStart` instead: Log out (`ProfileContentFragment.java:1790`), an import
  (`HelperGeneric.java:5448`), a crash (`MainApplication.java:709`). **Built**: those three call `ToxStart.stopped`,
  and nothing else did set it back (the service's `onDestroy` did not); the worker, the QA receiver, the start gate
  (§2, row 0) and the restart after an import read `ToxStart.started`. The service no longer counts as the start, and a
  second command to the service that runs makes nothing twice: it only takes the service (`onStartCommand`).
- The start no longer hangs on its screen. Today a person who leaves during a long open stays offline (`:897-901`).
  Not in commit 6: a start that goes on after its screen is gone is a start without a screen, and its service may go
  into the foreground from the background only where the start by itself may (§7). Commit 8 brings it where a PIN is
  set: there Tox starts by itself under the PIN (§4) and needs no screen. Without a PIN the person's start still runs
  from its main screen, as before.

**A start by itself never** makes a profile, a database or a file store (`:1661`), counts toward the starts in a row
without a profile (`:3417-3447`), sets the save aside (`TrifaToxService.java:959-965`), logs the profile out, clears
Keystore entries (`DbSecretKeyStorage.java:1491`), or finishes an erase, a restore or a password change. None of those
starts in a row makes an identity either (level B of docs/KEEP-HISTORY.md, 01.01.2027): the anchor stays, and from the
tenth on the next start stops on the sign-in page of a profile that does not open, which asks the person to update and
try again, or to set the profile aside and create a new one, as `IdentityRulesTest` holds. Before level B the tenth
took the anchor away and the eleventh kept a new key pair, and nobody was asked.
When a start by itself fails, it stops the service, posts the notification and ends the process, so the person's start
is a fresh one; a screen that already waits gets the failure.

**Built** (commit 8): the rules run with `byPerson` false (`MainActivity.init_tox_with_heal`). With no save that holds a
profile the start stops before them and the person is asked (row 10); the new anchor of an import waits for the
person's start (row 9); nothing is counted, set aside or made. `IdentityRulesTest` holds each rule so. The process ends
only where no screen of ours is open and nobody is in (§4): the service leaves the foreground and stops first, and the
notification follows the row the gate gives then.

## 7. What Android allows

Read on 21.12.2026. Khandaq targets Android 16 (API 36) and installs from Android 8 (API 26).

| Android | The rule | What follows |
|---|---|---|
| 8, 9 | An app in the background may ask for a foreground service, and both broadcasts reach a receiver of the manifest ([page](https://developer.android.com/about/versions/oreo/background), [list](https://developer.android.com/develop/background-work/background-tasks/broadcasts/broadcast-exceptions)) | works |
| 10 | No screen from the background ([page](https://developer.android.com/guide/components/activities/background-starts)) | why today's way ends at Android 9 |
| 11 | A service started from the background cannot use the microphone or the camera ([page](https://developer.android.com/about/versions/11/privacy/foreground-services)) | a call is answered from a screen, as today |
| 12 | No foreground service from the background, except after `BOOT_COMPLETED`, `LOCKED_BOOT_COMPLETED` or `MY_PACKAGE_REPLACED`, on a high priority push, with the battery exemption, after a tap of the person and a few more ([page](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)). A sticky service may come back ([page](https://developer.android.com/reference/android/app/Service#START_STICKY)) | the receiver may; the worker only with the battery exemption |
| 13 | Stop in the list of active apps ends the whole app without a callback ([page](https://developer.android.com/develop/background-work/services/fgs/handle-user-stopping)). An app the person restricted gets no `BOOT_COMPLETED` until it was started some other way ([page](https://developer.android.com/about/versions/13/behavior-changes-13)) | §2. Restricted: offline after a restart, as today. A service that is refused, with an exception or without one, leaves the notification |
| 14 | Each service names its type; `specialUse` asks for nothing at run time, and Google reviews its use in the Play Console ([page](https://developer.android.com/develop/background-work/services/fgs/service-types)) | works; Q11 |
| 15 | After `BOOT_COMPLETED` no service of the types dataSync, camera, mediaPlayback, phoneCall, mediaProjection or microphone ([page](https://developer.android.com/about/versions/15/behavior-changes-15#fgs-boot-completed)). `specialUse` is not in the list and has no time limit ([page](https://developer.android.com/develop/background-work/services/fgs/timeout)). The first opening after a force stop also brings `BOOT_COMPLETED` ([page](https://developer.android.com/about/versions/15/behavior-changes-all)) | works; §6 |
| 16 | New limits for jobs, none for this ([page](https://developer.android.com/develop/background-work/services/fgs/changes)) | works |

- **`startForeground`:** within 5 seconds ([page](https://developer.android.com/about/versions/oreo/background)). The
  service calls it first, in `onCreate`.
- **A receiver** has 10 s for a foreground broadcast and 60 s for a background one, since Android 14 up to twice that on
  a busy phone; the cold start of the app counts
  ([page](https://developer.android.com/topic/performance/anrs/diagnose-and-fix-anrs)). It asks the gate, asks for the
  service, and ends.
- **The permission after a broadcast:** how long it lasts the pages do not say; the code of Android 16 gives 20 s
  (`DEFAULT_BOOT_TIME_TEMP_ALLOWLIST_DURATION`). So the service is asked for inside `onReceive`.
- **A high priority push** gives a "brief" permission
  ([page](https://developer.android.com/develop/background-work/services/fgs/launch)), and Google may lower the priority
  of an app whose pushes show nothing
  ([page](https://firebase.google.com/docs/cloud-messaging/android-message-priority)): the code asks `getPriority()`.
- **Stopped state:** after Force stop no broadcast comes until the person does something with the app
  ([page](https://developer.android.com/reference/android/content/pm/ApplicationInfo#FLAG_STOPPED)). Android 15 says
  that only the person should end it ([page](https://developer.android.com/about/versions/15/behavior-changes-all)), so
  an update should not, and in the code of Android 16 it does not. For older versions I found no answer.
- **Before the first unlock** after a restart the profile's files are closed; `BOOT_COMPLETED` comes after it
  ([page](https://developer.android.com/privacy-and-security/direct-boot)). A phone that restarts at night is offline
  until the morning's unlock, whatever we do; only a system update may unlock the files by itself, on phones whose maker
  built that in (Android 11 and later, [page](https://source.android.com/docs/core/ota/resume-on-reboot)).

**Makers, not tested.** Samsung puts an app not opened for about 3 days to sleep and restricts its services
([page](https://developer.samsung.com/mobile/app-management.html)). For the others I found only a community's site,
[dontkillmyapp.com](https://dontkillmyapp.com): Xiaomi, Oppo and Vivo have an autostart permission the person gives per
app, and Huawei can keep apps from running after a restart. There the broadcast may never come and Khandaq is offline
until opened, as today; the worker and a push are second chances.

## 8. The options, and the way

| | Option | Cost | Risk | |
|---|---|---|---|---|
| A | Only the notification | 1 commit, a sentence in 37 languages | none for the profile; the person must act after every update | the first commit, not the end |
| B | `ToxStart` for both ways in | 10 commits; about 900 lines moved or made static, 500 new (an estimate) | medium, in commits 5 and 6 | **decided** |
| C | A second start inside the service, `MainActivity` untouched | about 5 commits | high: two copies of the rules that guard the identity; one that falls behind makes a new ID | no |
| D | A screen after the broadcast | 1 commit | Android 10 and later forbid it | no |
| E | A push alone starts Tox | needs B | offline to everyone until somebody writes; nothing without Google | a part of B |

Commits 2 to 7 change nothing a person sees. Each can stand in a release while the app is still opened by hand, so a
fault of the move shows itself before anything starts alone. Every commit brings its tests.

| # | Commit | Files |
|---|---|---|
| 1 | The notification after an update or a restart, where the gate would start or notify. **Built** (§9) | new `StartGate.java`, `StartNotice.java`; `BootReceiver.java`, `AndroidManifest.xml` (one action more), `AppLockHelper.java` (the first screen takes it back), `TrifaToxService.java` and `NetworkKeepAliveWorker.java` (the day Tox ran), `res/values*`, the translation memory |
| 2 | The settings are read in one place, as the proxy is already (`SocksProxy.load`). **Built**: `AppSettings`, which the main screen reads as it did. A process without the screen has, as before, the proxy and, of the main screen's settings, only the notification switches and Hide emoji of living beings | new `AppSettings.java`; `MainActivity.java`, `MainApplication.java` |
| 3 | What a running Tox needs is made without an activity (§1, second table). **Built**: `ToxStart` makes from a context the metrics, the handler of the main thread and the context of the helpers, the folders for files, the audio manager, the notification channels with their ids and the folder of the save. The main screen, the first screen and the QA receiver call it where they made them before, so nothing else changes yet. The settings: `AppSettings.load` takes a context since commit 2; a process without the main screen reads only those of row 2 until the commit that starts Tox without it. The key and the look of the profile come with the open (§3, §6) | new `ToxStart.java`; `MainActivity.java`, `StartMainActivityWrapper.java`, `QaGroupBroadcastReceiver.java` |
| 4 | The file store opens with the database, off the main thread; only a person's start makes a new one. **Built**: `ProfileStore.open` opens it after the database and the profile's mode, the order of before, and waits for it; the main screen no longer opens it on the main thread. It opens on one thread, `kq-files`, that lasts as long as the process, as the main thread did: IOCipher keeps a mount as the connection of the thread that made it and closes it when that thread ends, while the store still counts as mounted, so an unmount after that would free it a second time (read in `libiocipher2.so` of IOCipher 1.0.28). No code reaches such an unmount today (`TrifaToxService.stop_me` has one, and its one caller, `MainActivity.exit_application_from_menu`, is called by nothing); the thread keeps the state of before for a commit that adds one (Q15). Any other thread opens a connection of its own at its first touch of the store, as before; the main thread is now one of them, so its first touch pays for that opening, which the mount paid before; not measured. Every way to the main screen comes after such an open in its process, and the crash that forgets the store forgets the database too (`MainApplication.java:705-706`), so the next start opens both. A store that does not mount, also after a second try, is made new only when a person started the open, which both callers are until commit 8; a start by itself fails instead. A new profile has no store, and IOCipher does not mount a path that is not there (its native library says "does not exist or is not readable"), so every new profile is made that way, as before | `ProfileStore.java`, `MainActivity.java` |
| 5 | The start of Tox takes a context, not an activity: `tox_thread_start`, `init_tox_with_heal` and the four methods they call become static where they stand; not a line of the identity rules moves or changes. **Built**: the four are `own_pubkey_anchor`, `newest_usable_parked_savedata`, `accept_loaded_identity` and `register_khandaq_lossless_pktids`. The start takes the context its settings and keys come from, and the instance of the two native methods of an instance it calls, `init` and the registrar of packets, whose C code takes only the class from it (§1, Q8); the main screen passes itself for both, as `this` was before, and `global_start_tox` stays a method of the screen. Inside the rules only those receivers changed. `TrifaToxService` needed nothing: its part of the start, `tox_thread_start_fg`, is a method of the service already | `MainActivity.java` |
| 6 | One start at a time (§6). **Built**: the main screen takes the start once in a process (`ToxStart.claim`) and asks for the service and runs the thread of the start under it; Log out, an import and a crash give it back (`ToxStart.stopped`); `TOX_SERVICE_STARTED` is gone, so a service the system made counts for nothing, and a second command to the service makes nothing twice. `ProfileStore.open` is one at a time, and the main thread waits for no open of another thread. Not a line of the identity rules moves. A screen the system brings back, and a start that goes on after its screen is gone, come with commit 8 (§6). `CheckPasswordActivity` and `StartMainActivityWrapper` needed nothing: the open is one at a time where it is | `ToxStart.java`, `ProfileStore.java`, `MainActivity.java`, `TrifaToxService.java`, `ProfileContentFragment.java`, `HelperGeneric.java`, `MainApplication.java`, `NetworkKeepAliveWorker.java`, `QaGroupBroadcastReceiver.java`, `StartGate.java` |
| 7 | The lock before an open profile (§4). **Built**: the first screen puts the PIN in front of the main screen whenever the lock is due, and the sign-in page keeps its rule, so when Tox starts does not change (§4); the code that raises the PIN over a screen hides what the screen shows until the PIN is in; a tap on the service's notification opens the first screen. The first screen leaves the second space as it was; a lock without a PIN, the calls and the crash screen hide nothing | `StartMainActivityWrapper.java`, `AppLockHelper.java`, `HelperToxNotification.java` |
| 8 | **Khandaq starts by itself** after an update and a restart; a wake lock of 3 minutes at most, until it is online; the switch. **Built**: the receiver asks the gate in `onReceive` and, at row 12, the service, with a command of its own (`ToxStart.ask`, `ACTION_ALONE`); the service takes the start, opens the profile on a thread of its own, makes on the main thread what the main screen made, sets the core's volume (Q14) and starts Tox with the instance never shown (Q16, B) and `byPerson` false (§6). A partial wake lock (`StartWakeLock`) holds from the command until Tox is online or brings none, 3 minutes at most. A foreground the system refuses ends the start as one that brought no Tox; before, the exception ended the process. The first screen starts Tox so under its PIN (§4). The switch is a key of its own, on by default and not drawn at level 2 (§10). Android 8 and 9 no longer open a screen after a restart | `ToxStart.java`, `StartGate.java`, new `StartWakeLock.java`, `TrifaToxService.java`, `BootReceiver.java`, `StartNotice.java`, `StartMainActivityWrapper.java`, `AppLockHelper.java`, `MainActivity.java`, `ProfileStore.java`, `SettingsActivity.java`, `res/xml/pref_general.xml`, `res/values*`, the translation memory, `design/DESIGN.md`, in `docs/`: `PARITY.md`, `PARITY-settings.md`, `POWER.md`, `ANDROID-PERMISSIONS.md` |
| 9 | A wake push and the 15-minute worker start it | `WakePush.java`, `PushPreviewReceiver.java`, `KhandaqFirebaseMessagingService.java`, `NetworkKeepAliveWorker.java`, `docs/WAKE.md` |
| 10 | The system brings it back: `START_STICKY`; the places that end the process on purpose stop the service first | `TrifaToxService.java`, `SpaceKeeper.java` and the other callers of `System.exit` |

**After commit 8, a task of its own** (main, 22.12.2026): a chat the system brings back in a new process asks for the
start and loads its content again (§6).

**Risk, honestly: medium.** The worst that can happen is not a crash but a new identity, because every contact is lost
with the old one. It stands in commits 5 and 6. What holds it: the rules stay where they are, a start by itself may not
make or set aside anything, and two failures in a row end in the notification.

## 9. The interim step

Commit 1 alone, built on 21.12.2026 for 0.2.118: the notification of §3 after an update and after a restart, on every
version of Android.

- **Who gets it:** the last column of the table in §2. The first update to it asks everyone with a finished profile who
  is logged in and wants notifications.
- **Android 8 and 9** with Start after a restart on: a restart opens the screen as before, and nothing is posted.
- **The channel** is that of "A contact is trying to reach you", not the service's, which many people hide. The
  notification itself makes no sound there.
- **It goes** at the first screen of Khandaq, the PIN's too (`AppLockHelper`, where every screen of ours is seen).
- **By eye** it is looked at in the update window of that release; the tests are in §11.

**Why ahead of the rest (Q5).** Nothing of it is thrown away: the sentence, the gate and the receiver stay, and level 2
and a failed start need the same 37 translations. It touches no code of the start, and commits 2 to 7 need several
releases to settle. Against it: who updates every night sees it every morning until commit 8. It is silent, one line,
and true.

**With no code:** fewer builds to Play until commit 8 is out (Q6).

## 10. What the person sees

- **The service's notification** stays: "Khandaq", "Running in background", silent, hidden on the lock screen, no name;
  since commit 7 a tap opens the first screen, so the PIN comes first when it is due
  (`HelperToxNotification.java:121-156`).
- **The notification of §3:** until commit 8 after every update and restart, then only where a person is needed; after
  an update that went well nothing new shows then.
- **Settings, Startup:** Start after a restart stands on every version again, on by default (Q2), with new words under
  it: "After the phone restarts and you unlock it, Khandaq is online again by itself." The old words go
  (`air_pref_start_after_restart_summary`, `air_pref_boot_title`, `air_pref_boot_message`). At level 2 the row is not
  drawn; the lock's page says why already (`air_lock_level2_note`). **Built** (commit 8).
- **No switch for updates:** Khandaq comes back as it was. With the switch off, that is only when it ran since the
  phone started.
- **A new key for the switch,** `start_after_restart`. The old one, `start_on_boot`, is not carried over, because it
  cannot tell a choice from the default: its default is false (`res/xml/pref_general.xml:13`), and the framework
  writes that default as soon as the settings page is built (`SettingsActivity.java:464`, `addPreferencesFromResource`;
  `TwoStatePreference` stores the value it starts with), so Off there is mostly nobody's choice; lines of `1ed007a45`.
  Who turned it off by hand on Android 8 or 9 finds it on once more.

New words in all, each in 37 languages: the sentence of §3, in commit 1, and the line above.

## 11. Tests

**Plain JVM**

- `StartGateTest`: every row of §2, alone and in its order (commit 1 brought it, with the rows it has). Commit 8 added
  rows 6 and 8 to 11: the switch off keeps Khandaq offline after a restart, and after an update unless Tox ran since
  the phone started; under the lock the switch and the days unused do not hold; two starts by itself of one version
  that brought no Tox ask the person; a running Tox notes the start of the phone and ends the count.
- `AppSettingsTest`: every setting of the two old blocks with its default; they agreed wherever both read one (commit 2
  brought it).
  `PushRoutesWiringTest` holds already that the proxy is read before anything can ask.
- `ToxStartTest`, with a fake opener and a fake core: two callers at once give one open and one core; a failed open is
  not kept; Log out, an import and a crash allow the next start; a start by itself makes, counts and renames nothing.
  Commit 3 brought its first part: what a running Tox needs is made from the application's context with no database,
  no screen and no service, and the screens and the QA receiver take it from `ToxStart` where they made it before.
  Commit 6 brought its second: the main screen takes the one start and starts the service and the thread under it,
  three give it back, the first two once Tox is down, and the rest read it there; the starts themselves are
  `OneStartTest`'s. Commit 8 brought its third: the start by itself takes the steps of the main screen in their order,
  and the instance never shown reaches only the two native methods of an instance.
- `OneStartTest` (Robolectric, commit 6), with the stand-in core of `IdentityRulesTest` and the app's own service, made
  as the system makes it, the very same tests before commit 6 and after it. The service alone starts no core; a
  second command to the service that runs makes nothing twice (one notification, no receiver, no thread of Tox, and
  the worker is the application's); a service the system made does not keep the screen from starting; a second start
  while the first is in init or before its service is up, and many at once, give one core; a start after an init that
  failed, with only the anchor or with a save no key opens, asks the core nothing and counts nothing; after Log out, an
  import or a crash the next start starts again; the 15-minute worker starts no core, alone or beside a start. The
  open: two at once are one; one with another key, or for the other kind of start, opens after the one under way; a
  failed open is not kept, and one that waited for it opens itself; the main thread waits for no open of another
  thread. Before commit 6 five fail: the service the system made, the second start before the service is up, many
  at once, and both of two opens at once. Commit 8 added one: the open by itself is taken by the person's open while
  it stands.
- `ProfileStoreTest`, with a stand-in for IOCipher (commit 4): the file store opens after the database and the mode,
  with their key, on one thread that outlives the open and is the same for every open; an interrupt does not cut the
  open short; what the store throws reaches the open as it was; a mounted store is taken as it is; a mount that throws
  is tried once more; a store that does not mount is made by a person's start and never by a start by itself; one that
  is not made fails the open, which goes to the sign-in page as before; the main screen opens none of its own. The tests
  of the versions of Android open the store as the sign-in does (`OldAndroidProfile`).
- `OpenCutShortTest` (Robolectric, built with Q9): the steps after 10242 on an SQLite file, made as `AppSchemaForTest`
  makes them with two rows in every table, cut after each one, failed at each statement, and cut by the old way after
  each statement, then run again by the next start: the same schema, the same rows. Also a rebuild of a table cut short
  by the old way (10241), a new profile (the schema the old way gave it), a version table with no row, and a step that
  fails at every start: two starts stop at it, the third runs it the old way and the rest after it, and a kill counts
  no failure. Level C (01.01.2027): a step that fails on a column, an update or an index stops the open with none of
  its columns, and the next start goes on; the old way stops at a column or a table it cannot make and passes over
  one that is there and an update; a newer database keeps its version and runs no step; a version is never written
  lower; a database an older build lowered runs no step again; the highest version goes back with a step that
  fails; the steps run again from each released version change no row the app wrote; a profile whose version went
  opens from 10242, rows without its column still open nothing; a column a step passed over is added at the next
  open, one that cannot be added stops it, and an open with every column writes nothing but the version.
- `IdentityRulesTest` (Robolectric, commit 5), with a stand-in for the native library: the rules that guard the
  identity as the start runs them, the very same tests before commit 5 and after it. Only the anchor left: no Tox
  at all, the session may write nothing, the start is counted; a save of fewer than 32 bytes counts as none. No
  start in a row without a profile forgets the anchor or asks the core for a key pair, twelve of them in the test;
  from the tenth on the profile is noted as one that does not open, so the next start asks the person (level B,
  01.01.2027; before it the tenth forgot the anchor and the eleventh kept a new key pair). Only the save:
  opened under the key of now, and its key becomes the anchor. A save of another identity than the anchor:
  refused, nothing written over it. A save under the key of before: opened with that key and written again under
  the key of now, after the check and never before it. A save that no key opens: kept as it is, and the next start
  goes to the sign-in page. The newest copy set aside comes back as a copy. An import moves the anchor once.
  Commit 8 runs the rules by itself too, in 11 tests: only the anchor is left to the person and not counted, no start
  counts toward the tenth, a save cut short stays as it is, a save of another identity is refused and the core keeps
  it, a save no key opens is kept and no key pair is made, no copy set aside comes back, an import moves no anchor;
  the save under the key of before is written again under the key of now, as by a person.
- `LockHidesScreenTest` (Robolectric, commit 7): a screen the PIN is raised over as it starts, in a new process or
  back after the interval, shows nothing until the PIN is in and shows again when it comes back, also the main screen
  under a chat that came back first, and no second PIN comes. A lock without a PIN, a screen with no lock, the calls
  and the crash screen hide nothing. Before commit 7 the first two of its three fail.
- `StartLockFirstTest` (commit 7 widened it): the first screen puts the lock in front of the main screen whenever the
  lock is due, at level 2 too, and not in the second space; in front of the sign-in page only while the gate is up and
  not at level 2, so after the interval in a process unlocked before the page comes first, as before. By the words of
  the code: the screen under the lock is made when the lock finishes, the gate up from then, and the tap on the
  service's notification goes through the first screen, with a request code of its own. Since commit 8: under the PIN
  in front of the sign-in page, Tox starts by itself before either screen is asked for.
- `StartByItselfTest` (Robolectric, commit 8), with the stand-in core of `IdentityRulesTest`, the app's own service
  and folders of its own (`OwnFolders`, as `DeleteGuardTest` asks of every test that runs a delete of the app): a
  restart starts Tox with no screen, the service in the foreground, one open and one core, the wake lock held until
  Tox is online, and the open kept for the person's; a main screen made meanwhile waits, and the sign-in takes the
  open; a start taken already is not taken again; with no screen, a start that brings no Tox, or a core the rules
  refused, ends the process and asks the person, and once the person is in it ends nothing; a screen that waits takes
  over when no Tox came; the PIN page keeps the process until the person leaves it, as the lock's own callbacks tell,
  and leaving ends nothing without a start by itself that failed; a refused core goes on when the person opens
  Khandaq; a service the system keeps out of the foreground gives the start back, and the service tells the start
  whether it is; under the lock Khandaq starts once until Tox runs.
- `StartWakeLockTest` (commit 8): the lock of the system is partial and goes by itself after 3 minutes; only a start
  that holds it lets it go; the start by itself holds it, and online or no Tox lets it go.
- `StartAfterRestartTest` (commit 8 rewrote it): the switch is a key of its own, on by default, with no row at
  level 2; the key before changes nothing, Off or On; a restart and an update start Khandaq with no screen; with the
  switch off a restart starts nothing and asks nothing; a service the system refuses is said.
- These hold the old places by their words and change with them: `StartAfterRestartTest`, `StartLockFirstTest`,
  `SettingsSectionScreensTest`, `ProfileStoreTest`, `SpaceSwitchWiringTest`, `NetworkHoldTest`, `NetworkSwitchesTest`,
  `SocksProxyTest`, `KhandaqCommunityTest`,
  `WakePushTest`, `WakeWiringTest`, `QaReceiverInBackgroundTest`, `BackgroundWorkRowTest`, `SettingsContractWordsTest`,
  `SettingsNetworkKitTest`, `ToxStartTest`; the registrar of packets is held by `ContactIdsWiringTest`,
  `GroupInviteMembersWiringTest`, `HelperMessageSeenTest`, `PushPreviewWiringTest` and
  `FileReofferAfterTheirCancelTest`.

**Robolectric, `:app:testOldAndroid`**, on Android 8.1, 9, 10, 11 and 14, one test in a class as `OnOldAndroid` asks

- `NeverShownScreenTest` (commit 8): Tox started by itself, no screen; each kind of callback comes in with its
  notification, a message, a request to be a contact, a file, an invitation to a group and to an old conference, and a
  call with its screen over the lock; the instance of the native methods is never attached as an activity, and no
  main screen is made. The plan named a `StartWithoutScreenTest`; its other parts are in `StartNoticeTest` (no activity)
  and `StartByItselfTest` (the foreground, one core), which hold them on the JVM.
- `StartNoticeTest` (commit 1; commit 8 changed it): both broadcasts reach the receiver of the manifest. Where Khandaq
  can start by itself they ask its service, on every version, and open no screen; where it cannot they give one silent
  notification, with no save that holds the profile and after two starts by itself that brought no Tox, whose tap opens
  the first screen; a screen, the PIN's here, takes it away, and nothing is asked or started while one is open; with
  the switch off a restart starts nothing and asks nothing, and the key before opens no screen on 8 and 9 either; with
  notifications off there is none. Level 2 is `StartGateTest`'s.

**Before commit 8**, on the code of `1ed007a45`: `StartGateTest`, `StartByItselfTest`, `StartWakeLockTest` and
`StartAfterRestartTest` do not compile, as they call what commit 8 adds. The rest run with three words of the tests
made by hand (the key of the switch as its string; the handler and the instance in `OldAndroidProfile`): 11 of
`IdentityRulesTest` fail, every test of a start by itself, as the start cannot be told it is one; 5 of `ToxStartTest`; 2
of `OneStartTest`; one each of `StartLockFirstTest`, `BackgroundWorkRowTest`, `SettingsSectionScreensTest` and
`KhandaqCommunityTest` (the wake lock let go as the node comes online); and `StartNoticeTest` on every version, at the
key of the switch and, without that step, at the start after a restart.
`NeverShownScreenTest` passes before commit 8 too: commits 3 and 5 made the callbacks work with no screen, and it holds
that from now on. `DeleteGuardTest` holds the tests themselves, before and after.
- `PinBeforeOpenProfileTest` (commit 7): Tox runs, started without a screen, its service in the foreground, a PIN set.
  A chat the system brings back gets the PIN and shows nothing under it; the first screen, from the icon and from a
  tap on the service's notification, starts the main screen and the PIN at once, the PIN on top, the gate up; the main
  screen, made once the PIN is in, shows the list and asks no second PIN. Before commit 7 three of its steps fail on
  every version: the chat shows, the icon opens the main screen alone, and the tap opens the main screen itself.

**One emulator window**, API 36, 28 minutes at most, with two debug builds of one key (the last release and commit 8)
and a contact on a computer. `P` is `com.khandaq.messenger`. "It runs": `adb shell dumpsys activity services P` shows
the service in the foreground, `dumpsys activity activities` shows no screen of `P`, and the log has one start.

| Min | Step | Right when |
|---|---|---|
| 4 | Install the old build, make a profile, set a PIN, add the contact, press Home | a message comes in |
| 3 | `adb install -r` the new build, touch nothing for a minute; the contact writes | it runs; the message notifies by the level |
| 2 | Open it from the icon while `screenrecord` runs | the PIN comes first, no frame of the list; still one start |
| 3 | `adb install -r`, and the icon at the same moment, three times | one open and one start each time |
| 3 | `adb shell am force-stop P`, `adb install -r`, wait a minute, open it | no process before the tap, one start after it |
| 2 | `adb shell cmd activity stop-app P`, wait a minute, open it | nothing starts by itself; opening works |
| 3 | Orbot on in Settings, no Orbot on the phone, `adb emu network capture start FILE`, `adb install -r` | no packet to a bootstrap node or our relay; no crash |
| 4 | Orbot off, `adb reboot`, unlock | it runs; the message comes in |
| 2 | Log out, `adb install -r` | no service, no notification |
| 2 | Log in, level 2, `adb install -r` | only the notification; its tap asks for the PIN |

Not in it: Orbot itself, a large profile, Android 12 and 13, the makers' phones. Commits 9 and 10 need a short window
each. `design/check.sh`, the unit tests and `scan_apk.py` run for each commit as always.

**Two windows ran** on 23.12.2026, each 28 minutes at most, with master's debug build and commit 8's, signed with one
debug key. The contact was a second emulator with Android 9, and there was no network but five DHT nodes started for
the test on the loopback of the computer that ran them, each emulator and each node in a sandbox. Window 8b, Android
16 on 16 KB pages, ran rows 1, 2, 4, 5, 6 and 8 of the table; window 8a2, Android 11, ran row 2 with a file in place
of the message, and row 9. Rows 3 (`screenrecord`), 7 (Orbot) and 10 (level 2) were not run. Both passed; the message
of commit 8 has what each showed.

## 12. iOS and the desktop

**iOS** starts nothing by itself, after an update or a restart. The launch only prepares
(`khandaq-ios/Antidote/AppDelegate.swift:114-135`); the profile and Tox start when a window's scene connects
(`khandaq-ios/Antidote/AppDelegate.swift:140-235`), and a background fetch reconnects only a session that already runs
(`khandaq-ios/Antidote/AppDelegate.swift:311-337`). Until the app is opened, pushes are shown by the system and the
notification extension. `n/a` in the matrix stays right.

**The desktop** starts with the system when the person turned that on (off by default), with the current profile
(`-p`), which opens by itself when it has no password or a stored one (`khandaq-desktop/src/appmanager.cpp:381-409`,
`khandaq-desktop/src/appmanager.cpp:546-585`); level 2 asks for the PIN first. After an update it comes back by itself,
because an update runs only when the person pressed Update (`khandaq-desktop/windows/qtox64.nsi:265-269` on Windows).
`yes` stays right.

## 13. What I could not find out

- Why the system started the service again on 08.12 although it is `START_NOT_STICKY`. The design does not depend on
  it: a service without a start asks the gate, and starts or stops. The window of commit 6 (22.12, Android 9 and 11)
  showed one way. It killed the process (`kill -9`) 7 ms after the native init of the start began; the main screen
  had asked for the service 4 to 5 ms before that init, and the command had not reached the service yet (the killed
  process had one `onStartCommand`, from `am`). The system made the process again at once for the main screen that
  had been on top, and made the service again in it ("Scheduling restart of crashed service", on Android 11 "for
  start-requested"). In the new process the service came up 0.2 to 0.4 s before the main screen took the start, and
  the start ran under the PIN, which since commit 7 also hides such a main screen (§4). Whether 08.12 went that way is
  not known.
- How long the first open after an update takes on a phone with a large profile. The wake lock's 3 minutes are a guess
  until it is measured.
- Whether an update keeps a stopped app stopped on every version, and whether a sticky service comes back after Stop in
  the list of active apps. On Android 16 an update after a force stop started nothing before the tap, and after Stop
  nothing started by itself for a minute and no service stood (window 8b, 23.12.2026). The other versions, and a
  sticky service, are commit 10's.
- Whether Orbot is ever found running by its process on today's Android (`:3277`). I expect not: then every start with
  Orbot waits the full time, as now.
- How often Google lowers the priority of our wakes, and what each maker's autostart blocker does.
- Whether iOS connects a scene when it launches the app for a push in the background.

## 14. Questions

1 to 12 were decided by main on 21.12.2026, all as recommended; the owner is told and may change 1 to 6. 13 came with
commit 1 and was decided by main on 22.12.2026, as recommended. 14 came with commit 3 and was decided by main on
22.12.2026, as recommended. 15 came with commit 4 and was decided by main on 22.12.2026. 16 came with commit 5 and was
decided by main on 22.12.2026.

| Q | Question | Whose | Decided |
|---|---|---|---|
| 1 | Does Khandaq start by itself after an update and after a restart? | owner | Yes, by option B. |
| 2 | Is Start after a restart shown on every version and on by default? | owner | Yes. A messenger that stays silent after a restart is a fault to the person, not a choice. |
| 3 | After Stop in the list of active apps, does it stay off until the person opens it, the phone restarts or an update comes? | owner | Yes. |
| 4 | May a wake push start Tox? | owner | Yes, with high priority only (commit 9). |
| 5 | Does the notification (commit 1) ship first and alone? | owner | Yes, in 0.2.118 (§9). |
| 6 | Fewer builds to Play until commit 8 is out? | owner | Yes: after 0.2.118 one every few days, except for a fix that cannot wait. |
| 7 | Level 2: only the notification? | main | Yes; DESIGN-spaces.md D6 decided it already. |
| 8 | `init` without an activity: an instance that is never shown now, the line of C later? | main | Yes, the C with the next planned build of the native library. |
| 9 | Migrations in a transaction, and a failed step that does not count as done? | main | Yes, as a task of its own: built on 22.12.2026 (§6). |
| 10 | Orbot that Khandaq can see, start and notice on Android 11 and later? | main | Yes, as a task of its own, tested with Orbot. |
| 11 | The Play Console's text for `specialUse` says that the service also starts after an update and a restart? | main | Yes, before commit 8 ships; main looks at the text there. |
| 12 | `START_STICKY` one release after the rest? | main | Yes: it can bring a crash back in a loop, and by then the counter of row 11 is proven. |
| 13 | When the switch comes (commit 8), does row 6a, the 30 days, stay beside it? | main | Yes: no update should bring an app back to life that nobody opened for a month. |
| 14 | The volume of the native audio in a process without the main screen. The main screen sets it to 100 percent (step 17, `na_set_audio_play_volume_percent(100)`); before that, and in a process without the screen until a call or a group sets it, its factor is the start value, `native_audio_volumeMultiplier = -20.0f` (`khandaq-android-trifa/android-refimpl-app/native-audio-jni/src/main/cpp/native-audio-jni.c:210`). As the code reads, the factor is used only for a volume above 0 and below 100 (`native-audio-jni.c:479-481`), the volume starts at 100 (`native-audio-jni.c:208`), and the one setter sets both for a volume from 0 to 100, so such a process plays at full volume as one with the screen does; not tried on a phone. The factor of toxcore's side, `volumeMultiplier = -20.0f` (`khandaq-android-trifa/jni-c-toxcore/jni-c-toxcore.c:238`), is set only by the screens of calls, with or without the main screen. Does the start without the screen set the volume as the main screen does? I recommend it does, so both ways start alike. | main | Yes: the start by itself sets it as the main screen does, the core's own volume; the phone's is not touched (`ToxStart`, commit 8). |
| 15 | Where does an unmount of the file store run, once some code needs one? IOCipher keeps a mount twice: as the own connection of the thread that made it (libsqlfs in `libiocipher2.so` of IOCipher 1.0.28 sets it with `pthread_setspecific` under a key whose destructor is `sqlfs_t_finalize`) and as the pointer that `unmount()` closes. When that thread ends, its connection is closed while the store still counts as mounted, and an unmount after that would free it a second time. Neither mount nor unmount takes a lock: no `pthread_mutex` call in the native functions of `VirtualFileSystem` nor in the open and close of libsqlfs (read in the x86_64 build). An unmount closes only the connection of the mount; those that other threads opened at their first touch of the store stay counted, so `isMounted()` stays true after it. No code unmounts today (§8, row 4), and commit 4 opens the store on `kq-files`, a thread that lives as long as the process (`ProfileStore.FILES_THREAD`). | main | On `kq-files`, through `ProfileStore` as the mount, so the two never run at once and the connection of the mount is closed once. |
| 16 | How does the start without the screen (commit 8) call the two native methods of an instance, `init` and the registrar of packets? Since commit 5 the start takes them through `natives`. The C code of `init` takes only the class from it (`khandaq-android-trifa/jni-c-toxcore/jni-c-toxcore.c:3105-3107`), and that of the registrar does not read it (`jni-c-toxcore.c:3721-3732`). The ways, and their cost. **A: static natives, the C changed.** The C of `init` takes the class it is given, or finds `MainActivity` by its name, as it does already when built with `JAVA_LINUX` (`jni-c-toxcore.c:3108-3110`). That is a new native library for the four ABIs, which the pins in `khandaq-android-trifa/android-refimpl-app/app/nativelibs/SHA256SUMS.txt` take only with a deliberate rebuild of the native stack, and the Java and the library in one commit: a library of before under a static `init` would take the class of `Class` for that of `MainActivity` and find none of its callbacks. The registrar alone needs no C: its JNI name is the same for a static method, and it does not read what it is given. **B: an instance never shown** (Q8, now). `new MainActivity()`, made once and kept for the process; nothing to build. It must be made on the main thread: the constructor of androidx's `ComponentActivity` adds lifecycle observers, and androidx allows that only on the main thread (`LifecycleRegistry`, read in activity 1.9.0 and lifecycle-runtime 2.7.0). The fields of `MainActivity` that its constructor fills are nulls, flags, numbers and two objects (`:672`, `:683`). It is not a context, so it may go only where `natives` goes. **C: another way.** The natives on a class of their own (other names in the C, or `RegisterNatives`) cost the rebuild of A and more C. An object made without its constructor (`sun.misc.Unsafe.allocateInstance`) is a hidden API of Android, which a later version may refuse. I recommend B for commit 8, and A with the next planned build of the native library, as Q8 says. | main | B for commit 8; A with the next planned build of the native library. |
