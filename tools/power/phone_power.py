#!/usr/bin/env python3
"""What Khandaq costs a phone in a window of a scenario: the numbers of docs/POWER.md section 2, read over adb.

KHANDAQ (23.12.2026, PWR-01). Only a phone gives the battery, and the benches use no person's phone. So the numbers that
make the drain are read the same way on an emulator and on anyone's own phone, from Android's own counters: the CPU time
of the app, its alarms and wakelocks, its network, the radio it keeps awake and Android's estimate of power. Nothing but
adb and this file: no root and no other app. Of Android's counters only those of Khandaq's own uid go into what it
writes.

    python3 tools/power/phone_power.py run --scenario background --minutes 30 --label before --out before.json
    python3 tools/power/phone_power.py table before.json after.json
    python3 tools/power/phone_power.py --self-test

run: Khandaq open with its profile, the phone on adb (the only device, or --serial). For the whole window Android is
told the phone is on its battery (dumpsys battery unplug: on a charger it counts nothing), and told the truth again at
the end (dumpsys battery reset), also after an error or Ctrl-C. As when a charger is pulled out, at 90 % or more of the
battery Android 13 then begins its counts since the last charge anew. Then the scenario's steps, --settle seconds, the
first reading, --minutes of the window, the last reading. It saves the run as JSON and prints its table.
  background    Home; the screen stays on.
  screen-off    Home, then the screen off (woken again at the end).
  doze          Home, the screen off, then Doze forced (dumpsys deviceidle force-idle; unforced at the end).
  open          the app stays on screen as it is.
  conversation  the other side writes during the window (POWER.md scenario 3); the app as it is.
  call          a call goes on during the window (scenario 4).
  media         media plays or downloads during the window (scenario 5).
  bad-network   an emulator only: its network slowed for the window (adb emu network delay and speed; scenario 6).
Where the screen stays on, the screen's timeout is set past the window's end and put back after it.
The readings: dumpsys batterystats -c PACKAGE (the checkin form; --checkin would hand over and delete the last saved
period of the system's own checkin), dumpsys alarm, and /proc of the app's process (its CPU, threads and resident set;
its open descriptors through run-as, a debug build only). Between the readings, every --sample seconds, /proc again
(the growth of threads, memory and descriptors), and in Doze its state. Each adb command wakes the phone for a moment:
the screen-off and doze scenarios take no samples unless asked. A phone on USB may not sleep as it would on the
battery alone.

table: one run, or runs of two labels (the first label met is the column before, the other after: A B B A is four
runs, each label's mean). Everything is per hour of the window: batterystats per hour on the battery, the rest per hour
of the clock. Runs of different scenarios are not compared. Android 13 counts partial wakelocks on the battery with the
screen off only, so with the screen on they are 0. Where Android counted no byte of any app in the window (its line gn,
as on an emulator, which counts no network), the network is n/a, not 0.

--raw DIR keeps the command outputs as they came. They hold every app's numbers and are not for sharing.
Exit 0: done. Exit 1: the self-test failed, or the run could not be made (it says why). Exit 2: wrong arguments.
"""
from __future__ import annotations

import argparse
import contextlib
import io
import json
import os
import re
import shutil
import statistics
import subprocess
import sys
import tempfile
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
FIXTURES = HERE / "fixtures"
FORMAT = 1
PACKAGE = "com.khandaq.messenger"
USER_HZ = 100  # the unit of the CPU times of /proc/<pid>/stat: 100 a second on every Android ABI

SCENARIOS = {
    # name: (the steps before the first reading, an emulator only, samples by default)
    "background": (("screen-on", "home"), False, 300),
    "screen-off": (("home", "screen-off"), False, 0),
    "doze": (("home", "screen-off", "doze"), False, 0),
    "open": (("screen-on",), False, 300),
    "conversation": (("screen-on",), False, 300),
    "call": (("screen-on",), False, 300),
    "media": (("screen-on",), False, 300),
    "bad-network": (("screen-on", "emu-network"), True, 300),
}

# The fields of a line "nt" of the checkin form, in order (BatteryStats.dumpCheckinLocked).
NETWORK_FIELDS = (
    "mobile_rx_bytes", "mobile_tx_bytes", "wifi_rx_bytes", "wifi_tx_bytes",
    "mobile_rx_packets", "mobile_tx_packets", "wifi_rx_packets", "wifi_tx_packets",
    "mobile_active_us", "mobile_active_count", "bt_rx_bytes", "bt_tx_bytes",
    "mobile_wakeups", "wifi_wakeups")
WAKELOCK_KINDS = ("f", "p", "bp", "w")  # full, partial, partial in the background, window


class CannotRun(Exception):
    """The run cannot go on, or cannot be read: says why."""


# ---- reading what Android says ----

def parse_checkin(text: str, package: str) -> dict:
    """The counters of the package's uid in the output of `dumpsys batterystats -c PACKAGE`, and of the period they
    count from. Lines of other uids are not kept. Times in ms but where named otherwise."""
    if text.lstrip().startswith("Unknown package"):
        raise CannotRun(f"Android does not know {package}: is it installed?")
    uid = None
    period = None
    network = None
    for line in text.splitlines():
        parts = line.strip().split(",")
        if len(parts) >= 6 and parts[0] == "9" and parts[1] == "0" and parts[2] == "i" and parts[3] == "uid" \
                and parts[5] == package:
            uid = int(parts[4])
        elif len(parts) >= 11 and parts[0] == "9" and parts[1] == "0" and parts[2] == "l" and parts[3] == "bt":
            period = {"started_at": int(parts[9]), "on_battery_ms": int(parts[5]), "awake_on_battery_ms": int(parts[6]),
                      "screen_off_on_battery_ms": int(parts[10])}
        elif len(parts) >= 8 and parts[0] == "9" and parts[1] == "0" and parts[2] == "l" and parts[3] == "gn":
            # every app's bytes on mobile and Wi-Fi: in and out of each
            network = sum(int(value) for value in parts[4:8])
    if period is None:
        raise CannotRun("no line bt in what dumpsys batterystats -c said: not the checkin form of Android 8 or later")
    counters = {"cpu_user_ms": 0, "cpu_system_ms": 0, "partial_wakelock_ms": 0, "partial_wakelock_background_ms": 0,
                "wakeup_alarms": 0, "power_mah": 0.0}
    counters.update((name, 0) for name in NETWORK_FIELDS)
    wakelocks: dict = {}
    alarms: dict = {}
    if uid is not None:
        mine = f"9,{uid},l,"
        for line in text.splitlines():
            line = line.strip()
            if not line.startswith(mine):
                continue
            kind, values = line.split(",", 4)[3], line.split(",")[4:]
            if kind == "cpu":
                counters["cpu_user_ms"] += int(values[0])
                counters["cpu_system_ms"] += int(values[1])
            elif kind == "nt":
                for name, value in zip(NETWORK_FIELDS, values):
                    counters[name] += int(value)
            elif kind == "awl":
                counters["partial_wakelock_ms"] += int(values[0])
                counters["partial_wakelock_background_ms"] += int(values[1])
            elif kind == "wl":
                wakelocks[values[0]] = read_wakelock(values[1:])
            elif kind == "wua":
                alarms[values[0]] = alarms.get(values[0], 0) + int(values[1])
                counters["wakeup_alarms"] += int(values[1])
            elif kind == "pwi" and values[0] == "uid":
                counters["power_mah"] += float(values[1])
    return {"uid": uid, "period": period, "network_bytes": network, "counters": counters, "wakelocks": wakelocks,
            "wakeup_alarms": alarms}


