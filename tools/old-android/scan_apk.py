#!/usr/bin/env python3
"""What an APK takes from Android that the oldest phone it installs on has not got.

KHANDAQ (21.12.2026). From 0.2.100 to 0.2.114 a chat with a file under way closed the app on every Android below 14
(#1903): a row of the chat implemented an interface Android has from 14 on, and nothing asked for the version before one
was made. No phone it was tried on was old enough to show it, and lint's NewApi, which sees it in the sources, stopped
nothing.
The APK says it plainly, so this reads the APK, the libraries with it, before a release goes out:

    python3 tools/old-android/scan_apk.py khandaq.apk [--api-versions FILE] [--min-sdk N] [--known FILE]
    python3 tools/old-android/scan_apk.py --self-test

For each class, method and field of Android newer than the minSdkVersion of the APK's manifest it works out the lowest
API level the code that uses it is reached at:

  * inside a method from the comparisons with Build.VERSION.SDK_INT, and from what a method that returns a boolean, or a
    static final boolean, says of it;
  * between methods from the lowest level any caller reaches them at. A method of an object is reached at the level such
    objects are made at, and one the system calls at the level the system has it from. Nothing calls a method of ours:
    the native libraries may, at any level. Nothing calls a static method of a library: it is dead;
  * a class with a parent (its superclass or an interface) newer than the phone cannot be loaded, so whatever makes one,
    or casts to it, uses that parent;
  * what stands under a catch of NoSuchMethodError or of another LinkageError is guarded by it.

It does not see reflection by name, resources and the manifest (lint has those), nor an object of Android handed on as
an interface it implements only later.

Exit 0: nothing, or only what stands in known.json with its reason. Exit 1: something new, each with the way the code is
reached. Exit 2: the scan could not look (no such file, no dex, an API list older than what the APK was compiled
against, or nothing newer than minSdkVersion in the whole APK, which no build of ours is).

The API list is data/api-versions.xml of the Android SDK: of the newest platform under ANDROID_HOME, ANDROID_SDK_ROOT or
~/Library/Android/sdk, unless --api-versions names one. No other tool of the SDK is needed.
"""
from __future__ import annotations

import argparse
import contextlib
import hashlib
import io
import json
import os
import re
import struct
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile
from collections import defaultdict, deque
from pathlib import Path
from typing import NamedTuple

HERE = Path(__file__).resolve().parent
KNOWN = HERE / "known.json"
CASES = HERE / "cases"
DIGEST = "cases.sha256"
OURS = ("com/zoffcc/", "org/khandaq/")
SDK_INT = ("android/os/Build$VERSION", "SDK_INT")
# Who catches one of these knows that the phone may not have what the call names.
LINKAGE = {"java/lang/" + name for name in (
    "LinkageError", "IncompatibleClassChangeError", "NoClassDefFoundError", "NoSuchFieldError", "NoSuchMethodError")}
# Their methods come from AbstractStringBuilder, which is not public, so the API list does not name them.
FROM_A_HIDDEN_PARENT = {"java/lang/StringBuilder", "java/lang/StringBuffer"}
NEVER = 10 ** 6


class CannotScan(Exception):
    """The APK or the API list is not one this can read: no answer, which is not a yes."""


# ---- the API list ----

class Api:
    """Since when Android has each class, method and field."""

    def __init__(self, path: Path) -> None:
        self.since: dict[str, int] = {}
        self.parents: dict[str, list[tuple[str, int]]] = {}
        self.members: dict[str, dict[str, int]] = {}
        self.newest = 1
        self.cache: dict[tuple[str, str], int | None] = {}
        try:
            root = ET.parse(path).getroot()
        except (OSError, ET.ParseError) as exc:
            raise CannotScan(f"{path}: {exc}") from exc
        for node in root.iter("sdk"):  # an extension, by the Android it extends; Ad Services count from 1000000
            level = int(node.get("id"))
            self.newest = max(self.newest, level if level < 1000 else 1)
        for node in root.iter("class"):
            name = node.get("name")
            since = self.level(node, 1)
            members, parents = {}, []
            for kid in node:
                level = self.level(kid, since)
                self.newest = max(self.newest, level)
                if kid.tag in ("extends", "implements"):
                    parents.append((kid.get("name"), level))
                elif kid.tag in ("method", "field"):
                    members[kid.get("name")] = level
            self.since[name], self.members[name], self.parents[name] = since, members, parents
        if not self.since:
            raise CannotScan(f"{path}: names no class")

    @staticmethod
    def level(node: ET.Element, inherited: int) -> int:
        since = node.get("since")
        return inherited if since is None else int(float(since))

    def member(self, owner: str, key: str) -> int | None:
        """The level a class has a method (name and signature) or a field (name) from, its own or a parent's."""
        asked = (owner, key)
        if asked not in self.cache:
            self.cache[asked] = None
            found = []
            if key in self.members.get(owner, ()):
                found.append(max(self.members[owner][key], self.since[owner]))
            for parent, since in self.parents.get(owner, ()):
                level = self.member(parent, key)
                if level is not None:
                    found.append(max(level, since))
            self.cache[asked] = min(found) if found else None
        return self.cache[asked]


# ---- the dex ----

