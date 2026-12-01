#!/usr/bin/env python3
"""Check the archive of the desktop's source that scripts/package-release-source.sh makes.

    check-release-source.py [--commit C] [--archive FILE]
    check-release-source.py --self-test [--commit C]
    check-release-source.py --configure IMAGE [--build] [--commit C] [--archive FILE]

The archive of a commit (HEAD) is made in a temporary folder, or FILE is taken. It must hold
  - every file of khandaq-desktop and of the rest of the tree, without the folders the script names in EXCLUDE,
  - what CMake reads: each subdirectory, include, listed file, test, resource file and what it names,
  - what the build scripts and the tests read outside khandaq-desktop,
  - the licences,
and no program. --configure unpacks it and runs CMake in a docker image of the Linux build, --build compiles it too.
"""
from __future__ import annotations

import argparse
import io
import os
import posixpath
import re
import subprocess
import sys
import tarfile
import tempfile
import xml.etree.ElementTree as ElementTree
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PACKAGER = "scripts/package-release-source.sh"
DESKTOP = "khandaq-desktop"
BUILD_SCRIPTS = (
    "scripts/build-linux-docker.sh", "scripts/build-linux.sh", "scripts/build-linux-deb.sh",
    "scripts/bundle-linux-portable.sh", "scripts/build-windows-cross.sh", "scripts/build-macos.sh",
    "scripts/build-macos-deps.sh",
)
LICENCES = ("LICENSE", "NOTICE", "THIRD_PARTY_LICENSES.md", f"{DESKTOP}/LICENSE")
# What a CMake file can list. Anything else that looks like a path is the name of a library or a flag.
LISTED = re.compile(r"[\w.+/-]+\.(?:cpp|c|h|hpp|mm|m|ui|qrc|rc|ts|plist|svg|png|icns|xml|desktop|json|cmake|in)\Z")
PROGRAMS = (
    (b"\x7fELF", "ELF"), (b"\xcf\xfa\xed\xfe", "Mach-O"), (b"\xce\xfa\xed\xfe", "Mach-O"),
    (b"\xca\xfe\xba\xbe", "Mach-O or Java class"), (b"!<arch>\n", "static library"), (b"MZ", "PE"),
)


class Archive:
    """The files of an archive: their names without the folder around them, and their bytes."""

    def __init__(self, files: dict[str, bytes]):
        self.files = files
        self.folders = {""}
        for name in files:
            parts = name.split("/")[:-1]
            for count in range(1, len(parts) + 1):
                self.folders.add("/".join(parts[:count]))

    def has(self, name: str) -> bool:
        return name in self.files or name in self.folders

    def text(self, name: str) -> str:
        return self.files[name].decode("utf-8", "replace")

    def without(self, *prefixes: str) -> Archive:
        return Archive({name: data for name, data in self.files.items()
                        if not any(name == p or name.startswith(p + "/") for p in prefixes)})

    def plus(self, name: str, data: bytes) -> Archive:
        return Archive({**self.files, name: data})


def read_archive(data: bytes) -> tuple[Archive, list[str]]:
    found: list[str] = []
    files: dict[str, bytes] = {}
    tops = set()
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as tar:
        for member in tar:
            if member.isdir():
                continue
            top, _, name = member.name.partition("/")
            tops.add(top)
            if member.name.startswith("/") or ".." in member.name.split("/") or not name:
                found.append(f"a name that leaves the folder: {member.name}")
                continue
            if member.issym() or member.islnk():
                files[name] = b""
                continue
            stream = tar.extractfile(member)
            files[name] = stream.read() if stream is not None else b""
    if len(tops) != 1:
        found.append(f"{len(tops)} folders at the top of the archive, one expected")
    return Archive(files), found


def git(*arguments: str) -> bytes:
    return subprocess.run(["git", "-C", str(ROOT), *arguments], check=True, stdout=subprocess.PIPE).stdout


def tree_of(commit: str) -> set[str]:
    entries = git("ls-tree", "-r", "-z", "--full-tree", commit).split(b"\0")
    # A submodule (type commit) would be empty in the archive.
    return {entry.split(b"\t", 1)[1].decode() for entry in entries if entry}