def read_wakelock(values: list) -> dict:
    """A wakelock's groups, each "<ms>,<kind>,<count>,..." by its kind (f, p, bp, w): the time held and how often."""
    held = {}
    for at, value in enumerate(values):
        if value in WAKELOCK_KINDS and at > 0 and at + 1 < len(values):
            held[value] = (int(values[at - 1]), int(values[at + 1]))
    return {"partial_ms": held.get("p", (0, 0))[0], "partial_count": held.get("p", (0, 0))[1],
            "full_ms": held.get("f", (0, 0))[0], "window_ms": held.get("w", (0, 0))[0]}


ALARM_PACKAGE = re.compile(r"^(?:\*ACTIVE\* )?(\S+?):(\S+) \S+ running, (\d+) wakeups:$")
ALARM_FILTER = re.compile(r"^(?:\*ACTIVE\* )?\S+ (\d+) wakes (\d+) alarms, last \S+:$")


def parse_alarms(text: str, package: str) -> dict:
    """The alarms of the package that went off since the phone started, from the part "Alarm Stats:" of
    `dumpsys alarm` only: each tag's wakes and alarms, and the wakeups of the package in all."""
    lines = [line.strip() for line in text.splitlines()]
    try:
        at = lines.index("Alarm Stats:") + 1
    except ValueError:
        raise CannotRun("no part Alarm Stats in what dumpsys alarm said") from None
    wakeups = 0
    tags: dict = {}
    ours = False
    while at < len(lines) and lines[at]:
        head = ALARM_PACKAGE.match(lines[at])
        one = ALARM_FILTER.match(lines[at])
        if head:
            ours = head.group(2) == package
            if ours:
                wakeups += int(head.group(3))
        elif one and ours and at + 1 < len(lines):
            wakes, count = tags.get(lines[at + 1], (0, 0))
            tags[lines[at + 1]] = (wakes + int(one.group(1)), count + int(one.group(2)))
            at += 1
        at += 1
    return {"wakeups": wakeups, "tags": tags}


def parse_proc(text: str) -> dict:
    """The process from `cat /proc/PID/stat; echo @status; cat /proc/PID/status`: who it is (pid and start), its CPU in
    seconds, its threads and its resident set in kB."""
    stat, _, status = text.partition("@status")
    name_end = stat.rfind(")")
    if name_end < 0 or not stat.strip():
        raise CannotRun("the process is gone: no /proc/PID/stat")
    pid = int(stat[:stat.index("(")])
    fields = stat[name_end + 1:].split()
    values = {}
    for line in status.splitlines():
        key, _, value = line.partition(":")
        values[key.strip()] = value.strip()
    rss = values.get("VmRSS", "").split()
    return {"pid": pid, "started": int(fields[19]), "cpu_s": (int(fields[11]) + int(fields[12])) / USER_HZ,
            "threads": int(values.get("Threads", fields[17])), "rss_kb": int(rss[0]) if rss else None}


def parse_fds(text: str):
    """The number of open descriptors from `run-as PACKAGE ls /proc/PID/fd; echo rc=$?`, or None when run-as could
    not look (not a debug build)."""
    lines = [line for line in text.splitlines() if line.strip()]
    if not lines or lines[-1].strip() != "rc=0":
        return None
    return len(lines) - 1


# ---- what a window counted ----

def window_of(start: dict, end: dict, samples: list, seconds: float) -> dict:
    """The counts of a window from its two readings (each: checkin, alarms, proc, fds) and the samples of /proc
    between them (each: proc, fds), with what makes a count doubtful in notes."""
    notes = []
    a, b = start["checkin"], end["checkin"]
    battery = None
    if a["period"]["started_at"] != b["period"]["started_at"]:
        notes.append("Android began counting again between the readings (a charge, or a reset): no battery stats; run "
                     "it again")
    else:
        on_battery = (b["period"]["on_battery_ms"] - a["period"]["on_battery_ms"]) / 1000
        battery = {key: b["counters"][key] - a["counters"][key] for key in b["counters"]}
        battery["power_mah"] = round(battery["power_mah"], 8)  # Android writes 8 places at most
        battery["on_battery_s"] = on_battery
        battery["awake_on_battery_s"] = (b["period"]["awake_on_battery_ms"] - a["period"]["awake_on_battery_ms"]) / 1000
        battery["screen_off_s"] = (b["period"]["screen_off_on_battery_ms"]
                                   - a["period"]["screen_off_on_battery_ms"]) / 1000
        battery["wakelocks"] = {name: {key: held[key] - a["wakelocks"].get(name, {}).get(key, 0) for key in held}
                                for name, held in b["wakelocks"].items()}
        battery["wakeup_alarm_tags"] = {name: count - a["wakeup_alarms"].get(name, 0)
                                        for name, count in b["wakeup_alarms"].items()}
        if b["uid"] is None:
            notes.append("Android has no battery stats of the package in this period: did it run?")
        if a["network_bytes"] is not None and b["network_bytes"] == a["network_bytes"]:
            notes.append("Android counted no byte of any app on mobile or Wi-Fi in the window (its line gn): the "
                         "network is not measured here")
            battery.update((name, None) for name in NETWORK_FIELDS)
        if on_battery < 0.9 * seconds:
            notes.append(f"Android counted {on_battery / 60:.1f} of the window's {seconds / 60:.1f} minutes on the "
                         "battery: for the rest the phone was on its charger")
    alarms = None
    old, new = start["alarms"], end["alarms"]
    went = {tag: (wakes - old["tags"].get(tag, (0, 0))[0], count - old["tags"].get(tag, (0, 0))[1])
            for tag, (wakes, count) in new["tags"].items()}
    if new["wakeups"] < old["wakeups"] or any(min(pair) < 0 for pair in went.values()) \
            or set(old["tags"]) - set(new["tags"]):
        notes.append("the alarm counts went down: the phone started again? no alarms")
    else:
        alarms = {"alarms": sum(count for _, count in went.values()), "wakeups": new["wakeups"] - old["wakeups"],
                  "tags": {tag: list(pair) for tag, pair in went.items() if pair != (0, 0)}}
    readings = [(start["proc"], start["fds"])] + [(one["proc"], one["fds"]) for one in samples] \
        + [(end["proc"], end["fds"])]
    cpu, restarts = 0.0, 0
    for (before, _), (after, _) in zip(readings, readings[1:]):
        if (after["pid"], after["started"]) == (before["pid"], before["started"]):
            cpu += after["cpu_s"] - before["cpu_s"]
        else:
            restarts += 1
            cpu += after["cpu_s"]
    if restarts:
        notes.append(f"the app's process started again {restarts} times in the window: the CPU of a process that ended "
                     "between two readings is not counted")
    proc = {"cpu_s": round(cpu, 2), "restarts": restarts}
    for key, values in (("threads", [one["threads"] for one, _ in readings]),
                        ("rss_kb", [one["rss_kb"] for one, _ in readings]),
                        ("fds", [fds for _, fds in readings])):
        known = [value for value in values if value is not None]
        proc[key] = {"start": values[0], "end": values[-1], "max": max(known) if known else None}
    return {"seconds": seconds, "battery": battery, "alarms": alarms, "proc": proc, "notes": notes}