# How many 16-bit units each instruction takes, by its opcode.
WIDTH = [1] * 256
for _first, _last, _units in (
        (0x02, 0x02, 2), (0x03, 0x03, 3), (0x05, 0x05, 2), (0x06, 0x06, 3), (0x08, 0x08, 2), (0x09, 0x09, 3),
        (0x13, 0x13, 2), (0x14, 0x14, 3), (0x15, 0x16, 2), (0x17, 0x17, 3), (0x18, 0x18, 5), (0x19, 0x1A, 2),
        (0x1B, 0x1B, 3), (0x1C, 0x1C, 2), (0x1F, 0x20, 2), (0x22, 0x23, 2), (0x24, 0x26, 3), (0x29, 0x29, 2),
        (0x2A, 0x2C, 3), (0x2D, 0x3D, 2), (0x44, 0x6D, 2), (0x6E, 0x72, 3), (0x74, 0x78, 3), (0x90, 0xAF, 2),
        (0xD0, 0xE2, 2), (0xFA, 0xFB, 4), (0xFC, 0xFD, 3), (0xFE, 0xFF, 2)):
    for _op in range(_first, _last + 1):
        WIDTH[_op] = _units

# Those that write a long or a double, which takes two registers.
WIDE = {0x04, 0x05, 0x0B, 0x16, 0x17, 0x18, 0x19, 0x45, 0x53, 0x61, 0x7D, 0x7E, 0x80, 0x81, 0x83, 0x86, 0x88, 0x89,
        0x8B, *range(0x9B, 0xA6), *range(0xAB, 0xB0), *range(0xBB, 0xC6), *range(0xCB, 0xD0)}

STATIC, FINAL = 0x8, 0x10
METHOD, FIELD, TYPE = "method", "field", "type"
# What an instruction names, and in which unit.
NAMES = {0x1C: TYPE, 0x1F: TYPE, 0x20: TYPE, 0x22: TYPE, 0x23: TYPE}
NAMES.update({op: FIELD for op in range(0x52, 0x6E)})
NAMES.update({op: METHOD for op in [*range(0x6E, 0x73), *range(0x74, 0x79)]})
NEW_INSTANCE = 0x22
INVOKE_STATIC = (0x71, 0x77)
# Lands on the method of the object's own class: virtual and interface.
INVOKE_VIRTUAL = (0x6E, 0x72, 0x74, 0x78)


class Method:
    __slots__ = ("owner", "name", "key", "access", "units", "tries", "sites", "says", "level", "reached", "by")

    def __init__(self, owner: str, name: str, key: str, access: int) -> None:
        self.owner, self.name, self.key, self.access = owner, name, key, access
        self.units: tuple[int, ...] = ()
        self.tries: list[tuple[int, int, list[tuple[str | None, int]]]] = []
        # (level there, opcode, class, member or None) of all it names
        self.sites: list[tuple[int, int, str, str | None]] = []
        # the lowest level it can return true at, and false
        self.says: tuple[int, int] | None = None
        self.level = self.reached = NEVER
        self.by: Method | None = None


class Klass:
    __slots__ = ("name", "parents", "access", "methods", "finals")

    def __init__(self, name: str, parents: list[str], access: int) -> None:
        self.name, self.parents, self.access = name, parents, access
        self.methods: dict[str, Method] = {}
        self.finals: set[str] = set()