def submodules_of(commit: str) -> list[str]:
    entries = git("ls-tree", "-r", "-z", "--full-tree", commit).split(b"\0")
    return [entry.split(b"\t", 1)[1].decode() for entry in entries if entry and entry.split()[1] == b"commit"]


def exclusions(packager: str) -> list[str]:
    block = re.search(r"^EXCLUDE=\(\n(.*?)^\)$", packager, re.M | re.S)
    if block is None:
        return []
    return [line.strip() for line in block.group(1).splitlines() if line.strip() and not line.strip().startswith("#")]


def without_comments(text: str) -> str:
    return re.sub(r'("(?:[^"\\]|\\.)*")|#[^\n]*', lambda m: m.group(1) or "", text)


def cmake_problems(archive: Archive) -> list[str]:
    found: list[str] = []
    seen: set[tuple[str, str]] = set()
    named: set[str] = set()

    def resolve(token: str, folder: str) -> str | None:
        token = token.strip('"')
        for variable, value in (("CMAKE_SOURCE_DIR", DESKTOP), ("PROJECT_SOURCE_DIR", DESKTOP),
                                ("CMAKE_CURRENT_SOURCE_DIR", folder), ("CMAKE_CURRENT_LIST_DIR", folder)):
            token = token.replace("${%s}" % variable, "/" + value)
        if "$" in token:
            return None
        path = token[1:] if token.startswith("/") else f"{folder}/{token}"
        return posixpath.normpath(path)

    def need(path: str | None, why: str) -> bool:
        if path is None:
            return False
        named.add(path)
        if not archive.has(path):
            found.append(f"{path} is missing: {why}")
            return False
        return True

    def resources(path: str) -> None:
        if path not in archive.files:
            return
        try:
            files = [node.text or "" for node in ElementTree.fromstring(archive.text(path)).iter("file")]
        except ElementTree.ParseError as error:
            found.append(f"{path} cannot be read: {error}")
            return
        for name in files:
            need(posixpath.normpath(f"{posixpath.dirname(path)}/{name.strip()}"), f"named in {path}")

    def walk(path: str, folder: str) -> None:
        if (path, folder) in seen or path not in archive.files:
            return
        seen.add((path, folder))
        # What configure_file writes is made by the build (translations.qrc).
        text = re.sub(r"\bconfigure_file\s*\([^)]*\)", "", without_comments(archive.text(path)))
        for token in re.findall(r"\badd_subdirectory\s*\(\s*([^\s)]+)", text):
            sub = resolve(token, folder)
            if need(sub and f"{sub}/CMakeLists.txt", f"add_subdirectory in {path}"):
                walk(f"{sub}/CMakeLists.txt", sub)
        for token in re.findall(r"\binclude\s*\(\s*([^\s)]+)", text):
            own = f"{DESKTOP}/cmake/{token}.cmake"
            if own in archive.files:
                walk(own, folder)
            elif token in ("Dependencies", "Testing", "Installation"):
                found.append(f"{own} is missing: include in {path}")
        for subsystem, module in re.findall(r"\bauto_test\s*\(\s*([\w/]+)\s+([\w/]+)", text):
            need(f"{DESKTOP}/test/{subsystem}/{module}_test.cpp", f"auto_test in {path}")
        for token in re.findall(r'"[^"\n]*"|[^\s()";]+', text):
            for part in token.strip('"').split(";"):
                bare = re.sub(r"\$\{(?:CMAKE_SOURCE_DIR|PROJECT_SOURCE_DIR|CMAKE_CURRENT_SOURCE_DIR)\}", "", part)
                if not LISTED.fullmatch(bare):
                    continue
                target = resolve(part, folder)
                # A word with a dot that is no file of the tree: a target, a package, a generated file.
                if target is None or re.search(r"(?:^|/)(?:CMakeFiles|build)(?:/|$)", target):
                    continue
                if need(target, f"named in {path}") and target.endswith(".qrc"):
                    resources(target)

    main = f"{DESKTOP}/CMakeLists.txt"
    if need(main, "the desktop's CMake project"):
        walk(main, DESKTOP)
    # The project names about 3800 files, 950 of them without the pictures. A walk that finds few reads CMake wrongly
    # and checks nothing.
    if len(named) < 800:
        found.append(f"only {len(named)} files are named by CMake and the resources")
    return found


