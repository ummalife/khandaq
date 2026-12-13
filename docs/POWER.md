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
- A script that anyone can run on their own phone gives the same numbers (`adb shell dumpsys batterystats`, the
  Energy Log of Xcode).

## 5. Done

PWR-01 is `yes` on a platform when all of this holds:

1. Its changes are on `master`.
2. They were measured before and after on that platform by section 2: every scenario run, or the reason it could
   not be named in the row and in "Not tested". macOS, Windows and Linux are one client, but each is measured, as
   their systems schedule, sleep and network differently.
3. Delivery is not worse: LAT passed (section 2).