class Dex:
    """The classes of a classes*.dex (https://source.android.com/docs/core/runtime/dex-format)."""

    def __init__(self, data: bytes, name: str) -> None:
        if not re.match(rb"dex\n0\d\d\0", data):
            raise CannotScan(f"{name}: not a dex")
        self.data = data
        head = struct.unpack_from("<20I", data, 0x20)
        if head[2] != 0x12345678:
            raise CannotScan(f"{name}: a dex with the bytes the other way round")
        strings, types, protos, fields, methods, classes = (head[i:i + 2] for i in range(6, 18, 2))
        self.string_at = struct.unpack_from(f"<{strings[0]}I", data, strings[1])
        self.strings: dict[int, str] = {}
        descriptors = [self.string(i) for i in struct.unpack_from(f"<{types[0]}I", data, types[1])]
        self.descriptors = descriptors
        # The class of a type, that of its elements for an array, "" for a primitive one.
        self.types = [self.class_of(one) for one in descriptors]
        signatures = []
        for i in range(protos[0]):
            _, returns, parameters = struct.unpack_from("<3I", data, protos[1] + 12 * i)
            signatures.append("(%s)%s" % ("".join(descriptors[t] for t in self.type_list(parameters)),
                                          descriptors[returns]))
        self.fields = []
        for i in range(fields[0]):
            owner, _, word = struct.unpack_from("<2HI", data, fields[1] + 8 * i)
            self.fields.append((self.types[owner], self.string(word)))
        self.methods = []
        for i in range(methods[0]):
            owner, proto, word = struct.unpack_from("<2HI", data, methods[1] + 8 * i)
            called = self.string(word)
            self.methods.append((self.types[owner], called + signatures[proto], called))
        self.classes = [self.read_class(struct.unpack_from("<8I", data, classes[1] + 32 * i))
                        for i in range(classes[0])]

    @staticmethod
    def class_of(descriptor: str) -> str:
        element = descriptor.lstrip("[")
        return element[1:-1] if element[0] == "L" else ""

    def string(self, index: int) -> str:
        if index not in self.strings:
            _, start = self.uleb(self.string_at[index])
            self.strings[index] = self.data[start:self.data.index(b"\0", start)].decode("utf-8", "replace")
        return self.strings[index]

    def uleb(self, at: int) -> tuple[int, int]:
        value = shift = 0
        while True:
            byte = self.data[at]
            at += 1
            value |= (byte & 0x7F) << shift
            if byte < 0x80:
                return value, at
            shift += 7

    def sleb(self, at: int) -> tuple[int, int]:
        value, end = self.uleb(at)
        bits = 7 * (end - at)
        return (value - (1 << bits) if value >> (bits - 1) else value), end

    def type_list(self, at: int) -> tuple[int, ...]:
        if at == 0:
            return ()
        count, = struct.unpack_from("<I", self.data, at)
        return struct.unpack_from(f"<{count}H", self.data, at + 4)

    def read_class(self, item: tuple[int, ...]) -> Klass:
        own, access, parent, interfaces, _, _, at, _ = item
        parents = [] if parent == 0xFFFFFFFF else [self.types[parent]]
        parents += [self.types[t] for t in self.type_list(interfaces)]
        klass = Klass(self.types[own], parents, access)
        if at == 0:
            return klass
        counts = []
        for _ in range(4):
            count, at = self.uleb(at)
            counts.append(count)
        for kind in (0, 1):
            index = 0
            for _ in range(counts[kind]):
                step, at = self.uleb(at)
                flags, at = self.uleb(at)
                index += step
                if kind == 0 and flags & FINAL:
                    klass.finals.add(self.fields[index][1])
        for kind in (2, 3):
            index = 0
            for _ in range(counts[kind]):
                step, at = self.uleb(at)
                flags, at = self.uleb(at)
                code, at = self.uleb(at)
                index += step
                _, key, called = self.methods[index]
                method = Method(klass.name, called, key, flags)
                klass.methods[key] = method
                if code:
                    self.read_code(method, code)
        return klass

    def read_code(self, method: Method, at: int) -> None:
        tries, = struct.unpack_from("<H", self.data, at + 6)
        size, = struct.unpack_from("<I", self.data, at + 12)
        method.units = units = struct.unpack_from(f"<{size}H", self.data, at + 16)
        pc, sites = 0, []
        while pc < size:
            unit = units[pc]
            op = unit & 0xFF
            kind = NAMES.get(op)
            if kind is not None:
                sites.append((pc, op, kind))
            elif unit > 0xFF and op == 0:
                pc += self.payload(units, pc)
                continue
            pc += WIDTH[op]
        for pc, op, kind in sites:
            index = units[pc + 1]
            if kind is METHOD:
                owner, member, _ = self.methods[index]
            elif kind is FIELD:
                owner, member = self.fields[index]
            else:
                owner, member = self.types[index], None
            if owner:
                method.sites.append((pc, op, owner, member))
        at += 16 + 2 * size + (2 if tries and size % 2 else 0)
        handlers = at + 8 * tries
        for i in range(tries):
            start, count, where = struct.unpack_from("<I2H", self.data, at + 8 * i)
            method.tries.append((start, start + count, self.read_handlers(handlers + where)))

    @staticmethod
    def payload(units: tuple[int, ...], pc: int) -> int:
        """The units of the table of a switch or of an array, which stands among the instructions."""
        count = units[pc + 1]
        if units[pc] == 0x0100:
            return 4 + 2 * count
        if units[pc] == 0x0200:
            return 2 + 4 * count
        return 4 + ((units[pc + 2] | units[pc + 3] << 16) * count + 1) // 2

    def read_handlers(self, at: int) -> list[tuple[str | None, int]]:
        count, at = self.sleb(at)
        found: list[tuple[str | None, int]] = []
        for _ in range(abs(count)):
            kind, at = self.uleb(at)
            to, at = self.uleb(at)
            found.append((self.types[kind], to))
        if count <= 0:
            to, at = self.uleb(at)
            found.append((None, to))
        return found


def signed(value: int, bits: int) -> int:
    return value - (1 << bits) if value >> (bits - 1) else value


# ---- inside a method ----
#
# What a register holds, as far as it says something of the version: ("c", number), ("sdk",) for SDK_INT itself, or
# ("b", true, false), a boolean with the lowest level it can be true at and the lowest it can be false at.

SDK = ("sdk",)


def says(value: tuple | None, low: int) -> tuple[int, int]:
    if value is not None:
        if value[0] == "c":
            return (low, NEVER) if value[1] else (NEVER, low)
        if value[0] == "b":
            return max(low, value[1]), max(low, value[2])
    return low, low


def join(a: tuple | None, b: tuple) -> tuple:
    """The state where two ways meet: the lower level, and of each register what both ways agree on."""
    if a is None or a == b:
        return b
    low = min(a[0], b[0])
    registers = {}
    for one in a[1].keys() | b[1].keys():
        x, y = a[1].get(one), b[1].get(one)
        if x == y:
            registers[one] = x
        elif x != SDK and y != SDK:
            true, false = map(min, says(x, a[0]), says(y, b[0]))
            if true > low or false > low:
                registers[one] = ("b", true, false)
    return low, registers


# `if-op SDK_INT, n`: the lowest level on the jump and on the way on.
COMPARED = {
    0x32: lambda n: (n, 0), 0x33: lambda n: (0, n),            # eq, ne
    0x34: lambda n: (0, n), 0x35: lambda n: (n, 0),            # lt, ge
    0x36: lambda n: (n + 1, 0), 0x37: lambda n: (0, n + 1)}    # gt, le
MIRRORED = {0x32: 0x32, 0x33: 0x33, 0x34: 0x36, 0x35: 0x37, 0x36: 0x34, 0x37: 0x35}