# The rows of a table: (label, unit, where from, key, per hour of what: "battery", "clock" or None for a level).
ROWS = (
    ("CPU of the process (/proc)", "s an hour", "proc", "cpu_s", "clock"),
    ("CPU of the uid, user + system", "s an hour", "battery", "cpu_ms", "battery"),
    ("Partial wakelocks held, the screen off", "s an hour", "battery", "partial_wakelock_ms", "battery"),
    ("Wakeup alarms (batterystats)", "an hour", "battery", "wakeup_alarms", "battery"),
    ("Alarms that went off (dumpsys alarm)", "an hour", "alarms", "alarms", "clock"),
    ("of them waking the phone", "an hour", "alarms", "wakeups", "clock"),
    ("Mobile: bytes in", "an hour", "battery", "mobile_rx_bytes", "battery"),
    ("Mobile: bytes out", "an hour", "battery", "mobile_tx_bytes", "battery"),
    ("Mobile: packets in", "an hour", "battery", "mobile_rx_packets", "battery"),
    ("Mobile: packets out", "an hour", "battery", "mobile_tx_packets", "battery"),
    ("Wi-Fi: bytes in", "an hour", "battery", "wifi_rx_bytes", "battery"),
    ("Wi-Fi: bytes out", "an hour", "battery", "wifi_tx_bytes", "battery"),
    ("Wi-Fi: packets in", "an hour", "battery", "wifi_rx_packets", "battery"),
    ("Wi-Fi: packets out", "an hour", "battery", "wifi_tx_packets", "battery"),
    ("Mobile radio active", "s an hour", "battery", "mobile_active_us", "battery"),
    ("Mobile radio woken", "an hour", "battery", "mobile_active_count", "battery"),
    ("The CPU woken by a packet: mobile", "an hour", "battery", "mobile_wakeups", "battery"),
    ("The CPU woken by a packet: Wi-Fi", "an hour", "battery", "wifi_wakeups", "battery"),
    ("Estimated power", "mAh an hour", "battery", "power_mah", "battery"),
    ("The phone awake, every app (on the battery)", "% of the time", "battery", "awake_on_battery_s", "share"),
    ("The screen off (on the battery)", "% of the time", "battery", "screen_off_s", "share"),
    ("Threads, at the end", "", "proc", "threads", None),
    ("Threads, the most", "", "proc", "threads.max", None),
    ("Resident set, at the end", "MB", "proc", "rss_kb", None),
    ("Resident set, the most", "MB", "proc", "rss_kb.max", None),
    ("Open descriptors, at the end", "", "proc", "fds", None),
    ("Open descriptors, the most", "", "proc", "fds.max", None),
)


def row_value(run: dict, source: str, key: str, per):
    """One number of a run for a row of the table, per hour where it says, or None when the run has not got it."""
    part = run["window"][source]
    if part is None:
        return None
    if source == "proc" and key != "cpu_s":
        name, _, which = key.partition(".")
        value = part[name][which or "end"]
        if value is not None and name == "rss_kb":
            value = value / 1024
        return value
    if key == "cpu_ms":
        value = (part["cpu_user_ms"] + part["cpu_system_ms"]) / 1000
    elif part[key] is None:
        return None
    elif key == "partial_wakelock_ms":
        value = part[key] / 1000
    elif key == "mobile_active_us":
        value = part[key] / 1_000_000
    else:
        value = part[key]
    if per is None:
        return value
    if per == "share":
        on_battery = run["window"]["battery"]["on_battery_s"]
        return value * 100 / on_battery if on_battery > 0 else None
    seconds = run["window"]["battery"]["on_battery_s"] if per == "battery" else run["window"]["seconds"]
    return value * 3600 / seconds if seconds > 0 else None


def number(value) -> str:
    if value is None:
        return "n/a"
    if abs(value) >= 1000:
        return f"{value:,.0f}".replace(",", " ")
    if abs(value) >= 10 or value == int(value):
        return f"{value:.1f}" if value != int(value) else f"{value:.0f}"
    return f"{value:.3g}"


def table(runs: list) -> str:
    """The table of section 2 for runs of one label (a column) or of two (before, after, the difference)."""
    labels = []
    for run in runs:
        if run["label"] not in labels:
            labels.append(run["label"])
    if len(labels) > 2:
        raise CannotRun(f"runs of {len(labels)} labels ({', '.join(labels)}): one or two")
    scenarios = sorted({run["scenario"] for run in runs})
    if len(scenarios) > 1:
        raise CannotRun(f"runs of different scenarios are not compared: {', '.join(scenarios)}")
    sides = [[run for run in runs if run["label"] == label] for label in labels]
    out = [f"Scenario {scenarios[0]}; " + "; ".join(
        f"{label}: {len(side)} run{'s' if len(side) > 1 else ''} of "
        + ", ".join(f"{run['window']['seconds'] / 60:.0f}" for run in side) + " min, "
        + ", ".join(sorted({run['phone'] for run in side})) + ", app " + ", ".join(sorted({run['app'] for run in side}))
        for label, side in zip(labels, sides)) + ".", ""]
    head = ["Metric", "Unit"] + labels + (["Difference"] if len(labels) == 2 else [])
    out += ["| " + " | ".join(head) + " |", "|" + "---|" * len(head)]
    for name, unit, source, key, per in ROWS:
        means = []
        for side in sides:
            values = [row_value(run, source, key, per) for run in side]
            means.append(None if any(value is None for value in values) else statistics.mean(values))
        cells = [name, unit] + [number(mean) for mean in means]
        if len(means) == 2:
            if None in means:
                cells.append("n/a")
            else:
                change = means[1] - means[0]
                cells.append(number(change) + (f" ({change / means[0] * 100:+.1f} %)" if means[0] else ""))
        out.append("| " + " | ".join(cells) + " |")
    for label, side in zip(labels, sides):
        for at, run in enumerate(side, 1):
            for note in run["window"]["notes"]:
                out.append(f"- {label}, run {at}: {note}.")
    return "\n".join(out)


# ---- the phone ----

class Phone:
    """The phone over adb: one serial, every command with a time limit."""

    def __init__(self, adb: list, serial):
        self.adb, self.serial = adb, serial

    def call(self, *words: str, limit: int = 120) -> subprocess.CompletedProcess:
        command = self.adb + (["-s", self.serial] if self.serial else []) + list(words)
        try:
            return subprocess.run(command, capture_output=True, timeout=limit, check=False)
        except subprocess.TimeoutExpired:
            raise CannotRun(f"adb {' '.join(words[:3])} gave no answer in {limit} s") from None

    def shell(self, command: str, limit: int = 120) -> str:
        done = self.call("shell", command, limit=limit)
        text = done.stdout.decode("utf-8", "replace")
        if done.returncode != 0:
            said = (done.stderr.decode("utf-8", "replace") or text).strip().splitlines()
            raise CannotRun(f"adb shell {command[:60]}: {said[-1] if said else 'exit ' + str(done.returncode)}")
        return text