def outside_problems(archive: Archive, tree: set[str]) -> list[str]:
    """What the build scripts, CMake and the tests name outside khandaq-desktop."""
    found: list[str] = []
    folders = Archive({name: b"" for name in tree}).folders

    def need(path: str, why: str) -> None:
        path = posixpath.normpath(path)
        if (path in tree or path in folders) and not archive.has(path):
            found.append(f"{path} is missing: {why}")

    for script in BUILD_SCRIPTS:
        if script not in tree:
            continue
        if script not in archive.files:
            found.append(f"{script} is missing: it builds the desktop")
            continue
        for path in re.findall(r"\$(?:ROOT|\{ROOT\})/([\w./-]+)", archive.text(script)):
            need(path.rstrip("./"), f"read by {script}")
    for name in archive.files:
        if name.startswith(f"{DESKTOP}/cmake/") or name == f"{DESKTOP}/CMakeLists.txt":
            for path in re.findall(r"\$\{CMAKE_SOURCE_DIR\}/\.\./([\w./-]+)", without_comments(archive.text(name))):
                need(path, f"read by {name}")
    for name in LICENCES:
        if name not in archive.files:
            found.append(f"{name} is missing: a licence")
    return found


def program_problems(archive: Archive) -> list[str]:
    found: list[str] = []
    for name, data in archive.files.items():
        for magic, kind in PROGRAMS:
            if data.startswith(magic) and (kind != "PE" or b"PE\0\0" in data[:1024]):
                found.append(f"{name} is a program ({kind})")
    return found


def problems(archive: Archive, tree: set[str], left_out: list[str]) -> list[str]:
    found: list[str] = []
    if not left_out:
        found.append(f"no EXCLUDE list in {PACKAGER}")
    for prefix in left_out:
        if not any(name == prefix or name.startswith(prefix + "/") for name in tree):
            found.append(f"EXCLUDE names {prefix}, which is not in the tree")
    expected = {name for name in tree if not any(name == p or name.startswith(p + "/") for p in left_out)}
    lost = sorted(expected - set(archive.files))
    found += [f"{name} is in the tree and not in the archive" for name in lost[:20]]
    if len(lost) > 20:
        found.append(f"{len(lost) - 20} more files of the tree are not in the archive")
    found += [f"{name} is in the archive and not in the tree" for name in sorted(set(archive.files) - expected)[:20]]
    found += cmake_problems(archive) + outside_problems(archive, tree) + program_problems(archive)
    return found


def package(commit: str, folder: Path) -> Path:
    subprocess.run(["bash", str(ROOT / PACKAGER), "0.0.0-check", commit], check=True, stdout=subprocess.DEVNULL,
                   env={**os.environ, "KHANDAQ_SOURCE_OUT": str(folder)})
    return folder / "khandaq-desktop-0.0.0-check-source.tar.gz"