class Reader:
    """Reads the methods that ask for the version: the level of each instruction, and what the method says."""

    def __init__(self, program: "Program") -> None:
        self.program = program

    def read(self, method: Method, dex: Dex) -> dict[int, tuple]:
        units = method.units
        states: dict[int, tuple] = {0: (self.program.oldest, {})}
        work = [0]
        returns = {}
        while work:
            pc = work.pop()
            low, registers = states[pc]
            unit = units[pc]
            op = unit & 0xFF
            after = pc + WIDTH[op]
            ways = [(after, low)]
            out = registers
            if op in (0x01, 0x07):  # move
                out = self.set(registers, unit >> 8 & 0xF, registers.get(unit >> 12))
            elif op in (0x02, 0x08):
                out = self.set(registers, unit >> 8, registers.get(units[pc + 1]))
            elif op in (0x03, 0x09):
                out = self.set(registers, units[pc + 1], registers.get(units[pc + 2]))
            elif op == 0x06:  # move-wide/16
                out = self.set(self.set(registers, units[pc + 1], None), units[pc + 1] + 1, None)
            elif op == 0x12:  # const/4
                out = self.set(registers, unit >> 8 & 0xF, ("c", signed(unit >> 12, 4)))
            elif op == 0x13:  # const/16
                out = self.set(registers, unit >> 8, ("c", signed(units[pc + 1], 16)))
            elif op == 0x14:  # const
                out = self.set(registers, unit >> 8, ("c", signed(units[pc + 1] | units[pc + 2] << 16, 32)))
            elif op in (0x60, 0x63):  # sget, sget-boolean
                out = self.set(registers, unit >> 8, self.program.field_says(*dex.fields[units[pc + 1]]))
            elif op == 0x0A:  # move-result
                out = self.set(registers, unit >> 8, self.called(units, pc, dex, states))
            elif op == 0xDF and units[pc + 1] >> 8 == 1:  # xor-int/lit8 1, a boolean the other way round
                value = registers.get(units[pc + 1] & 0xFF)
                out = self.set(registers, unit >> 8,
                               ("b", *reversed(says(value, low))) if value and value != SDK else None)
            elif op in (0x0F, 0x0E, 0x10, 0x11, 0x27):  # return, throw
                if op == 0x0F:
                    returns[pc] = unit >> 8
                ways = []
            elif op == 0x28:  # goto
                ways = [(pc + signed(unit >> 8, 8), low)]
            elif op == 0x29:
                ways = [(pc + signed(units[pc + 1], 16), low)]
            elif op == 0x2A:
                ways = [(pc + signed(units[pc + 1] | units[pc + 2] << 16, 32), low)]
            elif op in (0x2B, 0x2C):  # packed-switch, sparse-switch
                ways += [(to, low) for to in self.switch(units, pc)]
            elif 0x32 <= op <= 0x37:
                jump, on = self.compared(op, registers.get(unit >> 8 & 0xF), registers.get(unit >> 12))
                ways = [(after, max(low, on)), (pc + signed(units[pc + 1], 16), max(low, jump))]
            elif 0x38 <= op <= 0x3D:
                value = registers.get(unit >> 8)
                on = jump = low
                if op <= 0x39 and value != SDK:
                    true, false = says(value, low)
                    jump, on = (false, true) if op == 0x38 else (true, false)
                ways = [(to, level) for to, level in ((after, on), (pc + signed(units[pc + 1], 16), jump))
                        if level < NEVER]
            else:
                out = self.written(registers, op, unit)
            for start, end, handlers in method.tries:
                if start <= pc < end:
                    for _, to in handlers:
                        self.flow(states, work, to, (low, registers))
            for to, level in ways:
                self.flow(states, work, to, (level, out))
        if method.key.endswith(")Z") and returns:
            pairs = [says(states[pc][1].get(register), states[pc][0]) for pc, register in returns.items()]
            true, false = min(p[0] for p in pairs), min(p[1] for p in pairs)
            if max(true, false) > self.program.oldest:
                method.says = (true, false)
        return states

    @staticmethod
    def flow(states: dict[int, tuple], work: list[int], to: int, state: tuple) -> None:
        met = join(states.get(to), state)
        if met != states.get(to):
            states[to] = met
            work.append(to)

    @staticmethod
    def set(registers: dict, one: int, value: tuple | None) -> dict:
        if registers.get(one) == value:
            return registers
        registers = dict(registers)
        if value is None:
            del registers[one]
        else:
            registers[one] = value
        return registers

    @staticmethod
    def written(registers: dict, op: int, unit: int) -> dict:
        """What is known after an instruction that puts something else into its first register."""
        if not registers:
            return registers
        if op in (0x04, 0x20, 0x21, 0x23) or 0x52 <= op <= 0x58 or 0x7B <= op <= 0x8F or 0xB0 <= op <= 0xD7:
            first = unit >> 8 & 0xF
        elif op in (0x05, 0x0B, 0x0C, 0x0D, 0x22) or 0x15 <= op <= 0x1C or 0x2D <= op <= 0x31 \
                or 0x44 <= op <= 0x4A or 0x60 <= op <= 0x66 or 0x90 <= op <= 0xAF or 0xD8 <= op <= 0xE2 or op >= 0xFE:
            first = unit >> 8
        else:
            return registers
        last = first + 1 if op in WIDE else first
        return {one: value for one, value in registers.items() if not first <= one <= last}

    @staticmethod
    def switch(units: tuple[int, ...], pc: int) -> list[int]:
        table = pc + signed(units[pc + 1] | units[pc + 2] << 16, 32)
        count = units[table + 1]
        first = table + (4 if units[table] == 0x0100 else 2 + 2 * count)
        return [pc + signed(units[first + 2 * i] | units[first + 2 * i + 1] << 16, 32) for i in range(count)]

    @staticmethod
    def compared(op: int, a: tuple | None, b: tuple | None) -> tuple[int, int]:
        if a == SDK and b and b[0] == "c":
            return COMPARED[op](b[1])
        if b == SDK and a and a[0] == "c":
            return COMPARED[MIRRORED[op]](a[1])
        return 0, 0

    def called(self, units: tuple[int, ...], pc: int, dex: Dex, states: dict[int, tuple]) -> tuple | None:
        """What the call before a move-result says of the version."""
        before = pc - 3
        if before in states and units[before] & 0xFF in NAMES and NAMES[units[before] & 0xFF] is METHOD:
            owner, key, _ = dex.methods[units[before + 1]]
            return self.program.method_says(owner, key)
        return None