def find_adb(named) -> list:
    if named:
        return [named]
    for home in (os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT")):
        if home:
            for name in ("adb", "adb.exe"):
                path = Path(home) / "platform-tools" / name
                if path.is_file():
                    return [str(path)]
    found = shutil.which("adb")
    if not found:
        raise CannotRun("no adb: put the platform-tools of the Android SDK on PATH, or name it with --adb")
    return [found]


def reading(phone: Phone, package: str, pid: int, debuggable: bool, raw, name: str) -> dict:
    """The checkin, the alarms and the process at this moment."""
    checkin = phone.shell(f"dumpsys batterystats -c {package}")
    alarms = phone.shell("dumpsys alarm")
    proc, fds = sample(phone, package, pid, debuggable, raw, name)
    if raw:
        (raw / f"{name}-batterystats.txt").write_text(checkin, encoding="utf-8")
        (raw / f"{name}-alarm.txt").write_text(alarms, encoding="utf-8")
    return {"checkin": parse_checkin(checkin, package), "alarms": parse_alarms(alarms, package), "proc": proc,
            "fds": fds}


def sample(phone: Phone, package: str, pid: int, debuggable: bool, raw, name: str):
    text = phone.shell(f"cat /proc/{pid}/stat; echo @status; cat /proc/{pid}/status")
    listed = phone.shell(f"run-as {package} ls /proc/{pid}/fd; echo rc=$?") if debuggable else ""
    if raw:
        (raw / f"{name}-proc.txt").write_text(text, encoding="utf-8")
        if debuggable:
            (raw / f"{name}-fd.txt").write_text(listed, encoding="utf-8")
    return parse_proc(text), parse_fds(listed)


def find_pid(phone: Phone, package: str):
    pids = phone.call("shell", f"pidof {package}").stdout.decode().split()
    return int(pids[0]) if pids else None


def run(args, phone=None, clock=time) -> int:
    """One window of a scenario (see the top of this file); phone and clock are the self-test's."""
    phone = phone or Phone(find_adb(args.adb), args.serial)
    devices = [line.split()[0] for line in phone.call("devices").stdout.decode().splitlines()[1:]
               if line.strip().endswith("device")]
    if not args.serial and len(devices) != 1:
        raise CannotRun(f"{len(devices)} devices on adb: one, or name it with --serial")
    package = args.package
    steps, emulator_only, every = SCENARIOS[args.scenario]
    every = args.sample if args.sample is not None else every
    emulator = "1" in (phone.shell("getprop ro.kernel.qemu").strip(), phone.shell("getprop ro.boot.qemu").strip())
    if emulator_only and not emulator:
        raise CannotRun(f"{args.scenario} is for an emulator only")
    about = phone.shell(f"dumpsys package {package}")
    version = re.search(r"versionName=(\S+)", about)
    code = re.search(r"versionCode=(\d+)", about)
    if not version:
        raise CannotRun(f"{package} is not installed")
    pid = find_pid(phone, package)
    if pid is None:
        raise CannotRun("Khandaq is not running: open it, with its profile, and run again")
    debuggable = phone.call("shell", f"run-as {package} true").returncode == 0
    sdk = phone.shell("getprop ro.build.version.sdk").strip()
    raw = Path(args.raw) if args.raw else None
    if raw:
        raw.mkdir(parents=True, exist_ok=True)
        (raw / "package.txt").write_text(about, encoding="utf-8")
    undo = ["dumpsys battery reset"]
    try:
        phone.shell("dumpsys battery unplug")
        for step in steps:
            if step == "screen-on":
                was = phone.shell("settings get system screen_off_timeout").strip()
                phone.shell("settings put system screen_off_timeout "
                            f"{int((args.settle + args.minutes * 60 + 600) * 1000)}")
                undo.insert(0, f"settings put system screen_off_timeout {was}" if was.isdigit()
                            else "settings delete system screen_off_timeout")
                phone.shell("input keyevent KEYCODE_WAKEUP")
            elif step == "home":
                phone.shell("input keyevent KEYCODE_HOME")
            elif step == "screen-off":
                phone.shell("input keyevent KEYCODE_SLEEP")
                undo.insert(0, "input keyevent KEYCODE_WAKEUP")
            elif step == "doze":
                said = phone.call("shell", "dumpsys deviceidle force-idle").stdout.decode()
                if "not enabled" in said:
                    phone.shell("dumpsys deviceidle enable deep")
                    undo.insert(0, "dumpsys deviceidle disable deep")
                    said = phone.call("shell", "dumpsys deviceidle force-idle").stdout.decode()
                undo.insert(0, "dumpsys deviceidle unforce")
                if "Now forced in to deep idle mode" not in said:
                    raise CannotRun(f"no Doze: {said.strip()}")
            elif step == "emu-network":
                for what, value in (("delay", args.emu_delay), ("speed", args.emu_speed)):
                    said = phone.call("emu", "network", what, value).stdout.decode()
                    if "OK" not in said:
                        raise CannotRun(f"adb emu network {what} {value}: {said.strip()}")
                undo.insert(0, "emu network speed full")
                undo.insert(0, "emu network delay none")
        print(f"{args.scenario}: steps done, {args.settle} s to settle, then {args.minutes} minutes", flush=True)
        clock.sleep(args.settle)
        began = clock.monotonic()
        start = reading(phone, package, pid, debuggable, raw, "start")
        samples, states, gone = [], [], 0
        ends = began + args.minutes * 60
        while True:
            left = ends - clock.monotonic()
            if left <= 0:
                break
            clock.sleep(min(left, every) if every else left)
            if every and clock.monotonic() < ends - 1:
                if "doze" in steps:
                    states.append(phone.shell("dumpsys deviceidle get deep").strip())
                pid = find_pid(phone, package)
                if pid is None:
                    gone += 1
                    continue
                proc, fds = sample(phone, package, pid, debuggable, raw, f"sample{len(samples) + 1}")
                samples.append({"proc": proc, "fds": fds})
        pid = find_pid(phone, package)
        if pid is None:
            raise CannotRun("Khandaq is not running at the end of the window: its process is gone, so the run counts "
                            "nothing")
        end = reading(phone, package, pid, debuggable, raw, "end")
        seconds = clock.monotonic() - began
        if "doze" in steps:
            states.append(phone.shell("dumpsys deviceidle get deep").strip())
    finally:
        for step in undo:
            words = step.split()
            if words[0] == "emu":
                phone.call(*words)
            else:
                phone.call("shell", step)
    window = window_of(start, end, samples, seconds)
    battery = window["battery"]
    if battery and battery["on_battery_s"] > 0:
        dark = battery["screen_off_s"] / battery["on_battery_s"]
        if "screen-off" in steps and dark < 0.9:
            window["notes"].append(f"the screen was off for {dark:.0%} of the window only: not this scenario")
        if "screen-on" in steps and dark > 0.1:
            window["notes"].append(f"the screen went off for {dark:.0%} of the window: not this scenario")
    if gone:
        window["notes"].append(f"Khandaq was not running at {gone} of the samples")
    if states:
        window["notes"].append(f"Doze (deep) was IDLE at {states.count('IDLE')} of {len(states)} looks, the last "
                               "one at the end")
    record = {"format": FORMAT, "package": package, "app": f"{version.group(1)} ({code.group(1) if code else '?'})",
              "label": args.label or version.group(1), "scenario": args.scenario, "minutes": args.minutes,
              "phone": f"Android API {sdk}, {'an emulator' if emulator else 'a phone'}", "window": window}
    Path(args.out).write_text(json.dumps(record, indent=1, sort_keys=True) + "\n", encoding="utf-8")
    print(table([record]))
    return 0


# ---- the test ----

# The commands of a run against the phone of fixtures: a reading, a sample, the screen kept on and given back.
PID = 5536
READING = [f"dumpsys batterystats -c {PACKAGE}", "dumpsys alarm",
           f"cat /proc/{PID}/stat; echo @status; cat /proc/{PID}/status",
           f"run-as {PACKAGE} ls /proc/{PID}/fd; echo rc=$?"]
SAMPLE = READING[2:]
SCREEN_ON = ["settings get system screen_off_timeout", "settings put system screen_off_timeout 2400000",
             "input keyevent KEYCODE_WAKEUP"]
SCREEN_BACK = ["settings put system screen_off_timeout 60000", "dumpsys battery reset"]
# What the fixtures hold, read off their lines by hand (fixtures/*.txt) and counted again with awk, not with this file.
NOTHING = {"cpu_user_ms": 0, "cpu_system_ms": 0, "partial_wakelock_ms": 0, "partial_wakelock_background_ms": 0,
           "wakeup_alarms": 0, "power_mah": 0.0, **{name: 0 for name in NETWORK_FIELDS}}
NOT_MEASURED = ("Android counted no byte of any app on mobile or Wi-Fi in the window (its line gn): the network is not "
                "measured here")
CHARGER = "Android counted 4.0 of the window's 30.0 minutes on the battery: for the rest the phone was on its charger"
EXPECTED = {
    "parse": {
        "checkin-start": {"uid": 10174, "network_bytes": 0, "wakelocks": {}, "wakeup_alarms": {},
                          "period": {"started_at": 1798043537414, "on_battery_ms": 30659, "awake_on_battery_ms": 30659,
                                     "screen_off_on_battery_ms": 29845},
                          "counters": dict(NOTHING, cpu_user_ms=251, cpu_system_ms=178)},
        "checkin-end": {"uid": 10174, "network_bytes": 0, "wakelocks": {}, "wakeup_alarms": {},
                        "period": {"started_at": 1798043537414, "on_battery_ms": 270660, "awake_on_battery_ms": 270660,
                                   "screen_off_on_battery_ms": 269846},
                        "counters": dict(NOTHING, cpu_user_ms=1486, cpu_system_ms=778, power_mah=0.0000505)},
        "alarm-start": {"wakeups": 0, "tags": {}},
        "alarm-end": {"wakeups": 0, "tags": {}},
        "alarm-start/android": {"wakeups": 9, "tags": {
            "*alarm*:TIME_TICK": (0, 10), "*alarm*:com.android.server.action.NETWORK_STATS_POLL": (0, 1),
            "*alarm*:com.android.server.NetworkTimeUpdateService.action.POLL": (0, 3), "*alarm*:*job.delay*": (0, 5),
            "*walarm*:WifiHealthMonitor Schedule Post-Boot Detection Timer": (1, 1), "*walarm*:*job.deadline*": (6, 6),
            "*walarm*:WifiConnectivityManager Restart Single Scan": (2, 2)}},
        "alarm-end/android": {"wakeups": 10, "tags": {
            "*alarm*:TIME_TICK": (0, 11), "*alarm*:com.android.server.action.NETWORK_STATS_POLL": (0, 1),
            "*alarm*:com.android.server.NetworkTimeUpdateService.action.POLL": (0, 3), "*alarm*:*job.delay*": (0, 5),
            "*walarm*:WifiHealthMonitor Schedule Post-Boot Detection Timer": (1, 1),
            "*walarm*:DeviceIdleController.motion": (1, 1), "*walarm*:*job.deadline*": (6, 6),
            "*walarm*:WifiConnectivityManager Restart Single Scan": (2, 2)}},
        "proc-start": {"pid": 5536, "started": 9526, "cpu_s": 11.76, "threads": 68, "rss_kb": 166664},
        "proc-end": {"pid": 5536, "started": 9526, "cpu_s": 13.58, "threads": 68, "rss_kb": 166220},
        "fd-start": 127,
        "fd-end": 127,
    },
    # The window of the readings: the seconds between them on the clock of the run that gave the fixtures.
    "seconds": 240.217,
    "window": {
        "battery": dict(NOTHING, cpu_user_ms=1235, cpu_system_ms=600, power_mah=0.0000505,
                        **{name: None for name in NETWORK_FIELDS}, on_battery_s=240.001, awake_on_battery_s=240.001,
                        screen_off_s=240.001, wakelocks={}, wakeup_alarm_tags={}),
        "alarms": {"alarms": 0, "wakeups": 0, "tags": {}},
        "proc": {"cpu_s": 1.82, "restarts": 0, "threads": {"start": 68, "end": 68, "max": 68},
                 "rss_kb": {"start": 166664, "end": 166220, "max": 166664},
                 "fds": {"start": 127, "end": 127, "max": 127}},
        "notes": [NOT_MEASURED],
    },
    # android's alarms over the same window: TIME_TICK went off once more, and a new one woke the phone.
    "android alarms": {"alarms": 2, "wakeups": 1,
                       "tags": {"*alarm*:TIME_TICK": [0, 1], "*walarm*:DeviceIdleController.motion": [1, 1]}},
    # Its table, per hour: the CPU of the process 1.82 s in 240.217 s of the clock; of the uid 1.835 s, and the power
    # 0.0000505 mAh, in 240.001 s on the battery; the resident set 166220 kB at the end, 166664 kB the most.
    "table": f"""Scenario doze; before: 1 run of 4 min, Android API 33, an emulator, app 0.2.119 (11020).

| Metric | Unit | before |
|---|---|---|
| CPU of the process (/proc) | s an hour | 27.3 |
| CPU of the uid, user + system | s an hour | 27.5 |
| Partial wakelocks held, the screen off | s an hour | 0 |
| Wakeup alarms (batterystats) | an hour | 0 |
| Alarms that went off (dumpsys alarm) | an hour | 0 |
| of them waking the phone | an hour | 0 |
| Mobile: bytes in | an hour | n/a |
| Mobile: bytes out | an hour | n/a |
| Mobile: packets in | an hour | n/a |
| Mobile: packets out | an hour | n/a |
| Wi-Fi: bytes in | an hour | n/a |
| Wi-Fi: bytes out | an hour | n/a |
| Wi-Fi: packets in | an hour | n/a |
| Wi-Fi: packets out | an hour | n/a |
| Mobile radio active | s an hour | n/a |
| Mobile radio woken | an hour | n/a |
| The CPU woken by a packet: mobile | an hour | n/a |
| The CPU woken by a packet: Wi-Fi | an hour | n/a |
| Estimated power | mAh an hour | 0.000757 |
| The phone awake, every app (on the battery) | % of the time | 100 |
| The screen off (on the battery) | % of the time | 100 |
| Threads, at the end |  | 68 |
| Threads, the most |  | 68 |
| Resident set, at the end | MB | 162.3 |
| Resident set, the most | MB | 162.8 |
| Open descriptors, at the end |  | 127 |
| Open descriptors, the most |  | 127 |
- before, run 1: {NOT_MEASURED}.""",
    # A run of 30 minutes on the clock of the self-test (of them 4 on the battery, the fixtures'), the samples of its
    # scenario: the scenario, an emulator or not, the call that fails; what it comes to, the commands it sends but
    # those that only ask (getprop, pidof, dumpsys package, run-as PACKAGE true), in order, and the notes of its record.
    "runs": [
        ("background", True, None, "done", [
            "dumpsys battery unplug", *SCREEN_ON, "input keyevent KEYCODE_HOME", *READING, *SAMPLE * 5, *READING,
            *SCREEN_BACK], [NOT_MEASURED, CHARGER, "the screen went off for 100% of the window: not this scenario"]),
        ("doze", True, None, "done", [
            "dumpsys battery unplug", "input keyevent KEYCODE_HOME", "input keyevent KEYCODE_SLEEP",
            "dumpsys deviceidle force-idle", "dumpsys deviceidle enable deep", "dumpsys deviceidle force-idle",
            *READING, *READING, "dumpsys deviceidle get deep", "dumpsys deviceidle unforce",
            "dumpsys deviceidle disable deep", "input keyevent KEYCODE_WAKEUP", "dumpsys battery reset"],
         [NOT_MEASURED, CHARGER, "Doze (deep) was IDLE at 1 of 1 looks, the last one at the end"]),
        ("bad-network", True, None, "done", [
            "dumpsys battery unplug", *SCREEN_ON, "emu network delay gprs", "emu network speed edge", *READING,
            *SAMPLE * 5, *READING, "emu network delay none", "emu network speed full", *SCREEN_BACK],
         [NOT_MEASURED, CHARGER, "the screen went off for 100% of the window: not this scenario"]),
        ("bad-network", False, None, "refused: bad-network is for an emulator only", [], None),
        ("background", True, "dumpsys alarm#2", "refused: adb shell dumpsys alarm: dumpsys alarm: failed", [
            "dumpsys battery unplug", *SCREEN_ON, "input keyevent KEYCODE_HOME", *READING, *SAMPLE * 5,
            *READING[:2], *SCREEN_BACK], None),
        # Gone at the second sample, then back: four samples.
        ("background", True, f"pidof {PACKAGE}#3", "done", [
            "dumpsys battery unplug", *SCREEN_ON, "input keyevent KEYCODE_HOME", *READING, *SAMPLE * 4, *READING,
            *SCREEN_BACK], [NOT_MEASURED, CHARGER, "the screen went off for 100% of the window: not this scenario",
                            "Khandaq was not running at 1 of the samples"]),
        # Gone at the end.
        ("background", True, f"pidof {PACKAGE}#7", "refused: Khandaq is not running at the end of the window: its "
                                                   "process is gone, so the run counts nothing", [
            "dumpsys battery unplug", *SCREEN_ON, "input keyevent KEYCODE_HOME", *READING, *SAMPLE * 5, *SCREEN_BACK],
         None),
    ],
}


class FixturePhone(Phone):
    """A phone for the self-test: it answers each reading with its fixture (the first time -start, then -end), writes
    each command down in .commands, and fails the call named "COMMAND#N" (its Nth time)."""

    def __init__(self, emulator: bool, pid: int, fail=None):
        super().__init__([], None)
        self.emulator, self.pid, self.fail, self.commands = emulator, pid, fail, []

    def call(self, *words: str, limit: int = 120) -> subprocess.CompletedProcess:
        command = " ".join(words[1:]) if words[:1] == ("shell",) else " ".join(words)
        self.commands.append(command)
        turn = self.commands.count(command)
        if self.fail == f"{command}#{turn}":
            return subprocess.CompletedProcess(words, 1, b"", f"{command}: failed\n".encode())
        readings = {f"dumpsys batterystats -c {PACKAGE}": "checkin", "dumpsys alarm": "alarm",
                    f"run-as {PACKAGE} ls /proc/{self.pid}/fd; echo rc=$?": "fd",
                    f"cat /proc/{self.pid}/stat; echo @status; cat /proc/{self.pid}/status": "proc"}
        answers = {"devices": "List of devices attached\nfixtures\tdevice\n\n",
                   "getprop ro.boot.qemu": "1\n" if self.emulator else "\n", "getprop ro.build.version.sdk": "33\n",
                   f"pidof {PACKAGE}": f"{self.pid}\n", "settings get system screen_off_timeout": "60000\n",
                   "dumpsys deviceidle get deep": "IDLE\n",
                   "dumpsys deviceidle enable deep": "Deep idle mode enabled\n",
                   "dumpsys deviceidle force-idle": "Now forced in to deep idle mode\n"
                   if "dumpsys deviceidle enable deep" in self.commands else "Unable to go deep idle; not enabled\n"}
        if command in readings:
            name = f"{readings[command]}-{'start' if turn == 1 else 'end'}.txt"
            text = (FIXTURES / name).read_text(encoding="utf-8")
        elif command == f"dumpsys package {PACKAGE}":
            text = (FIXTURES / "package.txt").read_text(encoding="utf-8")
        elif command.startswith("emu network "):
            text = "OK\n"
        else:
            text = answers.get(command, "")
        failed = command == "dumpsys deviceidle force-idle" and "Unable" in text
        return subprocess.CompletedProcess(words, 1 if failed else 0, text.encode(), b"")


class FixtureClock:
    """A clock for the self-test: its sleep takes no time."""

    def __init__(self):
        self.now = 0.0

    def monotonic(self) -> float:
        return self.now

    def sleep(self, seconds: float) -> None:
        self.now += seconds


def self_test() -> int:
    """The readings of fixtures/ read as they should be, and what is made of them: the window, its table, and runs
    against a phone that answers with them (FixturePhone). The fixtures are the two readings of a run of doze, 4
    minutes, by this script without root, on an emulator of Android 13 with a debug build of master (6c67fc843) and a
    test profile on the DHT node of the bench alone, 23.12.2026. Cut to: of batterystats the lines vers, bt and gn, the
    uid line of Khandaq, every line of its uid and two of uid 1000; of dumpsys alarm the entries of Khandaq (none) and
    android in Top Alarms and Alarm Stats; dumpsys package to versionCode and versionName; and no spaces at the ends of
    lines."""
    faults = []

    def expect(what: str, wanted, got) -> None:
        if wanted != got:
            faults.append(f"{what}: wanted {wanted!r}, got {got!r}")

    def refused(what: str, words: str, call) -> None:
        try:
            got = call()
        except CannotRun as refusal:
            expect(what, True, words in str(refusal))
        else:
            faults.append(f"{what}: wanted a refusal, got {got!r}")

    def text(name: str) -> str:
        return (FIXTURES / name).read_text(encoding="utf-8")

    for name, wanted in EXPECTED["parse"].items():
        file, _, package = name.partition("/")
        kind, _, when = file.partition("-")
        got = {"checkin": lambda: parse_checkin(text(f"checkin-{when}.txt"), package or PACKAGE),
               "alarm": lambda: parse_alarms(text(f"alarm-{when}.txt"), package or PACKAGE),
               "proc": lambda: parse_proc(text(f"proc-{when}.txt")),
               "fd": lambda: parse_fds(text(f"fd-{when}.txt"))}[kind]()
        if isinstance(wanted, dict) and isinstance(got, dict):
            for key in sorted(set(wanted) | set(got)):
                expect(f"{name}: {key}", wanted.get(key), got.get(key))
        else:
            expect(name, wanted, got)

    # Each field in its place, as Android 13 writes the lines (BatteryStats.dumpCheckinLocked): the emulator wrote
    # none of these (it counts no network, and no wakelock with the screen on), so here they are with numbers each
    # their own.
    checkin = text("checkin-end.txt")
    uid = EXPECTED["parse"]["checkin-end"]["uid"]
    period = re.search(r"^9,0,l,bt,.*$", checkin, re.M).group(0)
    every = re.search(r"^9,0,l,gn,.*$", checkin, re.M).group(0)
    fields = checkin.replace(period, "9,0,l,bt,0,501,502,503,504,1798043537414,506,507,10,3000000,3000000,0").replace(
        every, "9,0,l,gn,601,602,603,604,605,606,607,608,609,610") + "\n".join((
        f"9,{uid},l,nt," + ",".join(str(value) for value in range(101, 123)),
        f"9,{uid},l,awl,201,202",
        f"9,{uid},l,wl,khandaq:test,301,f,302,0,0,0,303,p,304,0,0,0,305,bp,306,0,0,0,307,w,308,0,0,0",
        f"9,{uid},l,wua,*walarm*:test,401")) + "\n"
    read = parse_checkin(fields, PACKAGE)
    expect("each field of bt in its place", {"started_at": 1798043537414, "on_battery_ms": 501,
                                             "awake_on_battery_ms": 502, "screen_off_on_battery_ms": 506},
           read["period"])
    expect("the bytes of gn: mobile and Wi-Fi, in and out", 601 + 602 + 603 + 604, read["network_bytes"])
    expect("each field of nt, awl, wua and pwi in its place", dict(
        NOTHING, cpu_user_ms=1486, cpu_system_ms=778, power_mah=0.0000505, partial_wakelock_ms=201,
        partial_wakelock_background_ms=202, wakeup_alarms=401, mobile_rx_bytes=101, mobile_tx_bytes=102,
        wifi_rx_bytes=103, wifi_tx_bytes=104, mobile_rx_packets=105, mobile_tx_packets=106, wifi_rx_packets=107,
        wifi_tx_packets=108, mobile_active_us=109, mobile_active_count=110, bt_rx_bytes=111, bt_tx_bytes=112,
        mobile_wakeups=113, wifi_wakeups=114), read["counters"])
    expect("each field of wl in its place", {"khandaq:test": {"partial_ms": 303, "partial_count": 304,
                                                              "full_ms": 301, "window_ms": 307}}, read["wakelocks"])
    expect("the tag of wua", {"*walarm*:test": 401}, read["wakeup_alarms"])

    # Lines and parts of others are not ours.
    expect("the fixtures hold lines of uid 1000 too, which count for nothing here", True,
           re.search(r"^9,1000,l,cpu,", checkin, re.M) is not None)
    expect("the uid of another package is not taken", None,
           parse_checkin(checkin.replace(f",{PACKAGE}\n", ",org.example.other\n"), PACKAGE)["uid"])
    refused("a package Android does not know", "does not know", lambda: parse_checkin("Unknown package: x\n", PACKAGE))
    refused("no line bt", "no line bt", lambda: parse_checkin(checkin.replace(",l,bt,", ",l,xx,"), PACKAGE))
    alarms = text("alarm-end.txt")
    planted = "  1000:android +1s running, 99 wakeups:\n    +1s 7 wakes 7 alarms, last -1s:\n      *alarm*:planted"
    expect("Top Alarms counts nothing", parse_alarms(alarms, "android"),
           parse_alarms(alarms.replace("Top Alarms:", "Top Alarms:\n" + planted), "android"))
    refused("no part Alarm Stats", "no part Alarm Stats", lambda: parse_alarms("Top Alarms:\n", PACKAGE))
    expect("a package in no part has no alarms", {"wakeups": 0, "tags": {}}, parse_alarms(alarms, "org.example.none"))
    block = alarms.split("Alarm Stats:\n", 1)[1].split("\n\n", 1)[0]
    expect("what follows the part Alarm Stats is not read", parse_alarms(alarms, "android"),
           parse_alarms(alarms.rstrip("\n") + "\n\n" + block + "\n", "android"))
    expect("the package after ours is not ours", parse_alarms(alarms, PACKAGE),
           parse_alarms(alarms.replace("Alarm Stats:\n", f"Alarm Stats:\n  u0a999:{PACKAGE} +1s running, 0 wakeups:\n"),
                        PACKAGE))
    stat = text("proc-end.txt")
    named = re.sub(r"\(([^)]*)\)", "(a (b) c) d)", stat, count=1)
    expect("a process whose name has spaces and brackets", parse_proc(stat), parse_proc(named))
    refused("a process that is gone", "the process is gone", lambda: parse_proc("@status\n"))
    expect("run-as refused", None, parse_fds("run-as: package not debuggable: x\nrc=1\n"))

    # The window, from the two readings.
    seconds = EXPECTED["seconds"]
    start, end = ({"checkin": parse_checkin(text(f"checkin-{when}.txt"), PACKAGE),
                   "alarms": parse_alarms(text(f"alarm-{when}.txt"), PACKAGE),
                   "proc": parse_proc(text(f"proc-{when}.txt")), "fds": parse_fds(text(f"fd-{when}.txt"))}
                  for when in ("start", "end"))
    window = window_of(start, end, [], seconds)
    for part, wanted in EXPECTED["window"].items():
        expect(f"window: {part}", wanted, window[part])
    theirs = [dict(one, alarms=parse_alarms(text(f"alarm-{when}.txt"), "android"))
              for one, when in ((start, "start"), (end, "end"))]
    expect("window: android's alarms", EXPECTED["android alarms"], window_of(*theirs, [], seconds)["alarms"])
    grown = parse_checkin(fields.replace("test,301,f,302,0,0,0,303,p,304,", "test,311,f,312,0,0,0,333,p,344,")
                          .replace("test,401", "test,405"), PACKAGE)
    held = window_of(dict(start, checkin=read), dict(end, checkin=grown), [], seconds)["battery"]
    expect("window: a wakelock and a wakeup alarm, the end less the start",
           ({"khandaq:test": {"partial_ms": 30, "partial_count": 40, "full_ms": 10, "window_ms": 0}},
            {"*walarm*:test": 4}), (held["wakelocks"], held["wakeup_alarm_tags"]))
    later = json.loads(json.dumps(end))
    later["checkin"]["period"]["started_at"] += 1
    expect("counting begun again between the readings", None, window_of(start, later, [], seconds)["battery"])
    expect("on a charger half the window", True,
           any("on its charger" in note for note in window_of(start, end, [], seconds * 2)["notes"]))
    again = json.loads(json.dumps(end))
    again["proc"]["started"] += 1
    restarted = window_of(start, again, [], seconds)["proc"]
    expect("a process started again: its own CPU", (1, again["proc"]["cpu_s"]),
           (restarted["restarts"], restarted["cpu_s"]))
    middle = {"proc": dict(start["proc"], cpu_s=start["proc"]["cpu_s"] + 1.5, threads=start["proc"]["threads"] + 50),
              "fds": None}
    sampled = window_of(start, again, [middle], seconds)["proc"]
    expect("a process started again after a sample", round(1.5 + again["proc"]["cpu_s"], 2), sampled["cpu_s"])
    expect("the most threads of the samples", start["proc"]["threads"] + 50, sampled["threads"]["max"])
    fewer = json.loads(json.dumps(start))
    fewer["alarms"]["wakeups"] = end["alarms"]["wakeups"] + 1
    expect("alarm counts that went down", None, window_of(fewer, end, [], seconds)["alarms"])

    # The table: one run, then two labels.
    record = {"label": "before", "scenario": "doze", "window": window, "phone": "Android API 33, an emulator",
              "app": "0.2.119 (11020)"}
    expect("the table", EXPECTED["table"].splitlines(), table([record]).splitlines())
    double = json.loads(json.dumps(record))
    double["label"] = "after"
    double["window"]["proc"]["cpu_s"] *= 2
    cpu = row_value(record, "proc", "cpu_s", "clock")
    line = next(one for one in table([record, double]).splitlines() if one.startswith("| CPU of the process"))
    expect("two labels: before, after, the difference", f"| CPU of the process (/proc) | s an hour | {number(cpu)} | "
           f"{number(2 * cpu)} | {number(cpu)} (+100.0 %) |", line)
    refused("three labels", "one or two", lambda: table([record, double, dict(double, label="third")]))
    runs = []
    for label, cpu_s in (("A", 1.0), ("B", 2.0), ("B", 2.0), ("A", 3.0)):
        one = json.loads(json.dumps(record))
        one["label"] = label
        one["window"]["seconds"], one["window"]["proc"]["cpu_s"] = 3600.0, cpu_s
        runs.append(one)
    line = next(one for one in table(runs).splitlines() if one.startswith("| CPU of the process"))
    expect("A B B A: each label's mean", "| CPU of the process (/proc) | s an hour | 2 | 2 | 0 (+0.0 %) |", line)
    longer = json.loads(json.dumps(record))
    longer["window"]["seconds"] *= 2
    for name, _, source, key, per in ROWS:
        now, then = row_value(record, source, key, per), row_value(longer, source, key, per)
        expect(f"the row {name} when the window's clock is twice as long",
               None if now is None else round(now / 2 if per == "clock" else now, 6),
               None if then is None else round(then, 6))
    radio = json.loads(json.dumps(record))
    radio["window"]["battery"].update(mobile_active_us=1_800_000, on_battery_s=360.0)
    expect("the radio's microseconds: 1.8 s in 6 minutes is 18 s an hour", 18.0,
           round(row_value(radio, "battery", "mobile_active_us", "battery"), 6))
    refused("two scenarios", "different scenarios", lambda: table([record, dict(double, scenario="background")]))

    # A run against a phone that answers with the fixtures.
    with tempfile.TemporaryDirectory() as folder:
        for scenario, emulator, fail, wanted, commands, notes in EXPECTED["runs"]:
            phone = FixturePhone(emulator, start["proc"]["pid"], fail)
            args = argparse.Namespace(serial=None, package=PACKAGE, scenario=scenario, minutes=30, settle=0,
                                      sample=None, emu_delay="gprs", emu_speed="edge", raw=None, label=None,
                                      out=str(Path(folder) / "run.json"))
            record = None
            try:
                with contextlib.redirect_stdout(io.StringIO()):
                    run(args, phone, FixtureClock())
                outcome = "done"
                record = json.loads((Path(folder) / "run.json").read_text(encoding="utf-8"))
                (Path(folder) / "run.json").unlink()
            except CannotRun as refusal:
                outcome = f"refused: {refusal}"
            asks = ("getprop", "devices", "pidof", "dumpsys package", f"run-as {PACKAGE} true")
            done = [line for line in phone.commands if not line.startswith(asks)]
            what = f"a run of {scenario}{', failing at ' + fail if fail else ''}"
            expect(what, (wanted, commands), (outcome, done))
            if record:
                expect(f"{what}: its record",
                       ("0.2.119", scenario, 30, 1800.0, window["battery"]["cpu_user_ms"], notes),
                       (record["label"], record["scenario"], record["minutes"], record["window"]["seconds"],
                        record["window"]["battery"]["cpu_user_ms"], record["window"]["notes"]))
    print("\n".join(faults) if faults else "phone_power: the fixtures read as they should, and the window, the table "
          f"and {len(EXPECTED['runs'])} runs against a phone of fixtures are as they should be")
    return 1 if faults else 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.add_argument("--self-test", action="store_true")
    commands = parser.add_subparsers(dest="command")
    one = commands.add_parser("run", help="measure one window of a scenario")
    one.add_argument("--scenario", choices=sorted(SCENARIOS), required=True)
    one.add_argument("--minutes", type=float, required=True)
    one.add_argument("--out", required=True, help="the JSON of the run")
    one.add_argument("--label", help="the build or the change measured (default: the app's version)")
    one.add_argument("--package", default=PACKAGE)
    one.add_argument("--serial", help="adb's serial of the phone, when more than one is attached")
    one.add_argument("--adb", help="the adb to use")
    one.add_argument("--settle", type=float, default=30, help="seconds between the steps and the first reading")
    one.add_argument("--sample", type=float, help="seconds between samples of /proc (0: none)")
    one.add_argument("--emu-delay", default="gprs", help="bad-network: adb emu network delay")
    one.add_argument("--emu-speed", default="edge", help="bad-network: adb emu network speed")
    one.add_argument("--raw", help="a folder for the command outputs as they came")
    show = commands.add_parser("table", help="the table of one run, or of the runs of two labels")
    show.add_argument("runs", nargs="+")
    args = parser.parse_args()
    if args.self_test:
        return self_test()
    try:
        if args.command == "run":
            return run(args)
        if args.command == "table":
            print(table([json.loads(Path(path).read_text(encoding="utf-8")) for path in args.runs]))
            return 0
    except CannotRun as refusal:
        print(f"phone_power: {refusal}", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("phone_power: stopped; the phone was told the truth about its charger again", file=sys.stderr)
        return 1
    parser.print_help()
    return 2


if __name__ == "__main__":
    sys.exit(main())