def self_test(archive: Archive, tree: set[str], left_out: list[str]) -> int:
    program = b"\xcf\xfa\xed\xfe" + bytes(64)
    cmake = f"{DESKTOP}/CMakeLists.txt"
    # The archive without a part, and the tree without it too: the walk of CMake and of the scripts has to find it.
    cases = {
        "as it is": (archive, tree, left_out, False),
        "audio left out": (archive.without(f"{DESKTOP}/audio"), None, left_out, True),
        "util left out": (archive.without(f"{DESKTOP}/util"), None, left_out, True),
        "test left out": (archive.without(f"{DESKTOP}/test"), None, left_out, True),
        "res.qrc left out": (archive.without(f"{DESKTOP}/res.qrc"), None, left_out, True),
        "a picture of a qrc left out": (archive.without(f"{DESKTOP}/img/add.svg"), None, left_out, True),
        "resources left out": (archive.without(f"{DESKTOP}/resources"), tree, left_out, True),
        "a source left out": (archive.without(f"{DESKTOP}/src/main.cpp"), None, left_out, True),
        "a test left out": (archive.without(f"{DESKTOP}/test/core/chatid_test.cpp"), None, left_out, True),
        "the cmake folder left out": (archive.without(f"{DESKTOP}/cmake/Testing.cmake"), None, left_out, True),
        "the vectors of names left out": (archive.without("tools/names"), tree, left_out, True),
        "the waivers of the gate left out": (archive.without("security-waivers.json"), tree, left_out, True),
        "a build script left out": (archive.without("scripts/build-linux-docker.sh"), tree, left_out, True),
        "the licence left out": (archive.without(f"{DESKTOP}/LICENSE"), None, left_out, True),
        "a program inside": (archive.plus(f"{DESKTOP}/tools/helper", program), tree | {f"{DESKTOP}/tools/helper"},
                             left_out, True),
        "a file nobody committed": (archive.plus(f"{DESKTOP}/src/local.txt", b"x"), tree, left_out, True),
        "an exclusion of nothing": (archive, tree, [*left_out, "nothing-here"], True),
        "no exclusions": (archive, tree, [], True),
        "a new subdirectory nobody packed": (
            archive.plus(cmake, archive.files[cmake] + b"\nadd_subdirectory(stickers)\n"), tree, left_out, True),
    }
    failed = 0
    for name, (one, its_tree, its_left_out, wanted) in cases.items():
        if its_tree is None:
            its_tree = {n for n in tree if n in one.files or any(n == p or n.startswith(p + "/") for p in left_out)}
        found = problems(one, its_tree, its_left_out)
        if bool(found) != wanted:
            failed += 1
            print(f"self-test: {name}: {'nothing found' if wanted else found[:3]}", file=sys.stderr)
    if failed == 0:
        print(f"self-test: {len(cases)} cases ok")
    return 1 if failed else 0


def configure(path: Path, image: str, build: bool) -> int:
    script = (
        "set -euo pipefail; mkdir -p /work/out; tar -xzf /source.tar.gz -C /work; "
        'export PKG_CONFIG_PATH="/usr/local/lib/pkgconfig:${PKG_CONFIG_PATH:-}"; '
        "for pc in /usr/local/lib/pkgconfig/*.pc /usr/lib/*/pkgconfig/libav*.pc; do "
        '[[ -f "$pc" ]] && sed -i "/^Libs.private:/d" "$pc" || true; done; '
        "cmake -S /work/*/khandaq-desktop -B /work/out -DCMAKE_BUILD_TYPE=Release -DBUILD_TESTING=OFF "
        "-DUPDATE_CHECK=ON -DUPDATE_CHECK_QA=OFF -DSPELL_CHECK=OFF -DDESKTOP_NOTIFICATIONS=OFF"
    )
    if build:
        script += '; cmake --build /work/out --target khandaq -j "$(nproc)"; ls -la /work/out/khandaq'
    return subprocess.run(["docker", "run", "--rm", "--network", "none", "--name", "khandaq-source-check", "-v",
                           f"{path.resolve()}:/source.tar.gz:ro", image, "bash", "-c", script], check=False).returncode


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--commit", default="HEAD")
    parser.add_argument("--archive", type=Path)
    parser.add_argument("--self-test", action="store_true")
    parser.add_argument("--configure", metavar="IMAGE")
    parser.add_argument("--build", action="store_true")
    options = parser.parse_args()

    commit = git("rev-parse", "--verify", options.commit + "^{commit}").decode().strip()
    with tempfile.TemporaryDirectory() as temporary:
        path = options.archive or package(commit, Path(temporary))
        archive, found = read_archive(path.read_bytes())
        tree = tree_of(commit)
        left_out = exclusions((ROOT / PACKAGER).read_text(encoding="utf-8"))
        found += [f"a submodule, empty in the archive: {name}" for name in submodules_of(commit)]
        if options.self_test:
            return self_test(archive, tree, left_out)
        found += problems(archive, tree, left_out)
        if found:
            print("\n".join(found), file=sys.stderr)
            return 1
        print(f"release source of {commit[:8]}: {len(archive.files)} files, all that the build reads is there, "
              f"{len(left_out)} exclusions")
        if options.configure:
            return configure(path, options.configure, options.build)
    return 0


if __name__ == "__main__":
    sys.exit(main())