# ---- the whole program ----

class Use(NamedTuple):
    method: Method
    level: int  # the lowest it is reached at, NEVER for code nothing reaches
    need: int  # since when Android has it, NEVER for what the API list does not name
    what: str
    through: str | None  # the class of the APK that cannot be loaded without it

    def is_open(self) -> bool:
        return self.level < min(self.need, NEVER)


class Program:
    def __init__(self, api: Api, dexes: list[Dex], oldest: int, asked: tuple[str, str] = SDK_INT) -> None:
        self.api, self.oldest, self.asked = api, oldest, asked
        self.classes: dict[str, Klass] = {}
        self.dex_of: dict[str, Dex] = {}
        self.stubs = 0
        for dex in dexes:
            for klass in dex.classes:
                if klass.name in api.since:
                    # R8 puts an empty one of some newer classes into the APK. An older phone finds it there, but it
                    # throws NoClassDefFoundError as soon as it is needed, so what it says of the API is nothing.
                    self.stubs += 1
                elif klass.name not in self.classes:
                    self.classes[klass.name] = klass
                    self.dex_of[klass.name] = dex
        self.methods = [m for klass in self.classes.values() for m in klass.methods.values()]
        self.children = defaultdict(set)
        for klass in self.classes.values():
            for parent in klass.parents:
                self.children[parent].add(klass.name)
        self.found: dict[tuple[str, str], tuple] = {}
        self.needs: dict[str, tuple[int, str]] = {}
        self.families: dict[str, set[str]] = {}
        self.static_says: dict[tuple[str, str], tuple] = {asked: SDK}
        self.read_versions()
        self.reach()

    # Who is who.

    def family(self, name: str) -> set[str]:
        """The class and all below it."""
        if name not in self.families:
            found, queue = set(), [name]
            while queue:
                one = queue.pop()
                if one not in found:
                    found.add(one)
                    queue.extend(self.children.get(one, ()))
            self.families[name] = found
        return self.families[name]

    def above(self, name: str) -> list[str]:
        """The class and its parents, the nearest first, up to those of Android."""
        found, queue = [], deque([name])
        while queue:
            one = queue.popleft()
            if one not in found:
                found.append(one)
                if one in self.classes:
                    queue.extend(self.classes[one].parents)
        return found

    def find(self, owner: str, key: str) -> tuple[Method | None, str | None]:
        """Where a call or a use of a field lands: on a method of the program, or in a class of Android."""
        asked = (owner, key)
        if asked not in self.found:
            answer = None, None
            for one in self.above(owner):
                if one in self.classes:
                    if key in self.classes[one].methods:
                        answer = self.classes[one].methods[key], None
                        break
                elif self.api.member(one, key) is not None:
                    answer = None, one
                    break
            self.found[asked] = answer
        return self.found[asked]

    def need(self, name: str) -> tuple[int, str]:
        """The level a class can be loaded from, and the class of Android that asks for it."""
        if name not in self.needs:
            self.needs[name] = (0, name)
            if name in self.classes:
                best = max((self.need(parent) for parent in self.classes[name].parents), default=(0, name))
            else:
                best = (self.api.since.get(name, 0), name)
            self.needs[name] = best
        return self.needs[name]

    # What says something of the version.

    def field_says(self, owner: str, name: str) -> tuple | None:
        return self.static_says.get((owner, name))

    def method_says(self, owner: str, key: str) -> tuple | None:
        method, _ = self.find(owner, key)
        if method is None or method.says is None:
            return None
        if not method.access & (STATIC | FINAL) and any(
                key in self.classes[one].methods for one in self.family(method.owner) if one != method.owner):
            return None  # another class says something else
        return ("b", *method.says)

    def read_versions(self) -> None:
        """Turns the places in sites from addresses into levels, method by method that asks for the version."""
        asks = defaultdict(set)
        for i, method in enumerate(self.methods):
            for _, op, owner, member in method.sites:
                if member is not None and (op in (0x60, 0x63) or member.endswith(")Z")):
                    asks[owner, member].add(i)
        reader = Reader(self)
        states: dict[int, dict[int, tuple]] = {}
        todo = set(asks[self.asked])
        while todo:
            told = set()
            for i in todo:
                method = self.methods[i]
                before = method.says
                states[i] = reader.read(method, self.dex_of[method.owner])
                if method.says != before:
                    told |= {(owner, method.key) for owner in self.family(method.owner)}
                if method.name == "<clinit>":
                    told |= self.finals_of(method, states[i])
            todo = {i for one in told for i in asks.get(one, ())}
        for i, method in enumerate(self.methods):
            guarded = [(start, end) for start, end, handlers in method.tries
                       if any(kind in LINKAGE for kind, _ in handlers)]
            levels = states.get(i)
            sites = []
            for pc, op, owner, member in method.sites:
                if levels is None:
                    level = self.oldest
                elif pc in levels:
                    level = levels[pc][0]
                else:
                    continue  # no version reaches it
                if any(start <= pc < end for start, end in guarded):
                    level = NEVER
                sites.append((level, op, owner, member))
            method.sites = sites

    def finals_of(self, method: Method, states: dict[int, tuple]) -> set[tuple[str, str]]:
        """The static final fields a class sets to something that says a thing of the version."""
        told = set()
        dex = self.dex_of[method.owner]
        for pc, (low, registers) in states.items():
            unit = method.units[pc]
            if unit & 0xFF in (0x67, 0x6A):  # sput, sput-boolean
                field = dex.fields[method.units[pc + 1]]
                value = registers.get(unit >> 8)
                if field[0] == method.owner and field[1] in self.classes[method.owner].finals and (
                        value == SDK or value and value[0] == "b") and self.static_says.get(field) != value:
                    self.static_says[field] = value
                    told.add(field)
        return told

    # Between methods.

    def reach(self) -> None:
        """The lowest level each method is reached at: from the entries on, until nothing gets lower."""
        calls: dict[Method, list[tuple[Method, int]]] = defaultdict(list)
        makes: dict[Method, list[tuple[str, int]]] = defaultdict(list)
        starts: dict[Method, list[tuple[Method, int]]] = defaultdict(list)
        called, made = set(), set()
        for method in self.methods:
            for low, op, owner, member in method.sites:
                if owner not in self.classes:
                    continue
                if op == NEW_INSTANCE:
                    made.add(owner)
                    makes[method].append((owner, low))
                elif NAMES[op] is METHOD:
                    target, _ = self.find(owner, member)
                    if target is None:
                        continue
                    targets = [target]
                    if op in INVOKE_VIRTUAL:
                        targets += [self.classes[one].methods[member] for one in self.family(target.owner)
                                    if one != target.owner and member in self.classes[one].methods]
                    for one in targets:
                        called.add(one)
                        calls[method].append((one, low))
                if op == NEW_INSTANCE or op in INVOKE_STATIC or 0x60 <= op <= 0x6D:
                    first = self.classes[owner].methods.get("<clinit>()V")
                    if first is not None:
                        called.add(first)
                        starts[method].append((first, low))

        # An object of a class nothing makes by name is made by the system or by reflection, so at any level.
        self.made = {name: NEVER if self.family(name) & made else self.oldest for name in self.classes}
        work: deque[Method] = deque()

        def settle(method: Method, level: int, by: Method | None) -> None:
            method.reached = min(method.reached, level)
            level = max(method.reached, self.need(method.owner)[0])
            if not method.access & STATIC and method.name != "<init>":
                level = max(level, self.made[method.owner])
            if level < method.level:
                method.level, method.by = level, by
                work.append(method)

        for method in self.methods:
            level = self.from_outside(method, method in called)
            if level < NEVER:
                settle(method, level, None)
        while work:
            method = work.popleft()
            for target, low in calls.get(method, ()):
                if max(method.level, low) < target.reached:
                    settle(target, max(method.level, low), method)
            for target, low in starts.get(method, ()):
                if max(method.level, low) < target.reached:
                    settle(target, max(method.level, low), method)
            for name, low in makes.get(method, ()):
                level = max(method.level, low)
                for one in self.above(name):
                    if one in self.classes and level < self.made[one]:
                        self.made[one] = level
                        for own in self.classes[one].methods.values():
                            settle(own, own.reached, method)

    def from_outside(self, method: Method, called: bool) -> int:
        """The level the system, a native library or reflection can call a method at."""
        static = method.access & STATIC
        if not static and not method.name.startswith("<"):
            levels = [self.api.member(parent, method.key) for parent in self.above(method.owner)
                      if parent not in self.classes]
            levels = [level for level in levels if level is not None]
            if levels:
                return max(min(levels), self.oldest)
        if called:
            return NEVER
        return NEVER if static and method.name != "<clinit>" and not method.owner.startswith(OURS) else self.oldest

    # What comes of it.

    def uses(self) -> list[Use]:
        """Each use of something newer than the oldest phone, once for a method."""
        found = []
        for method in self.methods:
            met = {}
            for low, op, owner, member in method.sites:
                need, what = self.need(owner)
                through = owner if owner in self.classes and need else None
                if member is not None:
                    _, where = self.find(owner, member)
                    if where is not None:
                        since = self.api.member(where, member)
                        if since > need:
                            need, what, through = since, f"{where}.{member}", None
                    elif owner in self.api.since and owner not in FROM_A_HIDDEN_PARENT:
                        need, what, through = NEVER, f"{owner}.{member}", None
                if need > self.oldest:
                    level = max(method.level, low)
                    if (what, through) not in met or level < met[what, through][0]:
                        met[what, through] = (level, need)
            found += [Use(method, level, need, what, through) for (what, through), (level, need) in met.items()]
        return found


