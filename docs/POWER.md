# Power: little work in the background

The owner's task 10 (30.11.2026), for Android, iOS and the desktop in one wave. This file is the contract of PWR-01
in [PARITY.md](PARITY.md): what to look for, how to measure it, what may not get worse, and when a platform is done.
Presence has its own row (PWR-02, task 19A). The state of each client is in the PWR-01 row.

## The complaint and the goal

People say that Khandaq drains the battery, most of all where the system lets it work in the background without
limits. The goal is the level of WhatsApp and Telegram: in the background, with the screen off and at rest, the app
spends almost nothing. None of this may cost:

- a message that comes later;
- a missed call;
- a lost notification;
- clients out of step with each other.

The system's limits on background work are not the answer: the app has to spend little with "no restrictions" too.

## What is particular to Khandaq

Khandaq is peer to peer over Tox. No server holds the messages, and being connected is several things at once:

- toxcore: the DHT over UDP, TCP relays, onion, the pings of friends, reconnects;
- the loops of `tox_iterate` and `toxav_iterate`;
- in NGC groups, the pings of the peers and their sync.

And besides:

- the push relay (`infra/push/relay`, [PUSH_RELAY.md](PUSH_RELAY.md)) wakes whoever a message or a call is for;
- on iOS, PushKit and CallKit.

So the main question is how much traffic and how many wake-ups the core makes at rest, and whether it can rest in
an economy mode in the background and be woken by a push without a message coming later.

## 1. The audit: what to find on each platform (file and line, how often, at what cost)

- **Background services.**
  - Android: a foreground service, `WakeLock`, `WifiLock`, `AlarmManager`, `JobScheduler` and `WorkManager`, loops
    of `Handler.postDelayed`, `BroadcastReceiver`.
  - iOS: the background modes of `Info.plist`, `BGTaskScheduler`, PushKit, background audio,
    `beginBackgroundTask`.
  - The desktop: Qt's timers.
- **The core's loop.**
  - How often `tox_iterate` runs: at a fixed interval or by `tox_iteration_interval`.
  - Whether `toxav_iterate` runs with no call.
  - How many threads, and how they sleep.
  - Whether anything waits busily.
- **The core's network at rest:**
  - UDP, or TCP only;
  - how many TCP relays are kept;
  - how often the DHT, friends and groups are pinged;
  - reconnects on a bad network: a growing delay, or the same attempt again and again;
  - how many groups and peers (Khandaq Community) there are, and how the traffic grows with them.
- **Push:**
  - how and when the app registers;
  - what it wakes;
  - what happens after a wake: how long the full mode lasts.
- **The app's timers and periodic checks:**
  - reads of the database;
  - updates of the screen in the background;
  - watchdogs;
  - update checks;
  - animations that go on while the window is hidden or the screen is off.
- **Media:** downloads, the cache, transcoding, previews, and whether any of it repeats.
- **The screen:** redrawing in the background and while nothing moves (animation timers, "typing", clocks,
  indicators).
- **Resources:**
  - leaks;
  - what is not let go after a call: the microphone, the camera, the audio session, codecs, threads;
  - what is kept once a screen is closed.

## 2. Measurements: before and after, in the same conditions

Only a real phone gives milliampere hours, and the benches use no person's phone. So the proxies that make the
drain are measured, the same way before and after:

- **the CPU time of the process** (seconds an hour);
- **wake-ups:**
  - Android: the wakeups of `dumpsys batterystats`, the alarms fired, the time a wakelock was held;
  - macOS and the iOS simulator: `idlew` of `top`; where the host is too busy for the package to idle, interrupt
    wake-ups, context switches and the events of Qt's timers;
  - Linux: voluntary context switches; Windows: the context switches of the process;
- **the network:** packets and bytes an hour, in and out apart, UDP and TCP apart;
- **radio wake-ups** (Android: `mobile_radio_active` and `wifi` in batterystats);
- **energy**, where the tool estimates it (`top -stats power` on macOS, "Estimated power use" in batterystats).

**Two networks:**

- **A controlled one**, for a fair before and after: a local Tox network on the computer. A DHT bootstrap node of
  its own on 127.0.0.1 (`DHT_bootstrap` or `tox-bootstrapd`) and a second participant, a headless client or a demo
  contact built locally, with a fixed number of friends and groups.
- **The real one**, for a sanity check: the usual Khandaq network, a test profile behaving as the client does.

**Scenarios**, each before and after, 30 minutes at least:

1. In the background, the app not used.
2. The screen locked; on Android in Doze too (`dumpsys deviceidle force-idle`).
3. A conversation going on: a script sends N messages a minute to a person and into a group.
4. An audio call and a video call through a call harness, with no people, no microphone and no camera. After the
   end, the microphone, the camera and the threads are let go.
5. Media downloaded and played, with no sound aloud.
6. A bad network: losses and drops. The Android emulator: `adb emu network delay` and `speed`, the network turned
   off. A Mac without root: a proxy or a switch in the harness.
7. A long run: 2 to 3 hours in the background in place of a day, extrapolated. Leaks by the growth of the resident
   set and of the number of threads and descriptors.

**Fairly:** the builds before and after run interleaved (A B B A) on a quiet host. A window in which the host was
under load is invalid and is not averaged in; it is run again.

**Delivery is not worse (LAT).** After the change, the delay of a message and of a call's ring is measured with the
recipient in the background or in Doze: a push wakes it, the message comes. Before and after in one table. The run
passes when all of this holds, after against before (the thresholds of the Android pass of 01.12.2026):

1. no message lost or delivered twice, before or after;
2. the median delay of a message's receipt at most 300 ms longer;
3. the longest at most 1000 ms longer;
4. no more episodes of a friend seen offline;
5. no more packets that set up a crypto connection;
6. every call reaches the app, before and after;
7. the median delay of a call's signal at most 0.5 s longer;
8. at most 5 % more onion announce packets (0x80) sent.

## 3. Optimisation (after the audit, agreed first)

The directions expected, to be checked by measuring and not taken on trust:

- The core's loop by `tox_iteration_interval`, with no short fixed sleeps; `toxav_iterate` only during a call.
- **An economy mode** with the screen off or in the background:
  - fewer iterations;
  - TCP only to one or two relays in place of the full UDP DHT, if that really costs the radio less;
  - groups and Khandaq Community not kept in the full mode.
  - A push for a message or a call wakes the full mode for as long as the delivery takes, then back.
  - Where push is not available (no Google Play and the like), the behaviour stays as it is.
- No wakelock beyond the real work, and each one with a timeout.
- Reconnects with a growing delay and jitter, and the system's signal that a network came taken into account.
- No animations, screen timers or reads of the database while the screen is not seen.
- Media: no second download or transcoding, a cache with a limit.
- After a call everything is let go.

## 4. The rules of the benches

- No person's phone, no emulator or simulator of someone else, no installed app and no profile of a person.
- No calls to people; no microphone, no camera, no sound aloud.
- Test profiles do not write in Khandaq Community and do not join the Khandaq Demo Group.
- Test builds are debug builds and never go into a release.
- The report is a table, scenario by metric: before, after, the difference. It says what was measured on an
  emulator or a simulator and what is left for a real phone.
- A script that anyone can run on their own phone gives the same numbers (`adb shell dumpsys batterystats`; on an
  iPhone the Power Profiler of Xcode, `xctrace`: Xcode 27.3 lists no Energy Log).

**The script for an Android phone** is `tools/power/phone_power.py`: Python 3 and adb, no root, nothing installed on
the phone. Khandaq open with its profile, the phone on adb:

```bash
python3 tools/power/phone_power.py run --scenario background --minutes 30 --label before --out before.json
python3 tools/power/phone_power.py table before.json after.json
```

- The scenarios: `background`, `screen-off`, `doze`, `open`, `conversation`, `call`, `media`, and `bad-network` on an
  emulator only. The script takes each one's own steps (Home, the screen kept on or turned off, Doze forced, the
  emulator's network slowed) and undoes them at the end. A conversation, a call and media are made by the other side.
- For the window Android is told that the phone is on its battery (`dumpsys battery unplug`), as on a charger it
  counts nothing; `dumpsys battery reset` gives it the truth back at the end, after an error or Ctrl-C too. As when a
  charger is pulled out, at 90 % or more Android 13 then begins its counts since the last charge anew.
- It reads Khandaq's uid alone: `dumpsys batterystats -c` (not `--checkin`, which hands over and deletes the system's
  last saved period), `dumpsys alarm` and `/proc` of the app's process; open descriptors from a debug build only
  (`run-as`). UDP and TCP apart need root and are not counted.
- The table is that of section 2, per hour: one label, or two (before, after and the difference; each label's mean, so
  A B B A is four runs). Runs of different scenarios are not compared.
- Android 13 counts partial wakelocks on the battery with the screen off only: with the screen on they are 0. An
  emulator counts no network in batterystats (no byte of any app, 23.12.2026): there the network rows are n/a, and the
  network of a bench is counted from the host's capture of its ports.
- Each adb command wakes the phone for a moment, so the screen-off and doze scenarios take no samples between the two
  readings unless asked. A phone on USB may not sleep as it would on its battery alone.
- Its `--self-test` (design/check.sh) reads the fixtures of `tools/power/fixtures`, cut from a run of doze on an
  emulator's test profile without root. The script has run on an emulator of Android 13 only, not yet on a phone.

## 5. Done

PWR-01 is `yes` on a platform when all of this holds:

1. Its changes are on `master`.
2. They were measured before and after on that platform by section 2: every scenario run, or the reason it could
   not be named in the row and in "Not tested". macOS, Windows and Linux are one client, but each is measured, as
   their systems schedule, sleep and network differently.
3. Delivery is not worse: LAT passed (section 2).

## 6. Results

### Android: the app open and idle (inbox #87, 16.12.2026)

The question: does the open app spend more at rest since v0.2.111? The answer: no.

**The bench.**

- An emulator with Android 13 (`Khandaq_root_A`, read-only, rooted), its network closed to all but the Mac.
- On the Mac, the walk's own Tox network, each program in a sandbox that reaches localhost only:
  - a DHT node with a TCP relay, and four more DHT nodes;
  - six test contacts, toxcore peers built on the Mac, all of them online with the phone.
- A fresh test profile with no password, those six contacts and no group, LAN discovery off.
- Debug builds of v0.2.111 (`087817252`) and of master (`5a6c15a8e`), with the same native library.
- One emulator window for each build, 24 minutes, the host quiet: load under 6, no swap.

**The scenario.** The chat list open for 10 minutes, with nothing coming and nothing moving on it. Then Home for
10 minutes: the app in the background, its foreground service on, the screen on.

**What is counted.**

- The CPU time of the process and of each of its threads (`/proc`, `schedstat`).
- The wakes of the core's loop: the voluntary context switches of the thread `tox_iterate()`, a second.
- The frames drawn and the package's alarms.

Builds are compared by the wakes, which the code decides. The cost of a wake is not decided by the code alone: for
v0.2.111 on the same list it came out at 0.45, 1.09 and 1.08 ms in three windows. Two of those windows are not
valid by section 2 and are not in the table: one was cut short, the other ran on a busy host.

| Build | Phase | CPU of the app in 600 s | % of one core | Loop wakes a second | ms a wake | Frames | Host load, 1 min (start / middle / end) |
|---|---|---|---|---|---|---|---|
| v0.2.111 | the list | 12.4 s | 2.07 | 18.4 | 1.08 | 0 | 5.6 / 4.2 / 5.6 |
| master | the list | 14.0 s | 2.33 | 18.5 | 1.22 | 0 | 5.4 / 3.6 / 3.7 |
| v0.2.111 | the background | 9.8 s | 1.63 | 3.9 | 4.12 | 0 | 5.5 / 3.3 / 2.5 |
| master | the background | 9.8 s | 1.64 | 3.9 | 4.19 | 0 | 3.7 / 5.0 / 2.8 |

In every phase the loop's thread spent 96 to 99.5 % of the app's CPU. The package had no alarm.