# ---- the APK ----

def manifest_levels(data: bytes) -> tuple[int, int]:
    """minSdkVersion of uses-sdk and compileSdkVersion of the manifest, from the binary AndroidManifest.xml."""
    wanted = {0x0101020C: "min", 0x01010572: "compile"}
    kind, head, size = struct.unpack_from("<2HI", data, 0)
    if kind != 0x0003 or size > len(data):
        raise CannotScan("AndroidManifest.xml: not a binary manifest")
    at, ids, found = head, (), {}
    while at < size:
        kind, head, length = struct.unpack_from("<2HI", data, at)
        if length < 8:
            break
        if kind == 0x0180:  # the resource ids of the first strings
            ids = struct.unpack_from(f"<{(length - head) // 4}I", data, at + head)
        elif kind == 0x0102:  # the start of an element
            where, each, count = struct.unpack_from("<3H", data, at + head + 8)
            for i in range(count):
                _, name, _, _, _, form, value = struct.unpack_from("<3IHBBi", data, at + head + where + each * i)
                if name < len(ids) and ids[name] in wanted and form == 0x10:
                    found.setdefault(wanted[ids[name]], value)
        at += length
    if "min" not in found:
        raise CannotScan("AndroidManifest.xml: no minSdkVersion")
    return found["min"], found.get("compile", 0)