**What it shows.**

- **No regression since v0.2.111, and no bisection.**
  - The loop wakes as often in both builds, and the background costs the same.
  - On the list master spent 12 % more CPU, in one run of each build. That is within the spread of the cost of a
    wake above.
- **The economy pace works**: 3.9 wakes a second in the background, as its 250 ms give.
- **But the CPU follows the pace only in part**: 4.7 times fewer wakes take it down only 1.4 times.
  - Each build's two phases were fitted to "a cost a wake plus work a second". A wake costs 0.27 to 0.42 ms.
  - About 15 ms of work a second (1.5 % of a core) comes whatever the pace, and that is nearly all of the
    background.
  - So a slower background pace (1000 ms in place of 250) would save about 0.1 % of a core.
  - The economy pace on the idle list would save about 0.4 to 0.6 %.
  - The fit assumes that the work a second is the same in both phases. What it is (the DHT, the onion, the pings
    of friends, the crypto, our Java code) is not known yet: next, a profile of the background (simpleperf).

**What it does not show.**

- It is an emulator on a Mac, not a phone. A battery, heat and the radio are not measured, and an emulator's CPU
  is not a phone's.
- The network is a closed one of eleven Tox programs on one host, with six contacts and no group. The real network
  (Khandaq Community, more relays, the onion over the internet) may cost more or less.
- The level depends on the bench.
  - On 15.12.2026 the same two builds spent 0.54 % (v0.2.111) and 0.83 % (master) of a core in the background, in
    one run each without a count of the wakes.
  - Those runs used the walk's peers as they were before the Mac's restart. The peers were rebuilt from their
    sources on 16.12.2026.
  - Builds are compared on one bench only.
- The screen off and Doze were not part of this pair. They were measured on 01.12.2026 (PARITY, PWR-01).
- One run of each build, not A B B A.

### Android: where the background's CPU goes (inbox #87, a profile, 16.12.2026)

The 15 ms of work a second above, taken apart by function.

**The run.**

- The same bench, master (`5a6c15a8e`), a debug build, one emulator window, the host quiet.
- simpleperf of the NDK r28 on the emulator as root: `cpu-clock` at 1000 Hz with DWARF call graphs, of the app's
  process. The chat list for 300 s, then Home for 600 s. No sample was lost.
- Under the profiler the loop's thread spent 21.2 ms a second on the list and 17.2 in the background (22.5 and 16.3
  without it), and woke 18.7 and 3.9 times a second, as without it.

**The background**, the share of the loop thread's 17.2 ms a second:

| What | Share | ms a second |
|---|---|---|
| toxcore, all of `tox_iterate` | 71 % | 12.2 |
| the onion: our own announces and the answers to them | 29.5 % | 5.1 |
| net_crypto: the request packets to friends at rest (`send_request_packet`) | 15 % | 2.6 |
| net_crypto, the rest | 3.4 % | 0.6 |
| the DHT: pings, get nodes, send nodes | 10.6 % | 1.8 |
| other packets that came in | 7 % | 1.2 |
| TCP connections and friend connections (the pings of friends) | 4.6 % | 0.8 |
| our Java: the keepalive tick (`ConnectionHealthMonitor.tickFriendKeepalives`) | 8.4 % | 1.4 |
| of it, each friend read from the database at each tick (`FriendList.toList`) | 7 % | 1.2 |
| our Java at each wake: the sleep, the groups' check, `MaintenanceSchedule`, the bootstrap check | 11 % | 1.9 |
| stacks not resolved, the garbage collector, JNI | 10 % | 1.7 |

Across these rows, and counted in them already:

- the crypto: about 26 %, 4.5 ms a second (curve25519 for the onion's announces 10 %, encryption 10.7 %, decryption
  5.8 %);
- `mlock` and `munlock` of each temporary buffer of a packet's encryption (toxcore's `crypto_malloc`, two of each
  a packet): 13 %, 2.2 ms a second;
- the kernel's sending of UDP: 28 %, 4.8 ms a second, about half of it the emulator's virtual Wi-Fi
  (`mac80211_hwsim`, virtio), which a phone does not have;
- about 14 to 15 packets a second each way, on the list as in the background.

**The list** (21.2 ms a second): toxcore 13.1 ms a second, as in the background. Our loop's own Java at each wake
5.5 ms a second, about 0.29 ms a wake. The keepalive tick 1.5 ms a second.

**What is done with it** (the coordinator's decisions, 16.12.2026):

1. The keepalive tick takes the friends and their links from toxcore, which keeps them in memory, and no longer
   reads the database. Measured before and after in the PWR-01 row.
2. The economy pace on the idle chat list, never in an open chat, after 1 and with the delay of an incoming text
   measured. It would save the Java of the wakes, about 0.4 % of a core; toxcore's work stays.
3. **A known price, kept:** toxcore locks the temporary buffers of its crypto in memory so that keys never go to swap
   (zram on Android). That costs about 2 ms a second of the background on this bench, and it stays.
4. The request packets of net_crypto at rest: done in toxcore for every client, see "toxcore: a friend at rest is
   sent a request every 3 s" below.
5. **The onion is probably the bench's.** An assumption, not measured on the real network:
   - On a bench of one DHT node the phone's own connection was nearly always none (the logs of the windows p0 to w5
     of 16.12.2026).
   - Then the onion is not announced, and toxcore announces every 3 s (`ANNOUNCE_INTERVAL_NOT_ANNOUNCED`) in place of
     every 15 s.
   - On a network where the phone is announced, this row may be up to five times smaller.

### Android: a text wakes the loop, and the economy pace on the idle chat list (inbox #87, 16.12.2026)

Point 2 above, and a wake found on the way.

**What changed.**

- A text that comes from a friend holds the full pace from the tick that reads it (`Wake.MESSAGE`). Before, the
  Message table's write held it, and that write comes on another thread, a tick later.
- The economy pace also while the chat list is the only screen of ours that is started. A chat, a call or any other
  screen of ours brings the full pace back at once and keeps it while it is open; coming back to the list holds it
  30 s.

**The run.** The same bench, debug builds, two emulator windows with the strict gate:

- le-1: master with the keepalive change, then the economy pace on the list alone installed over it.
- le-2: master in the background, then both changes.
- Each phase: 8 texts from the six contacts in turn, 40 s apart on the list and in the background (more than the
  30 s a text holds), 15 s apart in an open chat with one of them. In le-2's background 4.
- A text's delay: from the contact's send (the Mac's clock) to the app reading it (logcat, the emulator's clock less
  its offset, measured over adb to about 15 ms). The receipt: from the send to the receipt at the contact, on the
  Mac's clock alone.

| Where | Build | Text read: median | mean | at most | Receipt: median | least | most |
|---|---|---|---|---|---|---|---|
| the list | master | 31 ms | 28 | 54 | 112 ms | 101 | 176 |
| the list | the list's pace (le-1) | 106 | 107 | 213 | 345 | 67 | 1067 |
| the list | both (le-2) | 164 | 146 | 230 | 527 | 165 | 1041 |
| a chat | master | 26 | 23 | 34 | 116 | 110 | 1070 |
| a chat | the list's pace (le-1) | 17 | 14 | 26 | 114 | 110 | 963 |
| a chat | both (le-2) | 10 | 12 | 38 | 57 | 50 | 1068 |
| the background | master (le-2) | 133 | 134 | 224 | 557 | 331 | 806 |
| the background | both (le-2) | 20 | 19 | 25 | 335 | 53 | 816 |

**What it shows.**

- On the idle list a text is read about 0.1 s later, at most 0.23 s. An open chat is as before: the loop wakes 18.6
  times a second there.
- `Wake.MESSAGE` halves the receipt at the full pace: 57 ms in place of 116 in a chat.
- **A known price:** at the economy pace the sender's receipt comes after about 0.5 s, up to 1 s, on the idle list
  as in the background since task 10. toxcore decides it, not our sleep:
  - the receiver acknowledges with a request packet (`net_crypto.c`, `send_crypto_packets`);
  - it sends one at once only when it counts more than 4 packets a second (`CRYPTO_PACKET_MIN_RATE`), counted over
    the time between two iterations;
  - at the economy pace that time is 250 ms or more, and one packet in 250 ms is 4.0, which is not more than 4;
  - so the receipt waits for the request that goes once a second (`CRYPTO_SEND_PACKET_INTERVAL`).
- Receipts of about 1 s come at the full pace too, now and then, before and after (one in nearly every chat phase):
  the same timer, not the economy pace.

**What it does not show.**