def api_list(named: str | None) -> Path:
    if named:
        return Path(named)
    for sdk in (os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT"),
                str(Path.home() / "Library" / "Android" / "sdk")):
        found = list((Path(sdk) / "platforms").glob("android-*/data/api-versions.xml")) if sdk else []
        if found:
            return max(found, key=lambda one: [int(n) for n in re.findall(r"\d+", one.parts[-3])])
    raise CannotScan("no platforms/android-*/data/api-versions.xml: set ANDROID_HOME, or give --api-versions")


def open_apk(path: Path, api: Api, oldest: int | None = None, asked: tuple[str, str] = SDK_INT) -> Program:
    try:
        with zipfile.ZipFile(path) as apk:
            names = [n for n in apk.namelist() if re.search(r"(^|/)classes\d*\.dex$", n)]
            compiled = 0
            if oldest is None:
                oldest, compiled = manifest_levels(apk.read("AndroidManifest.xml"))
            dexes = [Dex(apk.read(name), name) for name in names]
    except (OSError, KeyError, zipfile.BadZipFile, struct.error, IndexError) as exc:
        raise CannotScan(f"{path}: {exc}") from exc
    if not dexes:
        raise CannotScan(f"{path}: no classes.dex")
    if compiled > api.newest:
        raise CannotScan(f"{path} is compiled against API {compiled}, the API list ends at {api.newest}")
    return Program(api, dexes, oldest, asked)


# ---- what is known ----

def is_known(entry: dict, use: Use) -> bool:
    """In the class of the entry, in one inside it, or in one R8 made of it (its name and $$)."""
    owner = use.method.owner
    return (owner == entry["in"] or owner.startswith(entry["in"] + "$")) and use.what in entry["uses"]


def load_known(path: Path) -> list[dict]:
    try:
        entries = json.loads(path.read_text(encoding="utf-8"))["known"]
    except (OSError, ValueError, KeyError) as exc:
        raise CannotScan(f"{path}: {exc}") from exc
    for entry in entries:
        if not (entry.get("in") and entry.get("uses") and entry.get("why")):
            raise CannotScan(f"{path}: an entry needs in, uses and why: {entry}")
    return entries


def way(method: Method) -> str:
    """How a method is reached, from the entry on."""
    steps, seen = [], set()
    while method is not None and method not in seen:
        seen.add(method)
        steps.append(f"{method.owner.rsplit('/', 1)[-1]}.{method.name}")
        method = method.by
    steps.reverse()
    return " > ".join(steps if len(steps) < 7 else steps[:3] + ["..."] + steps[-3:])


def scan(apk: Path, api: Api, oldest: int | None, known: list[dict]) -> int:
    program = open_apk(apk, api, oldest)
    uses = program.uses()
    if all(use.need == NEVER for use in uses):
        raise CannotScan(f"{apk}: nothing newer than API {program.oldest} in it, so the scan sees nothing")
    unguarded = [use for use in uses if use.is_open()]
    new, met = [], set()
    for use in unguarded:
        reasons = {i for i, entry in enumerate(known) if is_known(entry, use)}
        met |= reasons
        if not reasons:
            new.append(use)
    print(f"{apk.name}: {len(program.classes)} classes, {len(program.methods)} methods, "
          f"minSdkVersion {program.oldest}: {len(uses)} uses of something newer, "
          f"{len(unguarded)} reached on a phone without it, {len(new)} not known")
    for use in sorted(new, key=lambda one: (not one.method.owner.startswith(OURS), one.method.owner, one.method.key)):
        since = "is not in the API list" if use.need == NEVER else f"is there from API {use.need}"
        print(f"\n{use.method.owner}.{use.method.key}\n  reached from API {use.level}: {way(use.method)}\n"
              f"  {use.what} {since}" + (f": {use.through} cannot be loaded without it" if use.through else ""))
    for i, entry in enumerate(known):
        if i not in met:
            print(f"known.json: no longer met: {entry['in']}")
    if new:
        print("\nAsk for the version before it, or keep the class that needs it out of what every phone loads "
              "(docs/BUILDING.md, Android). known.json is for what the scan cannot see.")
    return 1 if new else 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.add_argument("apk", nargs="?", type=Path)
    parser.add_argument("--api-versions", help="data/api-versions.xml of an SDK platform")
    parser.add_argument("--min-sdk", type=int, help="instead of the manifest's minSdkVersion")
    parser.add_argument("--known", type=Path, default=KNOWN)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    if args.self_test:
        return self_test()
    if args.apk is None:
        parser.error("which APK?")
    try:
        return scan(args.apk, Api(api_list(args.api_versions)), args.min_sdk, load_known(args.known))
    except CannotScan as exc:
        print(f"scan_apk: {exc}", file=sys.stderr)
        return 2


# ---- the test ----

def digest_of_cases() -> str:
    """Of the Java cases.apk is made of; build_cases.py puts it into the APK."""
    whole = hashlib.sha256()
    for path in sorted(CASES.rglob("*.java"), key=lambda one: one.relative_to(CASES).as_posix()):
        whole.update(path.relative_to(CASES).as_posix().encode() + b"\0" + path.read_bytes().replace(b"\r\n", b"\n"))
    return whole.hexdigest()