- The emulator and the closed network above; 8 texts a phase (4 in le-2's background).
- The saving of the idle list itself: each text held the full pace 30 s of every 40.
- In le-2's background with both changes, after the list and the chat, the four texts were read at once, as at the
  full pace, though the loop slept at the economy pace between them. Not explained in that window.

**Then a sleep of 200 ms** (the coordinator's decision, 16.12.2026), in the background and on the list:

- One packet in about 205 ms (the sleep and the iteration) counts as 4.9 a second, more than 4, so toxcore sends its
  request at once. With `Wake.MESSAGE` the next iteration comes at once too, so the receipt goes as soon as the text
  is read.
- It costs a fifth more wakes at rest: 5 a second in place of 4, about 0.4 ms of CPU a second by the fit above.
- It leans on a threshold inside toxcore. If a sleep runs long under load, the receipt is as late as at 250 ms, not
  later. `IteratePacerTest` keeps the sleep below 250 ms and its message names the reason.
- A request to the onion takes at most 1.6 s of sleeps on a path of phones in economy mode (was 2 s), under its 4 s.

**The run (le-3).** One emulator window with the strict gate, the same bench, 8 texts a phase, 36 s apart on the list
and in the background (more than the 30 s a text holds), 15 s apart in a chat:

- both commits with a temporary log of what holds the full pace (not committed): the list, a chat, the chat left
  (Back, Home, 90 s of that log), then the app started afresh and in the background;
- master (with `Wake.MESSAGE`, 250 ms) installed over it, started afresh, in the background.

| Where | Build | Text read: median | mean | at most | Receipt: median | least | most |
|---|---|---|---|---|---|---|---|
| the list | 200 ms | 114 ms | 109 | 194 | 164 ms | 55 | 236 |
| a chat | 200 ms | 22 | 21 | 42 | 56 | 53 | 999 |
| the background | 200 ms | 78 | 93 | 195 | 114 | 58 | 230 |
| the background | master, 250 ms | 87 | 87 | 206 | 496 | 55 | 739 |

**What it shows.**

- At the economy pace the receipt now goes about 50 ms after the text is read, as at the full pace: on the idle list
  164 ms in place of 345 and 527 (le-1, le-2), in the background 114 in place of master's 496 in the same window.
  None of the 16 texts at 200 ms had a receipt over 240 ms; at 250 ms 15 of 32 in these runs went over 500.
- A text is read as before, at most 0.2 s later.
- In a chat as before; one receipt of 1 s, the timer above.
- The log of the pacer (the open point of le-2 above): after the chat the list held the full pace its 30 s, into the
  background after Home, then the economy pace for the rest of the 90 s, nothing held. In the background each text
  held the full pace 30 s (`Wake.MESSAGE` and the Message table's write), then the economy pace, all 8 times.
  Nothing held the full pace longer than its 30 s.
- So le-2's background was not held either: it woke the loop 14.8 times a second, what 30 s at the full pace and
  10 s at the economy pace in each 40 s give. Its four quick reads stay unexplained (4 texts); started afresh in
  le-3, the background read the texts after 3 to 195 ms, as the economy pace does.

**What it does not show.**

- The cost of a fifth more wakes: a text each 36 s held the full pace 30 s of every 36, and the wakes of each phase
  (16.3 and 16.1 a second) are mostly that hold. One wake a second more at rest is the estimate above, not measured.
- A phone, a real network, a loaded CPU whose sleeps run long.

### Android: the start by itself after an update and a restart (SYS-03, 22.12.2026)

What commit 8 of [DESIGN-start-without-screen.md](DESIGN-start-without-screen.md) adds to the background:

- After an update, and after a restart once the phone is unlocked, the service and Tox start with no screen while
  Start after a restart is on, as it is by default. They then run as they run behind an open Khandaq: the same
  foreground service, the same loop and pace in the background.
- A partial wake lock, `khandaq:start_by_itself` (`StartWakeLock`), while the start opens the profile and gets online:
  from the command to the service until Tox is online or brings none, 3 minutes at most by its own timeout, as
  section 3 asks of every wake lock. The 3 minutes are a guess until the open of a large profile is measured.
- While Khandaq is off nothing new runs: no alarm and no job. The receiver of the two broadcasts asks the gate, asks
  for the service or posts the notice, and ends.

### iOS: the pace of the loop (PWR-01, 16.12.2026)

**What the code does** (read on 16.12.2026, before any change of this section):

- `tox_iterate` runs on a timer of the tox queue (`OCTTox.m`, `start`). In front its gap is toxcore's own
  (`tox_iteration_interval`, 50 ms at rest): about 20 runs a second on any screen, the idle chat list too.
- In the background with no call and no file it is 200 ms (`kOCTToxIdleIterationIntervalMs`, `IdleIterationPolicy`)
  until the core reports any event, then toxcore's own until the next wake sets the pace again.
- The background is short. The app keeps a background task 25 s after it leaves the screen; then iOS suspends it and
  the loop stops. A push wakes it for up to 25 s, ending 3 s after the sender's message is in. Longer Background
  Mode, a row of the debug builds, off by default and off in any release, pushes our own device up to 9 times 21 s
  apart, about 3 minutes. A background fetch, at most every 47 minutes, gives 5 s.
- So the system keeps the background cheap, and the app open and idle on the chat list runs the loop at the full
  pace, as Android did before inbox #87.

**The receipt at the idle pace.**

- toxcore acknowledges a packet at once only when it counts more than 4 packets a second (`CRYPTO_PACKET_MIN_RATE`)
  over the time between two runs. It checks that rate before it counts the new packet, so the request goes at the run
  after the one that read the text. On iOS an event of the core sets toxcore's pace in the run that read it, so that
  next run comes about 50 ms later.
- The idle gap is 200 ms, and the timer may fire up to a fifth of it late (`OCTToxTimerLeewayNs`): 240 ms at most,
  10 ms under the 250 ms at which the receipt waits for the request that goes once a second. The test that kept the
  gap at 250 ms or less keeps it below 250 now and names both reasons, this and the onion.
- The tox queue also runs the app's synchronous blocks (`performSyncBlockOnToxQueue`), and a run that waits for one
  comes later than its leeway. In the run below no gap went over 245 ms in either build, so the leeway has no cap.

**Step 2: an event holds toxcore's pace 30 s** (the coordinator's decision, 16.12.2026).

- Before, the first event of the core (any callback but the log) held toxcore's pace until the app set the pace again
  at the next wake, and setting it forgot the event. Now each event holds it 30 s (`kOCTToxEventHoldMs`, as Android's
  `HOLD_MS`) on a clock that counts the device's sleep, and the idle pace comes back once the last event is older;
  setting the pace keeps the hold.
- In the background this changes little: a wake lasts 25 s at most. What gains is Longer Background Mode of the debug
  builds, about 3 minutes of wakes, and the calm chat list of step 3, where no wake ends the hold.
- Leaving the idle pace sets the timer again at once (`setTheTimerAgainNow`, as Android's `IterateSleeper.wake`): a
  call that begins or a screen that opens waits toxcore's gap, not what is left of the idle one.

**Step 3: the idle pace on the calm chat list** (inbox #87, 16.12.2026).

- The list is calm when `ChatListController` (the Air screen of a phone) shows, nothing is presented over it (a
  sheet, an alert, a call: from the list, one of its parents or the window's root), no chat's screen is shown and the
  app is not in the background. Then the pace is idle, with no call and no file, as in the background. The PIN lock
  has a window of its own, and the list under it may go idle. An iPad shows the same list: step 3b.
- Any other screen, tab, sheet, alert or call is toxcore's pace at once; a call that starts or ends sets the pace again
  at once. The list becoming calm again, from any of them, from the background or on another manager (a new profile,
  a restart of the core), holds toxcore's pace 30 s first, as on Android.
- UIKit does not tell the screen under a sheet or an alert that one came or went, so the list looks once a second
  while it shows (a timer of the main run loop, stopped in the background). It sets the pace again only when the calm
  changed, and every 30 s while calm, as a call or a file that ends does not say so.
- On the calm list the loop wakes 5 times a second in place of 20, and the list looks once a second: the run below,
  with the receipt by LAT (section 2) and the gaps over 245 ms.

**Step 3b: the iPad's list** (the coordinator's decision, 16.12.2026; corrected 27.12.2026).

- An iPad takes the phone's layout since task 23 (06.12.2026, `InterfaceIdiom`; PARITY.md APP-11), so its list is
  `ChatListController`, calm as in step 3. Step 3b gave the same calm to `PrimaryIpadController`, the list of the old
  split view of the iPad, which nothing shows on any device: calm also only while no chat is open in the column beside
  it (a person's or a group's screen anywhere in that column's navigation, so a dossier pushed over a chat leaves it
  open; Friends, Settings or the profile beside the list leave it calm), with the same look once a second and the
  same 30 s before the idle pace. That code runs in its tests only and goes with the split (PARITY-settings.md, G-32).

**The run** (inbox #87, 16.12.2026). Two simulator windows, one for each build, the change first:

- An iPhone 17 Pro simulator with iOS 26.5 on the Mac.
- The walk's own Tox network on the Mac, each program in a sandbox that reaches localhost only: a DHT node with a TCP
  relay, four more DHT nodes and one test contact, a toxcore peer built on the Mac.
- A fresh test profile with no password, that contact (added by her Tox ID) and no group; LAN discovery and IPv6 off.
- Debug builds of master before steps 1 to 3b (`888f6eb0f`) and of the change (`bf796f51e`, merged as `939bd12e6`),
  with the same local patch, not committed: the DHT nodes from the environment, a UI test that walks the screens,
  and a temporary log of the loop's runs and of its gaps over 245 ms with the block of the queue that held each.
- The walk, the same in both: the list quiet 90 s, then 4 texts 40 s apart on it (more than the 30 s a text holds);
  a chat quiet 45 s, then 3 texts 15 s apart; the Create sheet over the list 45 s; the list again 45 s, 40 s after
  the sheet; Home, and the background 45 s.
- Counted: the loop's runs a second and its gaps (that log, each 10 s), the CPU time of the app (`ps`), `idlew` of
  `top`, and the receipt: from the contact's send to the receipt at the contact, on the Mac's clock alone.

| Phase | Build | Loop runs a second | Gaps over 245 ms | Longest gap | CPU of the app, s a minute | `idlew` a second |
|---|---|---|---|---|---|---|
| the list, quiet | master | 20.0 | 0 | 62 ms | 1.00 | 1.6 |
| the list, quiet | the change | 5.0 | 0 | 236 ms | 0.93 | 1.4 |
| the list, 4 texts | master | 20.0 | 0 | 72 ms | 1.10 | 1.6 |
| the list, 4 texts | the change | 15.6 | 0 | 233 ms | 1.28 | 1.7 |
| a chat, quiet | master | 20.0 | 0 | 60 ms | 1.34 | 1.8 |
| a chat, quiet | the change | 20.0 | 0 | 60 ms | 1.45 | 2.0 |
| a chat, 3 texts | master | 20.0 | 0 | 60 ms | 1.38 | 1.9 |
| a chat, 3 texts | the change | 20.0 | 0 | 81 ms | 1.51 | 2.1 |
| the sheet over the list | master | 20.0 | 0 | 61 ms | 1.28 | 1.9 |
| the sheet over the list | the change | 20.0 | 0 | 62 ms | 1.32 | 1.8 |
| the list again | master | 20.0 | 0 | 59 ms | 1.15 | 1.6 |
| the list again | the change | 5.0 | 0 | 232 ms | 1.18 | 1.6 |
| the background | master | 5.0 | 0 | 234 ms | 1.04 | 1.3 |
| the background | the change | 5.0 | 0 | 232 ms | 1.11 | 1.4 |

| Where | Build | Receipt: median | least | most | Lost |
|---|---|---|---|---|---|
| the list | master | 115.5 ms | 109 | 117 | 0 of 4 |
| the list | the change | 219 | 157 | 277 | 0 of 4 |
| a chat | master | 113 | 50 | 120 | 0 of 3 |
| a chat | the change | 114 | 113 | 114 | 0 of 3 |

**What it shows.**

- On the calm list the loop runs 5 times a second in place of 20, quiet and again after a chat and a sheet. On master
  it ran 20 times a second on the list with nothing coming. A chat, the sheet over the list and the background run
  as before.
- With 4 texts the list ran 15.6 times a second: each text held toxcore's pace 30 s of every 40, as step 2 gives
  (100 s at 20 and 41 s at 5).
- No gap over 245 ms in any phase of either build, the longest 236 ms: the app's blocks on the tox queue did not hold
  a run past its leeway.
- LAT passes (section 2, points 1 to 3). On the calm list the receipt comes about 0.1 s later (the median 104 ms
  later, the most 160 ms), none lost and none of about 1 s: the idle gap under 250 ms keeps toxcore's request at once.
  In a chat as before.
- The CPU does not tell the builds apart here. In a chat and in the background both run the same pace, and the
  change still spent 3 to 9 % more there: that is the spread between two windows. `idlew` stayed at 1.3 to 2.1 a
  second in every phase of both builds; on the simulator it does not follow the loop's timer. The list's look once a
  second is inside those numbers and was not measured apart.

**What it does not show.**

- A phone: no battery, heat or radio, and a simulator's CPU and wakes are the Mac's. On a phone the change saves 15
  wakes of the loop a second on the calm list; their price in energy is not measured.
- One window of each build, not A B B A. The host's load was not recorded; the gate passed it by memory, swap and
  the disk.
- One contact and no group: a UI test joins no group. A profile's main space joins Khandaq Community by itself, and
  on iOS every callback of a group (a message, a peer who joins, leaves or renames, a custom packet) holds toxcore's
  pace 30 s. How much of the time a real list stays at 20 runs a second for that is not known. Android holds it only
  for a message of a private group, one addressed to us or a reply to ours (`IteratePacer.groupMessageHolds`); so
  does iOS since step 4, below.
- The background: the simulator did not suspend the app after 25 s as a phone does, so its row compares the pace only.
- The delay of reading a text in the app, LAT points 4 to 8, and an iPad.

**Step 4: a group's text holds toxcore's pace only when it is for us** (the coordinator's decision, 16.12.2026).

- Before, every callback of a group held toxcore's pace 30 s, as any event of the core does: a text, a peer who joins,
  leaves or renames, a topic, a custom packet. A profile's main space joins Khandaq Community by itself, so each of its
  events brought the calm list back to 20 runs a second for 30 s.
- Now no callback of a group holds it (`OCTTox.m`). A member's text holds it by Android's rule
  (`IteratePacer.groupMessageHolds`), case for case: a text of a private group, one addressed to us (a mention of us,
  or a private text to us in the group) or a reply to ours (the head of its quote has the tail of our key in the
  group). A blank text holds nothing, as on Android.
- The rule is the app's (`GroupMessagePace`). The groups' manager asks it for each text after the text's drops (a
  group being left, our own echo, a blocked member, a notice of a large file hidden or held), with our key, our name
  and the group's privacy from toxcore (`groupMessageHoldsPace`), and holds the pace when it says so. A group whose
  privacy toxcore cannot say counts as private, as on Android. A mention is the one a notification reads
  (docs/DESIGN-group-mentions-hidden.md section 1): our key in the block with a handle of ours, or a whole `@` token of
  the text's own words that is one; by our name in the block while toxcore cannot say our key.
- Any other text of a public group comes at the idle pace on the calm list, read up to about 0.24 s later, and
  notifies as before: the notifications are not touched. On any other screen the pace is toxcore's anyway.

**Step 4b: the data of a group's file holds toxcore's pace** (16.12.2026).

- The packets of a group's file are custom packets of the group, and they held the pace through their callback until
  step 4. A file that loads counts as a transfer only when the calm list looks again, every 30 s, so a file that
  began while the list was calm would have loaded at the idle pace until then.
- Now each packet of a file (`fileDataCameBlock`: a SINGLE or a BEGIN the rule of the downloads took, a CHUNK or a
  REQUEST) holds toxcore's pace 30 s, as the data of a group's file that comes holds the full mode on Android
  (`NgcGroupFileTransfer`). So does each packet of a file of ours that goes, so a file sent from a chat keeps its pace
  on the calm list.
- Only those four, since 21.12.2026. Until then any packet of version 1 that reached the file transfer held it too: the
  history to us alone (`01 01` to `01 04`), which holds nothing on Android either, and every id the app does not know.
  `01 72` ([DESIGN-online-badge.md](DESIGN-online-badge.md), section 12), which a member who changed that setting sends
  at every join, would have held it 30 s each time.
- Android, since 16.12.2026 too: a packet of a group's file that goes holds the full mode 30 s as a friend's file
  data does (`IteratePacer`, `sinceGroupFileSentMs`); until then only a friend's file that went held it. It brings no
  burst of 5 ms: those packets go from the transfer's own thread at its own pace (`NgcUploadPace`).

**Step 4: the run** (inbox #87, 16.12.2026). One simulator window for both builds, one after the other, on the stand
of the run above with the same local patch:

- Master with steps 1 to 3b (`88ae3bf8c`) and the change (`1e5e941f5`, merged as `bdd3f77fe`).
- The contact makes a public group of her own on the walk's nodes and invites the fresh profile; the UI test takes
  the invitation from its card. Khandaq Community stays out: the UI test's launch never joins it, and the list showed
  that one group alone in both builds.
- On the calm list, the same in both: quiet 30 s; 5 plain texts of hers 10 s apart; quiet 35 s; 2 mentions of us
  30 s apart; 2 changes of her name in the group 12 s apart.

| Phase | Build | Loop runs a second | Gaps over 245 ms | CPU of the app, s a minute |
|---|---|---|---|---|
| the list with the group, quiet | master | 5.0 | 0 | 0.71 |
| the list with the group, quiet | the change | 5.0 | 1 (253 ms) | 0.73 |
| 5 plain texts | master | 17.4 | 0 | 1.13 |
| 5 plain texts | the change | 5.0 | 0 | 1.00 |
| 35 s after them | master | 15.9 | 0 | 1.00 |
| 35 s after them | the change | 5.0 | 0 | 0.82 |
| 2 mentions of us | master | 16.4 | 0 | 1.05 |
| 2 mentions of us | the change | 16.7 | 0 | 1.04 |
| 2 changes of her name | master | 20.0 | 0 | 1.36 |
| 2 changes of her name | the change | 18.2 | 0 | 1.05 |

**What it shows.**

- A plain text of a public group no longer brings the calm list back to toxcore's pace: 5 runs a second through the
  texts and after them, where master ran 17.4 and 15.9 (30 s from each text, 20 runs a second).
- A mention of us holds it in both builds (16.4 and 16.7), as Android's rule says.
- The names began inside the 30 s of the second mention in both builds. In the 10 s after those 30 s master ran 20
  times a second from the names, the change 5.
- All 7 texts came in both builds, and the group's row read "mentions of you: 2" in both: the notifications and
  the counts are as before.
- One gap over 245 ms in the change, 253 ms on the quiet list before any text: the run before it took 2 ms and no
  block of the queue held it, so it looks like the simulator's scheduling (an assumption; step 4 does not touch the
  timer). None in master, none in the change's other 270 s.

**What it does not show.**

- A phone, and Khandaq Community's real traffic: how much of a real day the calm list now spends at 5 runs a second.
- A private group and a reply to ours: their rule is the tests'. The data of a group's file (step 4b): tests only.
- One window, each build once, one after the other; the CPU does not tell the builds apart beyond the window's
  spread (section 6, the run above).

**Step 5: a file of ours that waits under rule 7, and its caption** (GRP-28, 29.12.2026).

- A push wake, once the sender's message is in, holds while a call or a file goes either way or something of ours
  waits to go to a contact or a group online (`PushWakeRule`); the background and the calm list keep toxcore's pace
  while a file goes (`IdleIterationPolicy`). A file of ours loading in a group counted as going, and a row of ours
  queued in a group online as waiting to go.
- In a private group, a file of ours that rule 7 decides for waits in the group's queue while no member it goes to
  is online, and its caption waits for the file's offer (DESIGN-ngc-signed-history-sync.md section 12, rule 7).
  Nothing of either can go then, yet both held each push wake to its 25 s, and the file held toxcore's pace.
- Now the groups' manager keeps in memory what the check of a group's queue found waiting so: the file, at its send
  and at each flush, and each row of a caption that a flush kept for its file's offer
  (`groupMessageWaitsUnderRule7:`). The look of a wake every half second and the pace pass those rows by, read from
  that memory alone, with no query of the database and no wait on the tox queue.
- A member who joins the group makes such a file count again until the next flush of the group's queue, which comes
  3 s after the join: with a member it goes to online the file goes, else it waits so again. A caption counts again
  from its file's offer, as the queue that sent the offer tells it, before the flush the offer brings; a member's
  join leaves it as it is.
- After a start of the app such rows count as before until a flush of their group finds them waiting so.
- The pace is set at its own moments, so the loop may run at the idle pace until the first packet of a file that
  goes after such a wait; that packet holds toxcore's pace 30 s, as each packet of a file of ours does (step 4b).
- Every other wait counts as before: a group not ready to send, and a caption held for its album until its file's
  offer.
- Unit tests on the simulator only (GroupFileLiveSignatureTests); not measured on this stand or on a phone.

### toxcore: a text acknowledged in the pass that takes it (PWR-01, prompt ack, every client, 16.12.2026)

The receipts of about 1 s at the full pace above.

**Why.** The receiver acknowledges with a request packet (`net_crypto.c`, `send_crypto_packets`):

- below 4 packets a second (`CRYPTO_PACKET_MIN_RATE`) only with the request of every second
  (`CRYPTO_SEND_PACKET_INTERVAL`);
- a lone text raises the rate only for the next pass, as the rate is counted after its test, and that pass sends a
  request only when the last one went more than about 250 ms before, at a pass of 50 ms;
- so a text that came within that time after a request waited for the next one, up to 1 s. At a pass of 200 ms one
  packet counts 5 a second, and the next pass sent the request, as above.

**What changed.** A request goes in the pass that takes a lossless packet that moved the start of the receive buffer,
while the pace is slow; at most one a pass. Nothing changes on the wire. The same text in the desktop's toxcore (and
both amalgamations), iOS's (`net_crypto.m`) and Android's (`patches/apply_khandaq_net_crypto_ack.py`);
`scripts/check-net-crypto-rest.py` holds them together, `auto_tests/khandaq_net_crypto_rest_test.c` runs it.

**Who sees it**, by the code:

- Android and iOS show a text to a friend with msgV3 delivered when the msgV3 ack comes (`MainActivity.java` and
  `OCTSubmanagerChatsImpl.m` ignore toxcore's receipt for such a friend). The receiver sends that ack as soon as it
  reads the text, and like every data packet it carries toxcore's acknowledgement: their tick did not wait for the
  timer.
- The desktop shows its own texts delivered by toxcore's receipt (`Core::onReadReceiptCallback`) and does not read the
  msgV3 ack. A phone answers its text with that ack as soon as it reads it, which acknowledges it too.
- So the timer held a receipt only where the receiver answers nothing: a client without msgV3, a text without an id,
  and the other lossless packets (typing, a file's control, a name). It also held the acknowledgement of the msgV3 ack
  itself, so the receiver kept that ack in its send array up to 1 s.

**The run (bench a), the Mac, 16.12.2026).** toxcore of the desktop's tree built as before and with the change, a pair
of processes on loopback for each line through a hub of four DHT nodes (LAN discovery off). The receiver answers
nothing, so a text is acknowledged by a request alone; 200 texts 3 s apart; the receipt from the send to toxcore's
receipt at the sender.

| Pass | Build | Receipt: median | 95 % | at most | over 0.5 s |
|---|---|---|---|---|---|
| 50 ms | before | 58 ms | 985 | 1062 | 18 of 200 |
| 50 ms | the prompt ack | 57 | 67 | 115 | 0 |
| 200 ms | before | 208 | 214 | 415 | 0 |
| 200 ms | the prompt ack | 207 | 213 | 417 | 0 |

**What it shows.** At the full pace the tail of about 1 s is gone; at the economy pace (200 ms) nothing changes, as
said above. On iOS the receipt no longer needs the idle gap under 250 ms ("iOS: the pace of the loop" above); the
onion's reason for that limit stays. **A known price:** at rest at a pass of 200 ms the prompt ack and the request
the rate sends at the next pass both go for each ping of a friend: 73.2 small datagrams a minute to a friend in place
of 66.7 (10 minutes).

**Under loss.** The receiver answers each text at once, as the msgV3 ack does; 30 % of the crypto datagrams lost each
way. On the bench, 4 runs of 300 texts, 1200 a build: the receipt over 1 s for 33.5 % of texts before (86 to 112 a
run), 35.6 % with the prompt ack (103 to 113); the answer over 1 s for 53.9 % and 51.3 %. Two toxes on fake clocks in
one process, 3 runs of 1000 texts at a pass of 200 ms: the receipt after 6.4 passes on average before, 5.8 with the
prompt ack; the answer after 8.1 and 7.8. No change of the link in any run. So no worse under loss, as far as these
runs tell.

**What it does not show.** A phone, a real network; a file's pace (above 4 packets a second nothing changes).

### toxcore: a friend at rest is sent a request every 3 s (PWR-01, quiet connection, every client, 16.12.2026)

Point 4 of "What is done with it" above, after the prompt ack.

**What changed.** The request of every second (`CRYPTO_SEND_PACKET_INTERVAL`) waits while it has nothing to say:

- the connection is established, nothing is missing on our side and nothing of ours waits for an acknowledgement;
- the acknowledgement went in two requests (`KHANDAQ_ACK_SENDS`), so one of them lost keeps the peer waiting no longer
  than before;
- no lossy packet (a call) went either way within a second: in a call the request goes every second at once;
- no sign of loss within 60 s (`KHANDAQ_QUIET_AFTER_LOSS`): a gap in what we got, nothing from the peer for 4 s, a
  packet of ours the peer asks for again;
- the peer had a packet of ours within 3 s (`KHANDAQ_QUIET_SEND_INTERVAL`): a peer, an old one too, takes our direct
  UDP for gone after 8 s without one (`UDP_DIRECT_TIMEOUT`).

The 60 s after a sign of loss goes beyond the plan agreed (the acknowledgement sent twice, at most 3 s): on a path that
loses 30 %, two quiet requests lost in a row would leave the peer 9 s without a packet of ours. Nothing changes on the
wire. The same text in every copy, as the prompt ack (`patches/apply_khandaq_net_crypto_quiet.py` on Android, after
it).

**The run (bench a), the Mac, 16.12.2026).** As above; each process also counts the crypto data datagrams it sends,
those lost on the way too (what a radio sends), loses the share given of them, and logs every change of the friend's
link. Each pair: the rest (counted after its first 120 s), a call of 60 s (a lossy packet of 100 bytes each pass, both
ways), 70 s, then texts 3 s apart that the other side answers at once, as the msgV3 ack does. A pass of 200 ms unless
said; old is the toxcore before these two changes, new has both.

| Pair | Path, loss | Rest | Small datagrams a minute, each side | Longest silence | Link changes |
|---|---|---|---|---|---|
| old and old | UDP | 30 min | 66.7, 66.7 | 1.2 s | 0 |
| new and new | UDP | 30 min | 33.4, 33.4 | 3.2 s | 0 |
| new and old | UDP | 30 min | 33.4 (new), 66.7 (old) | 3.1 s | 0 |
| old and new | UDP | 30 min | 66.7 (old), 33.4 (new) | 3.2 s | 0 |
| the prompt ack alone | UDP | 10 min | 73.2, 73.2 | 1.1 s | 0 |
| old, a pass of 50 ms | UDP | 10 min | 66.5, 66.5 | 1.2 s | 0 |
| new, a pass of 50 ms | UDP | 10 min | 33.2, 33.4 | 3.1 s | 0 |
| old | UDP, 10 % lost | 10 min | 67.0, 67.2 | 1.1 s | 0 |
| new | UDP, 10 % lost | 10 min | 61.4, 67.8 | 3.1 s | 0 |
| old | UDP, 30 % lost | 10 min | 70.5, 70.8 | 1.1 s | 0 |
| new | UDP, 30 % lost | 10 min | 76.8, 76.4 | 1.2 s | 0 |
| old | a TCP relay only | 10 min | 4374, 4373 sends to the relay | | 0 |
| new | a TCP relay only | 10 min | 4041, 4037 sends to the relay | | 0 |

Texts under loss, the other side answering at once (300 texts a run):

| Path, loss | Build | Runs | Receipt over 1 s | Answer over 1 s | Link changes |
|---|---|---|---|---|---|
| UDP, 10 % | old | 1 | 23 of 300 | 37 of 300 | 0 |
| UDP, 10 % | new | 1 | 25 of 300 | 35 of 300 | 0 |
| UDP, 30 % | old | 4 | 33.5 % (86 to 112 a run) | 53.9 % | 0 |
| UDP, 30 % | the prompt ack alone | 4 | 35.6 % (103 to 113) | 51.3 % | 0 |
| UDP, 30 % | new | 4 | 38.6 % (99 to 132) | 53.2 % | 0 |

On fake clocks (two toxes in one process, 1000 texts a run, a pass of 200 ms), the receipt and the answer after so
many passes on average:

| Loss | Old | The prompt ack alone | New |
|---|---|---|---|
| 10 % (2 runs) | 3.24, 3.74 | 3.07, 3.75 | 3.00, 3.67 |
| 30 % (3 runs) | 6.38, 8.11 | 5.77, 7.77 | 5.92, 8.02 |

**What it shows.**

- At rest a new client sends a friend half the small datagrams it sent: 33 a minute in place of 67, at 200 ms as at
  50 ms. A new client beside an old one saves on its side, and the old one sends as before.
- Old and new together, either way: 30 minutes at rest without a change of the link; the longest silence 3.2 s, under
  the peer's 8 s.
- Through a TCP relay alone: no change of the link. Of the sends to the relay the quiet connection saves about 330 in
  10 minutes of 4370; the onion and the relay's pings, which go through it too, are most of them.
- In a call each side sends its request every second (at most 1.06 s apart), the first at most 1.02 s after the call
  starts.
- Under loss the quiet connection stands aside: at 10 % one side kept part of the saving, at 30 % none, and the
  requests the prompt ack sends for the resends cost 9 % more than before. No change of the link in any of them.
- Texts under loss: the answer, what a phone's tick waits for, as before. The receipt over 1 s at 30 % for 38.6 % of
  texts in place of 33.5 % on the bench, sooner than before on fake clocks. Under loss new runs as the prompt ack
  alone, as long as a sign of loss came within 60 s, and at 30 % one comes every few seconds; so the gap between
  those two rows is taken for the bench's spread (from 99 to 132 a run). An assumption, not proven by these runs.

**What it does not show.** A phone's radio and battery (the datagrams are what a radio would send, the energy is not
measured); a real network, a NAT; more than one friend (the saving is per friend); the economy pace's own wakes, which
stay.

### toxcore: a node back with a new key at the same address (PWR-01, DHT key switch, every client, 24.12.2026)

**Why.** A DHT takes a new key at each start, so a node of the LAN started again on the same port comes back from the
same address under a new key. When a packet comes from the address of an entry under a key no list holds,
`client_or_ip_port_in_list` gives that entry the new key. It let go the address the entry was found by, where its
comment says the other one, and `update_client` puts no address of the LAN in place of one that is not, an empty one
included: the entry never had its address again. `ping_add`, which found no good address of that key in the close list,
then queued a ping to it at each of its requests (a get nodes or a ping), sent at most every 2 s, for as long as they
came and the bucket of that key in the close list had a free or bad slot, as it has on a stand or a LAN of few
nodes: a node whose bucket for that key is full of good nodes queues none (`node_addable_to_close_list`).

**What changed.** The entry keeps the address it was found by, with the time of the packet, and the address of the
other family is let go, as in TokTok c-toxcore b66b8ded (PR #2938). The same text in the desktop's toxcore and both
amalgamations, in iOS's `DHT.m` and in Android's (`patches/apply_khandaq_dht_key_switch.py`);
`auto_tests/khandaq_dht_key_switch_test.c` runs it.

**Seen before the change** (two windows of an Android 13 emulator and the nodes of a stand on the Mac, toxcore without
the change, 24.12.2026). The phone came back from a reinstall with a new key at the same address, and each node then
pinged it at its requests: 29.8 to 30.2 times a minute, one every 2 s, at 67 to 71 requests a minute of the phone to
each node; 3.6 to 6.8 times at 7.8 to 11.4 requests, in a build of the phone that asks less often. Before that
reinstall and after the next one, none, at 5 to 69 requests a minute: the entry the first switch left had no address,
so the next key found no entry to take.

**With the change** (one more window of the kind, 24.12.2026). Two nodes of the stand ran the desktop's toxcore with the
change, one the same toxcore without it, both built alike from one source, and two the stand's own, without it. The
threshold was written before the run: a node counts where the phone's new key came from the port its key before came
from, for at least 60 s, at at least 20 requests a minute of the phone; a zombie at 10 pings a minute or more, none at 2
or fewer, between them not decided. At the reinstall that brought the phone back with a new key, the node without the
change and the stand's own pinged it 30.1 times a minute (172 pings in 342 s), the two with the change 1.2 and 2.1 times
(7 and 12 pings), at 67 to 72 requests a minute of the phone to each node: none for the first, not decided for the
second, 0.1 over the bound. At the next reinstall the two with the change pinged it 3.4 and 2.7 times a minute, not
decided, and the old toxcore 0.2 times, as the zombie before had left its entry with no address, which the next key did
not find. Read from the capture, not proven: each of those pings after the first came within 3 s of a packet of the
phone from another of its ports, as the emulator's NAT showed the phone to the nodes at three ports. Read from the code
and the capture, the nodes' lists themselves not seen: the entry a switch gives the new key stays in the bucket of
the key before, and `is_pk_in_close_list` looks for a key in its own bucket alone, so each time another node named
the phone in its send nodes, a node with the change asked the phone again at the port named. The phone's get nodes
came to each node from one port, but the emulator's NAT answered from the port asked; an answer from the address asked
counts, so it moved the entry there, and the next request of the phone from its own port cost a ping. The old toxcore
asked the same way after its switch, and those answers could not move an entry with no address.

**Android as the node that holds the other** (a measurement on the emulator, 24.12.2026). Two debug builds of the app
with the same app code, one with Android's native libraries without the change and one with them, ran in four positions,
two for each build, the build without the change first and last, each over the one before by an install that kept the
profile. The four nodes of the stand that run the desktop's toxcore all ran it with the change, so that none of them
kept the phone's own new key after an install as a zombie of its own; the fifth, the stand's own, ran its old toxcore.
At each position one node started again on its port with a new key as the measured minutes began (2.5 minutes, the app
in the background, about 3 minutes after that start of the phone's Tox). It was picked before from the guest's
connection tracking, as the first node whose flow from the app had kept the app's own port; the controls were the other
nodes the phone held at one address alone, three at each position. The threshold was written before the run: a position
counts if the node came back under a key it did not have, its first answer went to the port of the phone its last answer
before had gone to, it sent the phone at least 4 bursts of requests there, the phone had asked it for nodes in the
minute before, and there was a control; a zombie if the phone sent it at least 3 pings more than to the control it
pinged most and at least one for every two bursts, none if at most 2 more. Without the change the phone pinged the node
that changed its key 8 and 11 times at 6 and 9 bursts, each of the node's requests followed by a ping of the phone
within 2.5 s: a zombie at both positions. With the change it pinged it 0 and 1 times at 5 and 6 bursts: none at both. It
pinged no control at any position. The controls are the nodes held at one address alone because a node behind two
addresses (below) was pinged 48 times in the same minutes of the last two positions, with both builds. The stand's own
node, one of the controls, held the phone's new key as a zombie after the first and the third install and not after the
second, as in the windows before the change: it pinged the phone about 30 times a minute, the other way, which the
threshold does not count.

**The packets** (the capture of the Mac's loopback, from each restart to the next install or the end of the run, an
hour). The pings and their answers between the phone and the node that changed its key came to 368 and 523 without the
change and 46 and 46 with it. All their DHT packets came to 4373 and 46055 without the change and 12714 and 7991 with
it, against 1565 and 7946, 9006 and 7717 for the two controls of the same toxcore in the same minutes, on average.
Almost all of the excess was the phone's get nodes to the node that changed its key and its send nodes back: the phone
asked it 3.0 and 8.1 times as often as those controls without the change, and 1.9 times at both positions with it, for
a different reason at each. By calculation from the counts, telling the requests the node answered from those nothing
answered (the phone's keys and lists not seen): at the first position with the change the excess was the close list's
requests to the new key, about one a second, which the node answered; at the second it was a second old key of the
node in the phone's save (below), which the phone asked as often as a control and nothing answered, while the new key
was asked about as often as a control, which by the code means both keys fell in one bucket of the close list. Read
from the code, not proven: `ping_node_from_getnodes_ok` lets a node named in a send nodes be asked unless the bucket of
its key in the close list, or the list of a friend, holds the key with an address, and each list asks such a node once
a second at most. Without the change the entry of the new key has no address, so every list asks again each time
another node names it; with the change the lists of friends hold the key with its address, and the close list holds it
in the bucket of the key before, where `is_pk_in_close_list` does not look unless both keys fall in one bucket.

**The close list's part, changed since** (DHT close list, every client, 24.12.2026). `is_pk_in_close_list` looks for a
key in the whole close list now, as `ping_add` does, with the same check of the address of its family and its time: in
the desktop's toxcore and both amalgamations, in iOS's `DHT.m` and in Android's
(`patches/apply_khandaq_dht_close_list.py`). The entry stays in the bucket of the key before, as it did. On a network in
memory with Android's toxcore (`jni-c-toxcore/test/dht_key_switch_test.c`, seeds 1 to 12), with the new key in another
bucket the close list asked the node 125 to 137 times in the 1200 s after the switch, against 27 to 37 in the 1200 s
before it; with the change 29 to 40. Expected at the first position with the change, not measured: about 4000 get nodes
of the phone an hour to that node instead of 7716, as many as a control, and about 407 send nodes back instead of 4123;
the second position as it was. Measured since (the native set of task 48, below): the close list's extra send nodes from
such a node, 3699 and 3249 an hour with the set before, came to -430 and 107 with the change. Off the stand, an
estimate, not measured: a DHT takes a new key at each start (`new_dht`), and for a holder whose buckets have room the
new key falls in another bucket than the key before two times in three. Each such holder asked the node once more in
each second another node named it, once a second at most, for as long as the node ran with that key: about 300 get nodes
an hour and as many send nodes back at the pace of the test's six nodes, up to 3600 where the node was named every
second, as at the first position. On a network of thousands of nodes the lower buckets are full, and such a request
needs room in the bucket of the new key: about 0.07 holders pay it for each new key at 10000 nodes, about 0.5 at 1000.

**The stand's save** (read from the code and the counts). A phone that starts from a saved profile on a stand where
every address is on the LAN sends 8 get nodes a second, for the whole run, to the nodes its save held: toxcore asks
them in turn each second until its close list holds a node outside the LAN that answered (`dht_connect_after_load`),
which on such a stand never happens, and the nodes it loaded and does not hold in its lists go into the next save
again. That was about 90% of the requests to each control at the second to the fourth position; at the first there
were none. Among them were the old keys of the node that had changed its key at the positions before, one more at each
position, which nothing answered. On a network with a node outside the LAN it ends at once. The counts of packets above
at the second to the fourth position include these requests. Their effect on the CPU was not measured.

**The CPU** (the process, over the measured minutes). 43.1 and 42.2 s an hour without the change, 60.2 and 45.3 with it;
two runs of one build differed by 1.0 and 14.9 s an hour. The extra of the first position with the change was in the
loop's thread, at as many packets of the phone as at the second position without it (84.5 a second); in that run the
nodes asked the phone for nodes most often. The measurement does not tell the builds apart by the CPU. By calculation,
an upper bound: in these runs the loop's thread spent 0.14 to 0.23 ms for each packet of the phone, its fixed work
included. At that bound the pings the change saves cost at most about 0.1 s of CPU an hour, and the extra get nodes
without the change at most about 9 s an hour at the phone's highest rate of requests, which the measurement did not
show: the second position without the change had the lowest CPU, 42.2 s an hour. No claim is made on the CPU, the radio
or the battery. The runs were taken after the Mac had passed its checks of free memory, swapping and load ten times in a
row, about five minutes, with no other emulator running; over the runs it was idle 24 to 79% of the time.

**The stand's NAT** (the guest's connection tracking, read before each restart). The stand's rules in the guest send the
app's packets for the nodes' ports on the loopback to the host and masquerade them. The masquerade keeps the app's port
unless a flow a node started already holds that tuple; then it takes another port. One node was held that way at every
position: the app held it at two addresses, through its own flow and through the node's, and the node held the phone at
two ports. In the capture the remainder came only there, with both builds: the phone pinged that node 16 to 25 times a
minute, and the node, with the change, pinged the phone about 30 times a minute while the phone's requests came to it
from both ports about evenly; in the runs where one port carried most of them, it sent the phone 2 and 7 pings. Read
from the code, not proven: `ping_add` leaves a key unpinged only if the close list holds it at the very address the
request came from (`in_list` in `ping.c`), so a peer seen at two ports is pinged at its requests from the port its entry
does not hold, every 2 s at most, with or without the change. Read so, not proven: the remainder of the window with the
change above, where the phone came to the nodes from three ports, is the same.

**Open.** A NAT whose mapping depends on the destination either keeps from the phone a node's request to the port of
another node's mapping, or sends the answer through the mapping of the node that asked, from its own port, and
toxcore drops an answer from another address than the one asked: by the code there is no remainder behind such a
NAT, only those requests left without an answer. There is one behind a NAT that lets a node in on a mapping made for
another and answers through it, as the emulator's did; whether carrier NATs do that is not known. Done since (the close
list's part, above): `is_pk_in_close_list` looks for a key in the whole close list, as `client_or_ip_port_in_list`
and `ping_add` do, so a node does not ask a key it holds again at another port. Read so, not proven: on the
stand the remainder came where its own NAT held one peer at two ports (above); whether a NAT of a real network does that
is not known.

**What it does not show.** A phone and a real LAN, for every client; iOS, whose copy only the toxcore test runs (its DHT
has the bytes of the desktop's, which the stand's nodes ran); a difference in the CPU, which the measurement on the
emulator does not tell apart; the close list's part of the packets, changed since (above), on the stand, which the
next part measures.

### Android: the native set of task 48 against the set before, on the emulator (PWR-01, 25.12.2026)

**Why.** #2256 gave Android a new set of native libraries: the DHT close list (above), toxcore read whole, and a stop of
toxcore that waits for the calls of other threads. Section 2 asks for a measurement before and after; this is it, on an
emulator, as far as the benches go.

**The builds and the stand.** Two debug builds of one app code, the branch of #2256, the same but for the native
libraries of the emulator's ABI (arm64-v8a): those #2256 pins (after), and those of the DHT key switch (#2206) that
master pinned before it (before). An emulator of Android 13 (read-only), offline but for the nodes of a stand on the
Mac's loopback: the stand's own node, four DHT nodes of the desktop's toxcore with the DHT key switch, a test peer that
sends texts to the phone and into a group, and one that calls it (the ring alone, no media). Each window ran both
builds, the second over the first by an install that kept the profile. The stand is not the one of 23.12.2026, so no
number here is compared with one of that day. Each window began after the Mac had passed its checks of free memory,
swapping and load ten times in a row, and none was under load by the rule of section 2.

**The close list, measured.** One window of four positions, before, after, after, before, each measured for 135 s from
the third minute after the start of Tox, the app in the background, the first position too from the saved profile. As
those minutes began, two nodes the phone held at one address alone started again on their ports under new keys, each
found by trying keys against the phone's DHT key read from the capture just before: one in the same bucket of the
phone's close list as its key before, then one in another bucket. Both answer only the requests to their new keys, which
no save held, so the phone's requests of its save and its regular asking fall out of the difference: the send nodes of
the second node to the phone less those of the first, an hour. The threshold was written before the window: with the set
before 1800 or more was expected (about 3780 by the window of 24.12.2026); with the set after, 600 or less holds the
change and 1800 or more fails it. With the set before 3699 and 3249 an hour (156 and 141 send nodes against 18 and 20 in
134 s), with the set after -430 and 107 (13 against 29, 19 against 15): holds. The analysis was tried on synthetic
captures before the window, as the captures of 24.12.2026 were deleted. Read since from the same capture, over the
measured minutes: the phone's get nodes to the node in another bucket against the mean of the two controls, the
measure of the 1.9 times of 24.12.2026 (above), came to 1.93 and 3.82 with the set before and 1.00 and 1.89 with the
set after. The controls answered every request. That node answered 4213 and 3760 an hour with the set before and 347
and 533 with the set after, the node of the same bucket 480 to 773. What nothing answered was about as much at both
nodes in each position and grew with the position, not with the set: 3600 to 3900 an hour at the first two (before,
after), 6450 at the third (after) and 7900 to 8000 at the fourth (before). Read from the counts, those were the keys
the two nodes had before, in the phone's save (the stand's save, above). So the close list's part of the 1.9 times is
gone with the set after, and the rest is the stand's save, the same with both sets.

**The background and Doze, two pairs of windows.** Each pair: one window with the set before first and one with the set
after first, each scenario about 2.5 minutes (a window holds 28 minutes at most, so not 30). The second start of a
window loads the saved nodes, which on this stand costs 8 get nodes a second for the whole run (the stand's save,
above): the phone took about 48000 UDP packets an hour more at the second position than at the first, with either build.
The build is therefore read across the two windows of a pair: with a and b the first and the second position of the
window with the set before first, and c and d those of the other, the build's effect B = (b + c - a - d) / 2 is free of
the position and of the drift between the windows, D = (c + d - a - b) / 2, which is also the spread of two runs of one
build. A metric was over where B > 0 and B > |D| in both scenarios. The rule for the second pair was written after the
first pair and before the second ran.

- LAT passed in all four windows, first position against first and second against second: nothing lost or delivered
  twice (6 texts and 2 calls to each build in each window), the median receipt 52.5 to 60 ms, the longest at most 121
  ms, no friend seen offline, no packet that sets up a crypto connection, every call reached the app, the median delay
  of its signal at most 31.5 ms, the onion sends within 5 %.
- UDP packets into the phone, an hour, in the background and in Doze: B +2991 and +2535 in the first pair (D +869 and
  +1782), +1205 and +885 in the second (D -271 and -787). Over in both pairs: 3.8 and 3.2 % of the mean, then 1.5 and
  1.1 %. UDP bytes in: +865 and +797 KB in the first pair (D +9 and +313 KB), over; -37 and -21 KB in the second, not
  over.
- By the kind of packet, recorded and not in the verdict: the announce answers into the phone (0x84) +1073 and +1391 in
  the first pair, +2053 and +2090 in the second, over there; the announce requests into it (0x83) +1197 and +1119, then
  -1881 and -1721; the rest +721 and +25, then +1033 and +516.
- In the second pair alone, over as well: the CPU of the process, B +6.6 and +3.9 s an hour (D -0.7 and -1.0; in the
  first pair -3.1 and -1.2, with D down to -7.3), and the UDP out, +2963 and +3148 packets (D +1758 and +2066) and +1.09
  and +1.05 MB (D +1.02 and +1.03 MB) an hour.
- The verdict, by the rule written before the second pair: the second pair over in both scenarios in the UDP packets in:
  a release of Android with this set waits, and its cause is looked for in the code first.

**A conversation and a bad network, one pair.** One window of each order, a conversation (texts of the test peer to the
phone and into the group, 4 minutes) and a bad network (two drops of 20 s, 3 minutes), LAT read on B: passed. Nothing
lost or delivered twice (36 texts to the phone and 35 into the group for each build in each window); the median receipt
58 to 60 ms, B 0; the longest 14.5 and 14.6 s at the first position of each window, with either build, and 0.2 s at the
second, B -62 ms; no friend seen offline outside the drops; no packet that sets up a crypto connection; about 20300
onion sends an hour, B -33. Nothing over in the CPU or the network: the UDP packets in, B +2423 in the conversation (D
-2723) and -5220 in the bad network (D -8020).

**A reading tested apart from the verdict.** Written before the last four windows, a reading of the code put the extra
announce requests down to the phone's starts rather than to the set: the phone announcing to itself where 4 nodes at
most were closer to its long key than its DHT key of that start, and long-lived nodes asking it on its DHT keys of the
starts before. Its predictions failed. The announce requests into the phone that carry its own long key were 6.5 to 13.2
% of them at every position, also where 5 to 7 nodes were closer; and in the second pair the set after had more announce
answers for each onion request than the set before, 0.97 to 1.00 against 0.88 to 0.92 (B +0.086 in the background,
+0.087 in Doze), beyond the spread between the two positions of one build (0.032 and 0.024), which by the reading's own
rule refutes it. In the pair of a conversation and a bad network it was not refuted. It has no part in the verdict.

**The cause, found since** (25.12.2026, the captures of the four windows read again, and the code): the phone's onion
requests to its own DHT node and the answers to them (toxcore: a node's announces to its own DHT node, below). Both
sets sent such requests, under the DHT key of each start; the emulator's NAT decided which of them came back, not the
set, and in these windows more came back to the set after. Without those requests and their answers, B of the UDP
packets in came to +13 and -196 an hour in the first pair and -947 and -1193 in the second, and B of the announce
answers into the phone to -248 and +122, then +37 and +49. On a network and a clock in memory the toxcore of both sets
gave the same datagrams, bit for bit, in each minute (9 seeds, two starts each). By calculation the CPU over in the
second pair is not theirs: one such request cost the phone about 0.06 ms on that network, about 0.1 s an hour at 2000
of them.

**Both sets with the change, two windows** (26.12.2026). The native set of #2315 (the set of #2256 with the gc sig key
and the change of onion self) against the set before with the change of onion self added, the slices of the
emulator's ABI the only difference, one app code; the background and Doze, about 2.4 minutes each, one window in each
order, read across the two as above. In each of the 8 runs the phone announced itself to its own DHT node 0 times and
was a hop of its own paths 0 times. By the rule written before the windows, nothing over:

- UDP packets into the phone, an hour, in the background and in Doze: B -2018 and -2861 (D -936 and -584); UDP bytes
  in -267 and -503 KB (D -496 and -492 KB).
- The CPU of the process: B +2.0 and +0.6 s an hour, D -2.2 and -0.8.
- UDP out: B +690 and -692 packets an hour, +68 and -166 KB.
- LAT passed, first position against first and second against second: 6 texts and 2 calls to each build in each
  window, nothing lost or delivered twice, the median receipt 53 to 58 ms, the longest at most 123 ms, no friend seen
  offline, no packet that sets up a crypto connection, every call reached the app, the median delay of its signal at
  most 27 ms, the onion sends within 1 %.
- Seen on the stand, not in the verdict: in 6 of the 8 runs about 3000 announce requests of the phone an hour went
  unanswered, with both sets and at both starts. A node of the stand, the third of such a path, was given a test node
  at the address the emulator gives the computer, and the stand's sandbox refused that send. Counted with one answer
  back for each, the UDP in is not over either (B -661 and -1428).

A release of Android with the set no longer waits for this cause.

**Both sets with the change, a conversation and a bad network, one pair** (26.12.2026). The builds of the two windows
above, a conversation and a bad network as in the first such pair above (4 minutes of texts to the phone and into the
group; 3 minutes with two drops of 20 s), one window in each order, read across the two. Neither window was under
load by the rule of section 2, the 8 runs were whole, and in each the phone announced itself to its own DHT node 0
times and was a hop of its own paths 0 times.

- The stand: each drop turned the emulator's network off and on, and its NAT then gave the phone's flows new ports,
  so nodes of the stand had the phone at two addresses or more: 1, 6, 2 and 7 ports of the phone in the four runs of
  each window, 11 in a window (10 and 11 in that first pair). A guard written while the first window ran, once its
  stand showed this and before any number of the pair was read: where the packets with a node at its second address,
  put through the arithmetic of B, come to more than half of B, the UDP of that scenario is undecided. They did in
  both: in the bad network -15380 an hour against B +1240 of the UDP packets in and -7930 against +3410 out, in the
  conversation -1838 against -1508 in and +1425 against +293 out.
- B (D) of the UDP, an hour, for the record: packets in +1240 (-840) in the bad network and -1508 (+413) in the
  conversation, bytes in -359 (+494) and -794 KB (+327 KB), packets out +3410 (-3690) and +293 (-728), bytes out +691
  (-790) and -200 KB (-333 KB). Nothing over in both scenarios.
- The CPU of the process: B +2.5 s an hour in the bad network (D -1.5), over there alone and most of it from one run,
  the set after at the second position, during the race below: 53.7 s an hour against 48.9 to 49.9 in the other
  three. In the conversation -3.6 (D +1.2).
- LAT, first position against first, passed: 36 texts to the phone and 35 into the group for each build, nothing lost
  or delivered twice, the median receipt 60 and 57 ms, the longest 14.7 and 14.6 s, no friend seen offline, no packet
  that sets up a crypto connection, the onion sends within 1 %. Second position against second: point 1 failed. The
  set after lost two of its 35 texts into the group, both in the bad network of the window with the set before first;
  the set before none of 36. The other points passed (the median receipt 60 and 56 ms, the longest 233 and 221 ms).
- An artifact of the remaps: between the runs of the window with the set before first, outside the measured minutes,
  a node of the stand sent two requests for nodes to 127.0.0.1 and a port that was another node's address only inside
  the emulator, where its NAT had moved that node. Nothing answered.

By its rules, every one written before any of its numbers was read, the pair decides nothing for the set: the UDP
undecided in both scenarios, the CPU over in one alone, point 1 of LAT failed at the second positions. A release of
Android with the set waits for a second pair.

**The two texts, found since** (26.12.2026: the capture, the logs of the phone and of the test peer, and the code): a
race in joining a group after a start from the saved profile, in code both sets have alike. At the second position of
the window with the set before first the app started again over the install within the 58 s after which the test peer
drops a member it hears nothing from, so the peer still held the phone as a member. On the new handshake it sent the
phone its own info at once, as toxcore does since the held broadcasts of 30.11.2026 (#378); the phone took it as a
member on that, and the peer went on pinging the phone on its old schedule, every 12 s. The phone's request to join
went first by a relay with no route to the peer yet and reached the peer only with its resend, 1 to 2 s later. A ping
inside that gap made the phone ask the peer for the group's state alone (a save keeps no list of sanctions, so the
ping showed a newer one), and that request opened the 13 s in which the phone sends no other such request. The answer
to the join came within them, so the request it calls for, the one that brings the member list and ends the join, was
not sent, and nothing asked again. The phone stayed half joined: it took the peer's texts but sent no ping of its own
(its lossy packets into the group in that conversation, 345 an hour, were its acknowledgements alone, against 645 to
660 in the other three), while the peer's checks of a silent member kept the connection up for 7 minutes. Then the
first drop of the bad network moved the phone to a new port. The peer kept sending to the old one, its copies by the
relay went out of band, where the phone takes only handshakes, and the silent phone never showed it the new port. At
the timeout of a silent member both ends dropped the connection, the peer with it the two texts it had sent
meanwhile, and the phone joined again a second later, whole: a join after a timeout has no such race. The gap is 1 to
2 s against 12 s between pings, so about 1 restart in 8 that keeps the peer's connection loses the race, with either
set: in the four such restarts of these windows and of the two above, two with each set, the gap was 1.0 to 1.7 s and
a ping fell in it once. A peer of the app gives such texts back after the join, by the 130 minutes of history of a
public group; the test peer keeps no history, and a private group does not serve it. The copies of toxcore of iOS and
the desktop have the same code (read, not run).

**The next pair**, both scenarios again, one window in each order, runs on a stand that keeps the phone's ports: a
drop drops every packet between the phone and the stand in the emulator's firewall and takes the relay's forwarding
away, with the phone's network up, so the phone sees losses and not its network going away. Its rules and its
forecast are written before it runs.

**The second pair** (26.12.2026), on that stand: the builds, the scenarios and the reading of the pair above, one
window in each order. A drop put two rules first in the emulator's firewall, one that drops every UDP packet of the
phone to the ports of the stand and one that drops every UDP packet from them, and took the relay's forwarding away;
after its 20 s each rule went by a delete of its own and the forwarding came back, the phone's network up throughout.
The rules of the pair and its forecast were written before either window took its lock; two of their sentences were
corrected in wording while the first window measured its first build, before anything of the pair was read. The app
was stopped 65 s before the install of the second build, longer than the 58 s after which the test peer drops a
member it hears nothing from, so the second start joined the group anew with either build and the race above had no
part in the pair.

- Checked before any number counted: neither window under load by the rule of section 2, the 8 runs whole, and in
  each run the phone announced itself to its own DHT node 0 times and was a hop of its own paths 0 times. Before it
  measured, each window put a drop on and took it off and found the emulator's firewall as it was. Each of the 8
  drops held: from the insert of its rules to just before their delete, 20.1 to 20.2 s, the phone sent the stand no
  UDP packet; the rules dropped 1423 to 1608 packets of the phone in a drop at the first positions and 790 to 919 at
  the second, and 119 to 255 of the stand's. After each bad network run the firewall was as before and the
  forwarding back. The emulator's NAT moved no flow: the phone was at one port in each window, the same in its 4
  runs, so no node had it at a second address, and nothing the phone or a node sent was refused. In both windows
  the second start joined as a fresh join does, the phone's own join 34 and 21 ms before the peer's.
- B (D) of the UDP, an hour: packets in +1301 (-1278) in the bad network and -239 (-413) in the conversation, bytes
  in +697 KB (-727 KB) and -35 KB (-200 KB), packets out +1286 (-1386) and -127 (-314), bytes out +609 KB (-694 KB)
  and -110 KB (-177 KB). Nothing over in both scenarios; the UDP packets in over in the bad network alone, by 23 an
  hour.
- That excess, by the rule written before the windows for the UDP in over in one scenario alone: it holds nothing
  where the UDP out is over in neither scenario (it was not), every point of LAT passes (they did), and its parts put
  it on events of the stand and not on the kinds of packet the change touches. They did. The excess is in packets of
  other nodes' onion paths through the phone, which came only in the bad network runs at the second positions, so
  for them B = -D by construction and they cannot speak for a set: +1427 an hour in all, as the second hop of such
  paths +2429 requests and +2170 answers, as the third -1075 and -821, as the first -470 and -806; and in the
  announce requests of other nodes into the phone, +631 (D -759); every other kind of packet together -755. The
  phone's own announces and their answers did not change (+10 and -60 an hour), nor the group's packets into the
  phone (-20 lossless and -30 lossy). Recorded beside it, against it: the answers among those packets come to +543 of
  B, and the phone took more requests as a hop with the set after (12720 an hour, against 10954 with the set before),
  which a change of the close list could do; one pair cannot tell the two apart.
- The CPU of the process: B +3.3 s an hour in the bad network (D -0.3), over there alone, and +2.8 in the
  conversation (D +3.2). Its user part was over in both: +3.6 (D -0.5) and +3.3 (D +1.6), about 9 %, more with the
  set after at each position (+3.1 and +4.9 at the first, +4.0 and +1.7 at the second, the bad network first); its
  system part -0.6 and -0.5. No rule of the pair reads the user part apart, it was not over in the first pair (+0.5
  and -1.3), and one pair of windows gives no measure of its noise, so it is not counted as a regression. The next
  pair of PWR-01, the one of the fix of the race in Android's set, reads it and how often the phone is a hop, by
  build and by position, by rules written before its windows.
- LAT passed in both tables, first position against first and second against second: 36 texts to the phone and 35
  into the group for each build at each position, nothing lost or delivered twice, the median receipt 56 to 58.5 ms,
  the longest 12.5 and 11.5 s at the first positions and 118 and 212 ms at the second, no friend seen offline, no
  packet that sets up a crypto connection, the onion sends 2622 to 2627 in 8 minutes.

By its rules, every one written before either window ran, a release of Android with the set no longer waits for
PWR-01: the UDP out over in neither scenario and every point of LAT passed at both positions, while the UDP packets
in and the CPU of the process were over in one scenario alone each, which holds nothing by itself. Named beside the
verdict: the UDP packets in over in the bad network alone (its parts above), the CPU of the process over in the bad
network alone, within the 4 s an hour of its forecast, and its user part over in both scenarios.

**What it does not show.** A phone, the real network, the radio and the battery; iOS and the desktop with the set; media
and the long run of section 2; runs of 30 minutes.

### Android: the native set of NET-09 and GRP-34 against the set before, on the emulator (PWR-01, 27.12.2026)

**Two windows.** The native set of #2372 (the set of #2315 with the clock that counts the sleep, the drop of quiet
links and gc join sync) against the set of #2315: two debug builds of one app code that differ only in the four
slices of libjni-c-toxcore.so (the other 2162 entries of the two packages are the same); the stand of the section
above, the background and Doze, about 2.4 minutes each, one window in each order, read across the two as there. The
rule was written before the windows, with its forecast: nothing over. Both windows counted, the 8 runs were whole,
and the emulator's Wi-Fi stayed up without a cycle and without a change of its network in either window. In each
start of Tox the set after logged once that toxcore's clock counts the sleep, and the set before did not. The set
before logged no pause of the loop of 1 s or more, the first of which would have turned the drop off with a line, and
no run of either set logged a drop. The phone's group had connected at least 58 s before the first run of each start.

- The CPU of the process: B +3.5 and +2.2 s an hour in the background and in Doze (D +0.3 and -2.2), 7.4 and 4.9 % of
  the mean: over in both, against the forecast. Its user part, which the pair before left to this one, +3.4 s an hour
  in the background (D -1.3), 10.4 % of the mean; in Doze the user and system CPU of one run came to half of its
  process CPU, where in the other seven they agreed within 10 ms, so that row was not read. The system part +0.1 and
  -2.4.
- UDP packets into the phone, an hour, in the background and in Doze: B +2765 and +454 (D -1661 and -1071); UDP out
  +3183 and +525 packets; bytes in +1.13 and +0.35 MB, out +1.13 and +0.32 MB: over in the background alone. By kind,
  the announce requests into the phone (0x83) +2919 and +1198, every one of them of another node about a key not the
  phone's, and its onion answers out (0x8c) +2550 and +1001; the get nodes, the ping requests and the onion sends
  (0x80) within 140 either way.
- The second position again took 45000 to 47000 UDP packets an hour more than the first with either set (P), ten
  times the get nodes and 5400 ping requests an hour where the first had none: the stand's save, as in the section
  above.
- LAT passed, first position against first and second against second: 6 texts and 2 calls to each build in each
  window, nothing lost or delivered twice, the median receipt 52 to 58.5 ms, the longest at most 170 ms, no friend
  seen offline, no packet that sets up a crypto connection, every call reached the app, the median delay of its
  signal at most 33 ms, the onion sends within 1 %.
- The verdict, by the rule written before the windows: over in both scenarios in the CPU of the process. A release of
  Android with this set waits, and the cause is looked for in the code first.

**The cause, looked for in the code** (27.12.2026). The two slices of the emulator's ABI were built by the same
compiler. Besides four new functions (the clock, the drop of quiet links and its two wrappers), their code differs in
three functions alone: create_tox, which sets the clock once for each start of Tox; the handler of a group's lossy
packets, into which the compiler put the branch of a ping that is taken only while a group connects; and the handler
of a group's handshake, one store for each request that starts a new session. In 22 more functions only the line
numbers that their log calls pass differ. In the runs the drop was not called, no group connected and no group
handshake was taken. The clock is called through the same pointer as toxcore's own clock and reads CLOCK_BOOTTIME
where toxcore read CLOCK_MONOTONIC: the C library of Android 13 hands either to the vDSO, and the arm64 vDSO of Linux
5.15, the kernel of the emulator's image, reads both by the same path. So no code of the set accounts for the CPU
over. The announce requests that the phone answered more, at about 0.06 ms each (the section above), come to about
0.2 s an hour.

On a loopback network of 6 toxes with a clock in memory, the toxcore of both sets built for x86-64 with GCC (the
phone a friend of three of them and a member of a group of two or three, 4 minutes of idle passes after the setup, 9
and 8 runs in turn), the CPU of the phone's passes differed between neighbouring runs by -14 to +9 %, median -7 %,
within the drift of the computer over the series; the phone read its clock 5.2 times a pass. On 25.12.2026 the same
reading of B for one change gave the CPU of the process -3.1 and -1.2 s an hour in one pair and +6.6 and +3.9 in the
next: the spread of this stand's CPU between two pairs is of the size of this B.

A release of Android with this set waits for a second pair of windows, by rules written before it.

The pair before a release of Android measures the app that the release ships: since 27.12.2026 that app checks a
return to the screen in every build (docs/NETWORK.md rules 67 and 69). At each return to the screen after a pause of
the loop of more than 30 s it runs a pass of the bootstrap at once while our node is online, and for 15 s its passes
plan as offline, which may add relays; the windows above did not measure that.

### Android: the native set of GRP-35 and the alive count against the set before (PWR-01, 28.12.2026)

**Two windows on a second Mac.** The second pair that the section above waits for: the native set of #2413 (the set
of #2372 with gc away texts and the alive count) against the set of #2315, in the app of master at #2424, which
checks a return to the screen in every build: two debug builds that differ only in the four slices of
libjni-c-toxcore.so (the other 2152 entries of the two packages are the same). The stand of the sections above, set
up again from the same files on a second Mac, with another emulator of Android 13 for arm64 and another build of the
emulator, so the pair is read within itself alone; the background and Doze, about 2.5 minutes each, one window in
each order, read across the two as there. A first pair of windows of the same builds, on the Mac of the sections
above, was not comparable by a rule for that Mac's own processes written before its second window, and nothing is
read from it. The rule was written before the windows, with its forecast: at rest the set after runs no code more
often than the set before but its clock and the count, so no UDP row over in both scenarios, the CPU of the process
and its user part over in one scenario at most, B of the process within 3.5 s an hour, and LAT passing; the CPU of
the process over in both with B of 2 s an hour or more in each would refute that reading of the code and call for a
profile of the CPU of both builds. A forecast for the second Mac, written before its windows, had the user part, the
UDP in and the UDP bytes out over in both scenarios and the CPU of the process over in neither.

Both windows counted: neither was under load by the rule of section 2, the 8 runs were whole, the emulator's Wi-Fi
stayed up without a cycle and without a change of its network, the emulator was awake through every run, and a
process of the Mac's own that takes CPU at times took at most 0.3 s in each half minute of the 5 minutes before the
first run of each window, and 0.06 and 0.52 s in all of its runs. In the second window the Mac's memory pressure
stood at its warning level from the last minute of the first build's background run to the end, without a page
swapped out. In each start of Tox the set after logged once that toxcore's clock counts the sleep, and the set before
did not. The set before logged no pause of the loop of 1 s or more, the first of which would have turned its drop off
with a line, and no process of either set logged a drop or a pause of more than 30 s, the pause that a return to the
screen acts on. The phone's group had connected 57 s or more before the first run of each start, and no member left
it.

- The CPU of the process: B +1.2 and +0.9 s an hour in the background and in Doze (D -0.6 and +0.3), 5.4 and 3.6 % of
  the mean: over in both, against both forecasts, with B below 2 s an hour in each. Its user part +2.2 and +1.5 (D
  0.0 and -0.8), over in both, against the rule's forecast; the system part -0.9 and -0.7.
- UDP packets into the phone, an hour, in the background and in Doze: B +896 and +135 (D -679 and -381); UDP
  out +1880 and +1673 packets; bytes in +272 and -1 KB, out +781 and +704 KB: over in the background alone, as the
  rule forecast, where the forecast for the second Mac had the UDP in and the bytes out over in both. By kind, the
  announce requests into the phone (0x83) +597 and +39, and its onion answers out (0x8c) +1510 and +1483; the get
  nodes, the ping requests and the onion sends (0x80) within 160 either way.
- The second position again took about 47000 to 49000 UDP packets an hour more than the first with either set (P),
  ten times the get nodes and about 5400 ping requests an hour where the first had none: the stand's save, as above.
- LAT passed, first position against first and second against second: 6 texts and 2 calls to each build in each
  window, nothing lost or delivered twice, the median receipt 52 to 58.5 ms, the longest at most 104 ms, no friend
  seen offline, no packet that sets up a crypto connection, every call reached the app, the median delay of its
  signal at most 14 ms, the onion sends within 1 %.
- The verdict, by the rule written before the windows: the CPU of the process over in both scenarios, so a release of
  Android with this set waits, and the cause is looked for in the code; B is below the 2 s an hour in each that would
  call for a profile of the CPU.

**The cause, looked for in the code** (28.12.2026). The two slices of the emulator's ABI were built by the same
compiler. Besides 10 new functions (the clock, the drop of quiet links and the reader of the alive count with their
wrappers, and three of gc away texts), 20 functions differ in size, and of 55 more, 50 differ only in constants (a
friend connection grew from 1792 to 1800 bytes and a group chat from 16400 to 16408, the line numbers that log calls
pass, addresses) and 5 write one branch another way. No function of the onion, the DHT, net_crypto, the network or
TCP differs, and three of the messenger only in those sizes. At rest, without texts, the stand's group public, the
set after runs more than the set before only this: in each pass, for each group, the check that a public group keeps
nothing for members away, about 10 instructions; for each alive packet of a friend, one every 8 s on a link, an add
of 3 instructions; for each ping of a group's peer, one every 12 s, one compare of gc join sync; and each read of the
clock, as often as before, reads CLOCK_BOOTTIME where toxcore read CLOCK_MONOTONIC, which the vDSO of Linux 5.15, the
kernel of the emulator's image, reads by the same path. No timer, thread, alarm or wake lock is new, and the pace of
the loop at rest is the same, 200 ms. The loops of gc away texts run only in a private group and on its events, the
drop only after a pause of the loop of 1 s or more, and no Java reads the alive count. Counted at a nanosecond an
instruction, all of it comes to under 0.03 s an hour, under a thirtieth of B, even if the whole growth of the group's
pass, 375 instructions, ran in every pass at toxcore's own pace of 50 ms (at ten nanoseconds an instruction, under
0.3 s). So no code of the set accounts for the CPU over. The UDP the set after took and sent more, at about 0.06 ms a
packet (an announce request, above), comes to 0.17 and 0.11 s an hour, and no code on its paths differs. Not read:
the code after the first function that changed lies at other addresses (the code grew by 5088 bytes), and whether
that moves a share of the CPU, through the caches, is not known.

On the second Mac the process took about half the CPU it took on the first, so the two pairs are set side by side in
% of the mean: the pair of the section above, with the set of #2372, which the set of #2413 holds whole, gave B 7.4
and 4.9 % against the same set before; this pair, with more code, 5.4 and 3.6 %. So this over is within the spread of
the stand between pairs: on 25.12.2026, on the first Mac, B of the CPU of the process for one change was -3.1
and -1.2 s an hour in one pair and +6.6 and +3.9 in the next.

A release of Android with the set of #2413 no longer waits for PWR-01.

### toxcore: a node's announces to its own DHT node (PWR-01, onion self, every client, 25.12.2026)

**Why.** A response to an announce request lists the nodes closest to the key that its node knows, up to four, and the
asking node's own DHT node may be among them. `client_ping_nodes()` asked every node so listed that its list did not
hold yet, its own included: the request went out over a path of three nodes and came back, the node answered it, and
the answer put the node into its own announce list and among its path nodes, so that later announces, and hops of its
own paths, went to itself as well. That was the extra UDP in of Android's native set of task 48 on the emulator
(above). TokTok c-toxcore (its master of 24.12.2026) asks its own node the same way.

**What changed** (#2287; the desktop's toxcore and both amalgamations, iOS's pod, and Android's by
`patches/apply_khandaq_onion_self.py`, which `deps.sh` runs since #2315):

- `client_ping_nodes()` skips the node's own DHT node, by its key, for the announce list: the other nodes close to its
  key hold its announce.
- `onion_add_path_node()` does not take the node's own DHT node once it holds a path node, so no path of the node goes
  through it. A node bootstrapped from itself may answer itself before it holds a path node, and it then takes itself:
  a relay alone, whose clients reach it over TCP only, has no other node for its paths.
- A search for a friend or a group may still ask the node's own DHT node: in a network of two nodes only the node's
  own store holds the friend's announce.

Nothing changes on the wire. The toxcore test onion_self runs it (five toxes; two toxes alone; a relay alone and its
friend over TCP only), red without the change; `scripts/check-onion-self.py` holds it in every copy and, with
`--binary`, tells a library built with it.

**On a network in memory** (a harness of 8 nodes in one process, a network and a clock in memory, seeded; the toxcore
of the Android build as one node; 9 seeds, each a start and a start again after 75 s away, 8 minutes each). The
requests of its own that reached its own address, summed over the seeds, and the datagrams it read a minute, minutes 2
to 8:

| start | toxcore | announces | searches | answered | hops of its paths | datagrams a minute |
|---|---|---|---|---|---|---|
| first | without the change | 1446 | 32 | 1478 | 528 | 868.9 |
| first | its own node never asked | 0 | 0 | 0 | 0 | 818.6 |
| first | with the change | 0 | 21 | 21 | 0 | 819.7 |
| second | without the change | 2257 | 42 | 2296 | 2113 | 1625.0 |
| second | its own node never asked | 3 | 0 | 0 | 0 | 1505.6 |
| second | with the change | 3 | 43 | 43 | 0 | 1500.6 |

With the change the node read 5.7 and 7.7 % fewer datagrams than without it, within 0.4 % of a node that never asks
itself. What it still sends to itself is the searches, which the change keeps, and after the second start 3 announces
that nothing answered, as a node that never asks itself sends them too. The same run, bit for bit, on the toxcore
before and after #2256.

**On Android** (the emulator, 26.12.2026): with both native sets of task 48 the phone announced itself to its own DHT
node 0 times and was a hop of its own paths 0 times in each of 8 runs, and the extra UDP in was gone (the section of
task 48, above).

**What it does not show.** A phone and the real network; the desktop and iOS apps with the change, not measured; a
search for a friend that asks the node's own DHT node, kept on purpose, which was 0 in each run on the emulator.