def self_test() -> int:
    """The names of the methods in cases/ say what the scan must find; Cases.java says how to read them."""
    faults = []

    def expect(what: str, wanted, got) -> None:
        if wanted != got:
            faults.append(f"{what}: wanted {wanted}, got {got}")

    def named(names) -> dict[str, list[str]]:
        """The cases among the names of methods (javac gives the body of a lambda the name of its method), by kind."""
        found = {one for name in names for one in re.findall(r"(?:ok|bad|quiet)_\w+", name) or [name]}
        return {kind: sorted(one for one in found if one.startswith(kind)) for kind in ("bad_", "ok_", "quiet_", "<")}

    apk = HERE / "cases.apk"
    with zipfile.ZipFile(apk) as archive:
        expect("cases.apk is not of these cases (build_cases.py)", digest_of_cases(), archive.read(DIGEST).decode())
        expect("the levels of its manifest", (26, 36), manifest_levels(archive.read("AndroidManifest.xml")))
    api = Api(CASES / "api-versions.xml")
    program = open_apk(apk, api)
    every, nothing = named(method.name for method in program.methods), {"bad_": [], "ok_": [], "quiet_": [], "<": []}
    expect("there are cases of each kind", True, min(len(every[kind]) for kind in ("bad_", "ok_", "quiet_")) > 5)
    uses = program.uses()
    expect("found", {**nothing, "bad_": every["bad_"]}, named(use.method.name for use in uses if use.is_open()))
    blind = open_apk(apk, api, asked=("", "")).uses()
    expect("found by a scan that does not know the version", {**nothing, "bad_": every["bad_"], "ok_": every["ok_"]},
           named(use.method.name for use in blind if use.is_open()))

    # What is said of a use: the level it is reached at, the one it needs, what it is and the class that needs it.
    alpha = "android/view/View.setTransitionAlpha(F)V"
    listener = "android/view/ViewTreeObserver$OnWindowVisibilityChangeListener"
    said = {use.method.name: tuple(use[1:]) for use in uses}
    for name, wanted in {
            "bad_not_asked": (26, 29, alpha, None),
            "bad_asked_for_less": (28, 29, alpha, None),
            "bad_in_a_switch": (28, 29, alpha, None),
            "bad_makes_what_cannot_be_loaded": (26, 34, listener, "com/zoffcc/cases/Cases$Row"),
            "bad_names_a_class": (26, 28, "android/graphics/ImageDecoder", None),
            "bad_inherited_in_android": (26, 29, "android/widget/TextView.setTransitionAlpha(F)V", None),
            "bad_not_in_the_list": (26, NEVER, "android/view/View.invalidateOutline()V", None),
            "bad_only_a_stub_of_it_is_here": (26, 33, "android/window/OnBackInvokedCallback", None),
            "ok_up_to_nine_sent_away": (29, 29, alpha, None),
            "ok_called_by_those_who_ask": (30, 29, alpha, None),
            "onTopResumedActivityChanged": (29, 29, "android/app/Activity.onTopResumedActivityChanged(Z)V", None),
            "quiet_caught": (NEVER, 29, alpha, None),
            "quiet_nobody_calls": (NEVER, 29, alpha, None)}.items():
        expect(name, wanted, said.get(name))

    # What an instruction leaves of the registers 0, 1 and 2: it writes its first one, and two for a long or a double.
    for op, first, left in ((0x21, 1, {0, 2}), (0x16, 0, {2}), (0x1A, 1, {0, 2}), (0x31, 1, {0, 2}), (0x44, 1, {0, 2}),
                            (0x45, 0, {2}), (0x52, 1, {0, 2}), (0x53, 0, {2}), (0x61, 0, {2}), (0x81, 0, {2}),
                            (0x84, 1, {0, 2}), (0x90, 1, {0, 2}), (0x9B, 0, {2}), (0xB0, 1, {0, 2}), (0xBB, 0, {2}),
                            (0xD8, 1, {0, 2}), (0x0B, 0, {2}), (0x4B, 1, {0, 1, 2}), (0x59, 1, {0, 1, 2}),
                            (0x6E, 1, {0, 1, 2})):
        expect(f"what {op:#x} leaves", left, set(Reader.written({0: SDK, 1: SDK, 2: SDK}, op, op | first << 8)))

    # What is known stays quiet, by its class and by what it uses.
    one = next(use for use in uses if use.method.name == "bad_in_a_library")
    for owner, used, wanted in (("library/Library", alpha, True), ("library/Lib", alpha, False),
                                ("library/Library", listener, False)):
        expect(f"{owner} known for {used}", wanted, is_known({"in": owner, "uses": [used]}, one))
    for entry in load_known(KNOWN):
        expect(f"known.json: {entry['in']} is not ours to forgive", False, entry["in"].startswith(OURS))

    # No answer is not a yes.
    with tempfile.TemporaryDirectory() as folder:
        empty, old = Path(folder) / "empty.apk", Path(folder) / "old.xml"
        with zipfile.ZipFile(empty, "w") as archive, zipfile.ZipFile(apk) as whole:
            archive.writestr("AndroidManifest.xml", whole.read("AndroidManifest.xml"))
        old.write_text('<api version="3"><class name="java/lang/Object" since="1"/></api>', encoding="utf-8")
        for words, path, listed, oldest in (("no classes.dex", empty, api, None),
                                            ("none.apk", empty.with_name("none.apk"), api, None),
                                            ("is compiled against API 36", apk, Api(old), None),
                                            ("the scan sees nothing", apk, api, 36)):
            try:
                with contextlib.redirect_stdout(io.StringIO()):
                    expect(words, "a refusal", scan(path, listed, oldest, []))
            except CannotScan as refusal:
                expect(str(refusal), True, words in str(refusal))
    print("\n".join(faults) if faults else "scan_apk: " + ", ".join(
        f"{len(every[kind])} cases of {kind}" for kind in ("bad_", "ok_", "quiet_")) + ": all as they should be")
    return 1 if faults else 0


if __name__ == "__main__":
    sys.exit(main())
