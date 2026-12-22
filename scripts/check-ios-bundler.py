#!/usr/bin/env python3
"""KHANDAQ (audit 2026-08-21, K-07) — no CocoaPods/fastlane invocation may escape Bundler.

khandaq-ios/Gemfile pins CocoaPods 1.16.2 and fastlane 2.237.0 and Gemfile.lock is committed, but a
lockfile only binds the build if the build is actually run through Bundler. It was not: `pod install`
and `fastlane` were invoked bare, so the versions that shipped were whatever Homebrew had put on the
release Mac, and the committed lock described a toolchain nobody used.

The invocations are fixed; this keeps them fixed. It is a text check on purpose — no CI job in this
repository builds iOS (every root workflow is `runs-on: ubuntu-latest`), so without something that
runs on Linux there is nothing at all holding the property, and a single re-introduced bare `pod`
would silently unpin the release again.

    python3 scripts/check-ios-bundler.py
    python3 scripts/check-ios-bundler.py --self-test   # made-up lines and mutated real files, each must be judged right
"""
import ast
import os
import re
import sys

ROOT = os.environ.get("KHANDAQ_ROOT") or os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

# Anything that runs `pod` or `fastlane` (or the fastlane actions that resolve gems) as a command.
#
# KHANDAQ (audit round 3, F-20): this used to require the command to start a line or follow ; & |
# $( or a backtick, with only VAR=value assignments allowed in front. That missed the forms these
# files are actually written in — and the audit demonstrated the miss by re-introducing the ORIGINAL
# K-07 defect verbatim and watching the check stay green:
#
#   run: pod install                  <- the single-line YAML step form, used in every iOS workflow
#   - run: fastlane ios release
#   sudo pod install                  <- any wrapper word at all
#   env VAR=x pod install
#   time / exec / xcrun / arch -x86_64 ...
#   if pod install; then
#
# So the anchor is now "a command position", which includes after a YAML `run:` key and after a
# wrapper word, and the wrapper list is explicit rather than assumed away.
# NOTE: `exec` and `command` are deliberately NOT wrappers here. Treating `exec` as one made the
# regex match the `exec pod` inside `bundle exec pod`, leaving "bundle " before the match and
# defeating the very check below. The wrappers that matter in these files are the ones that
# genuinely precede a bare invocation.
WRAPPER_WORDS = ("sudo", "env", "time", "nice", "xcrun", "nohup")
WRAPPERS = "(?:" + "|".join(WRAPPER_WORDS) + ")"
COMMANDS = ("pod", "fastlane", "gym", "match")
INVOCATION = re.compile(
    r"""(?:^|[;&|(]\s*|\$\(\s*|`\s*|\brun:\s*|\bif\s+|\bthen\s+|\bdo\s+)
        (?:""" + WRAPPERS + r"""\s+)*                 # sudo / env / time / xcrun / ...
        (?P<prefix>[A-Za-z_][A-Za-z0-9_]*=\S+\s+)*    # leading VAR=value assignments
        (?:""" + WRAPPERS + r"""\s+)*
        (?P<cmd>""" + "|".join(COMMANDS) + r""")\b""",
    re.VERBOSE | re.MULTILINE)

# KHANDAQ (audit round 3, F-20): the original K-07 defect was a gem INSTALL, not a gem invocation —
# `sudo gem install fastlane -NV` in khandaq-ios/.github/workflows/upload_release.yml. Installing the
# tool outside Bundler is what makes the later invocation resolve an unpinned version, so the install
# is the thing worth catching, and the old pattern could not see it at all.
GEM_INSTALL = re.compile(
    r"""(?:^|[;&|(]\s*|\brun:\s*)
        (?:""" + WRAPPERS + r"""\s+)*
        gem\s+install\b(?P<what>[^\n]*)""",
    re.VERBOSE | re.MULTILINE)
# The gems that matter here: the two whose version the lockfile is supposed to decide.
GEM_INSTALL_SUBJECTS = ("fastlane", "cocoapods")

# Where an unguarded invocation matters. Vendored upstream code is excluded — it is not our build.
SEARCH_DIRS = ["scripts", "khandaq-ios/scripts", "khandaq-ios/fastlane", "docs",
               ".github/workflows", "khandaq-ios/.github/workflows"]
SEARCH_FILES = ["khandaq-ios/README.md", "README.md", "docs/BUILDING.md"]
# KHANDAQ (audit round 3, F-20): Fastfile/Appfile/Pluginfile carry no extension and .py was absent,
# so khandaq-ios/fastlane/Fastfile and the Python release scripts were never scanned at all.
EXTENSIONS = (".sh", ".yml", ".yaml", ".md", ".bash", ".py", ".rb")
EXTENSIONLESS = ("Fastfile", "Appfile", "Pluginfile", "Matchfile", "Gemfile", "Podfile")

# The opt-out marker, and it is deliberately wordy: `# khandaq-bundler-ok: <reason>`. A bare pragma
# would get copied around; one that has to state a reason gets read.
EXEMPT = re.compile(r"#\s*khandaq-bundler-ok:\s*\S")

EXCLUDED = (
    # Vendored upstream pod, with its own (unlocked) Gemfile. Not part of the Khandaq build.
    "khandaq-ios/local_pod_repo/",
    # Disabled upstream fastlane tree, kept for reference only.
    "khandaq-ios/XOLDX_",
    # KHANDAQ (audit round 3, F-20): this file, now that .py is scanned. It necessarily contains the
    # words it looks for — in its own regexes and in the prose explaining what a bare `pod` costs —
    # and a checker that reports itself is a checker somebody switches off.
    "scripts/check-ios-bundler.py",
)


def die(msg):
    print("::error::" + msg, file=sys.stderr)
    sys.exit(1)


def candidate_files():
    seen = []
    for rel in SEARCH_DIRS:
        base = os.path.join(ROOT, rel.replace("/", os.sep))
        if not os.path.isdir(base):
            continue
        for dirpath, _dirnames, filenames in os.walk(base):
            for fn in filenames:
                if fn.endswith(EXTENSIONS) or fn in EXTENSIONLESS:
                    seen.append(os.path.join(dirpath, fn))
    for rel in SEARCH_FILES:
        p = os.path.join(ROOT, rel.replace("/", os.sep))
        if os.path.isfile(p):
            seen.append(p)
    out = []
    for p in sorted(set(seen)):
        rel = os.path.relpath(p, ROOT).replace(os.sep, "/")
        if not any(rel.startswith(x) for x in EXCLUDED):
            out.append((rel, p))
    return out


def offending_lines(text, markdown=False, exemptions=None):
    """
    Lines that run pod/fastlane without Bundler.

    In markdown only FENCED CODE is inspected. Prose mentions the commands constantly — including
    the sentence in docs/BUILDING.md explaining why a bare `pod` is wrong — and a checker that flags
    its own documentation is a checker somebody switches off.
    """
    bad = []
    exemptions = exemptions if exemptions is not None else []
    in_fence = False
    for n, raw in enumerate(text.splitlines(), 1):
        line = raw.strip()
        # An explicit, reasoned opt-out for the rare line that runs `pod` on purpose WITHOUT wanting
        # the pinned one — reporting the host's global version for contrast, for instance. It has to
        # carry a reason, and the run prints every exemption, so this cannot quietly become the way
        # the rule is avoided.
        if EXEMPT.search(line):
            exemptions.append((n, line))
            continue
        if markdown:
            if line.startswith("```") or line.startswith("~~~"):
                in_fence = not in_fence
                continue
            if not in_fence:
                continue
        if not line or line.startswith("#") or line.lstrip("#").strip().startswith("KHANDAQ"):
            continue
        # A comment anywhere on the line: only inspect the part before it. Crude but right here —
        # these files quote commands in prose, and a false positive in a gate is how gates get
        # switched off.
        code = re.split(r"\s#", line)[0]
        for m in INVOCATION.finditer(code):
            before = code[:m.start()]
            if "bundle exec" in before:
                continue
            # `bundle exec pod` may also be reached through a variable, e.g. $POD.
            if re.search(r"bundle\s+exec\s*$", before.rstrip()):
                continue
            bad.append((n, raw.rstrip(), m.group("cmd")))

        # KHANDAQ (audit round 3, F-20): installing the tool outside Bundler is the defect the
        # invocation rule was standing in for. `sudo gem install fastlane -NV` — the exact line
        # K-07 was raised about — matched nothing before.
        for m in GEM_INSTALL.finditer(code):
            what = m.group("what")
            if not any(subject in what for subject in GEM_INSTALL_SUBJECTS):
                continue
            if "bundle exec" in code[:m.start()]:
                continue
            bad.append((n, raw.rstrip(), "gem install"))
    return bad


# KHANDAQ (#292 and #660 turned this red): a .py file is read as Python, not as lines of shell. Python runs a tool only
# from what a call that starts a process is given: a command line (os.system, shell=True, bash -c) or the words of an
# argv. A name in the code is no command, yet the shell rules read `match = re.search(...)`, `if match is None:` and
# `for match in ...` as calls of fastlane's match. Nor did they find a real call in Python:
# `subprocess.run(["pod", "install"])` and `os.system("pod install")` put a quote before the word.
PROCESS_CALLS = frozenset((
    # subprocess
    "run", "call", "check_call", "check_output", "Popen", "getoutput", "getstatusoutput",
    # os
    "system", "popen", "execv", "execve", "execvp", "execvpe", "execl", "execle", "execlp", "execlpe",
    "spawnv", "spawnve", "spawnvp", "spawnvpe", "spawnl", "spawnle", "spawnlp", "spawnlpe", "posix_spawn", "posix_spawnp",
    # asyncio
    "create_subprocess_exec", "create_subprocess_shell"))
SHELLS = ("sh", "bash", "zsh", "dash")
ASSIGNMENT = re.compile(r"[A-Za-z_][A-Za-z0-9_]*=")


def call_name(call):
    func = call.func
    if isinstance(func, ast.Attribute):
        return func.attr
    return func.id if isinstance(func, ast.Name) else None


def string_text(node):
    """The text of a string expression: a literal, an f-string ({...} read as a shell variable), or such texts joined
    with +. None for anything else."""
    if isinstance(node, ast.Constant):
        return node.value if isinstance(node.value, str) else None
    if isinstance(node, ast.JoinedStr):
        return "".join(part.value if isinstance(part, ast.Constant) else "$V" for part in node.values)
    if isinstance(node, ast.BinOp) and isinstance(node.op, ast.Add):
        left, right = string_text(node.left), string_text(node.right)
        if left is not None and right is not None:
            return left + right
    return None


def given_commands(value, bound, seen=()):
    """(node, command) for what a process call is given: a str is a command line, a list the words of an argv (None
    for a word that is not a literal). A name stands for whatever the file assigns to it."""
    if isinstance(value, ast.Starred):
        value = value.value
    text = string_text(value)
    if text is not None:
        yield value, text
    elif isinstance(value, (ast.List, ast.Tuple)):
        yield value, [string_text(element) for element in value.elts]
    elif isinstance(value, ast.BinOp) and isinstance(value.op, ast.Add):
        yield from given_commands(value.left, bound, seen)
    elif isinstance(value, ast.Call) and call_name(value) == "split":
        # "pod install".split(), shlex.split("pod install")
        receiver = value.func.value if isinstance(value.func, ast.Attribute) else None
        for candidate in [receiver] + list(value.args[:1]):
            text = string_text(candidate) if candidate is not None else None
            if text is not None:
                yield value, text
                break
    elif isinstance(value, ast.Name) and value.id not in seen:
        for assigned in bound.get(value.id, ()):
            yield from given_commands(assigned, bound, seen + (value.id,))


def argv_offences(words):
    """The commands an argv runs without Bundler: its first word after the wrappers and VAR=value assignments, and
    what a shell is given with -c."""
    words = list(words)
    while words and words[0] is not None and (words[0] in WRAPPER_WORDS or ASSIGNMENT.match(words[0])):
        words.pop(0)
    if not words or words[0] is None:
        return []
    program = words[0].rsplit("/", 1)[-1]
    if program in COMMANDS:
        return [program]
    if program == "gem" and words[1:2] == ["install"] \
            and any(word in GEM_INSTALL_SUBJECTS for word in words[2:] if word is not None):
        return ["gem install"]
    if program in SHELLS and "-c" in words[1:]:
        at = words.index("-c", 1) + 1
        if at < len(words) and words[at] is not None:
            return [cmd for _n, _line, cmd in offending_lines(words[at])]
    return []


def python_offending(text, exemptions=None):
    """Like offending_lines, for a Python file: only what a call that starts a process is given is a command. None
    when the file is no Python this interpreter parses; the line rules then read it as before."""
    try:
        tree = ast.parse(text)
    except (SyntaxError, ValueError):
        return None
    exemptions = exemptions if exemptions is not None else []
    lines = text.splitlines()
    exempt = set()
    for n, line in enumerate(lines, 1):
        if EXEMPT.search(line):
            exemptions.append((n, line))
            exempt.add(n)
    bound = {}
    for node in ast.walk(tree):
        if isinstance(node, ast.Assign):
            targets = node.targets
        elif isinstance(node, (ast.AnnAssign, ast.AugAssign)) and node.value is not None:
            targets = [node.target]
        else:
            continue
        for target in targets:
            if isinstance(target, ast.Name):
                bound.setdefault(target.id, []).append(node.value)

    bad = set()
    for call in ast.walk(tree):
        if not (isinstance(call, ast.Call) and call_name(call) in PROCESS_CALLS):
            continue
        given = list(call.args) + [k.value for k in call.keywords if k.arg in ("args", "cmd", "command")]
        for argument in given:
            for node, command in given_commands(argument, bound):
                if any(n in exempt for n in range(node.lineno, (node.end_lineno or node.lineno) + 1)):
                    continue
                if isinstance(command, str):
                    word = command.strip()
                    if word in COMMANDS:
                        found = [(0, word)]  # one program's name, as subprocess.run("pod") or os.execvp("pod", ...)
                    else:
                        found = [(n - 1, cmd) for n, _line, cmd in offending_lines(command)]
                else:
                    found = [(0, cmd) for cmd in argv_offences(command)]
                for offset, cmd in found:
                    n = node.lineno + offset
                    bad.add((n, lines[n - 1].rstrip() if 0 < n <= len(lines) else "", cmd))
    return sorted(bad)


def scan(rel, text, exemptions=None):
    """The un-Bundlered invocations in one file, by the rules of its kind."""
    if rel.endswith(".py"):
        found = python_offending(text, exemptions)
        if found is not None:
            return found
    return offending_lines(text, markdown=rel.endswith(".md"), exemptions=exemptions)


def main():
    files = candidate_files()
    if not files:
        die("found no files to scan — the search paths are wrong, and a vacuous pass is worse than "
            "no check")

    findings, exempted = [], []
    for rel, path in files:
        with open(path, encoding="utf-8", errors="replace") as fh:
            text = fh.read()
        exempt = []
        for lineno, line, cmd in scan(rel, text, exemptions=exempt):
            findings.append((rel, lineno, cmd, line))
        for lineno, line in exempt:
            exempted.append((rel, lineno, line))

    print("scanned %d files for un-Bundlered pod/fastlane invocations" % len(files))
    for rel, lineno, line in exempted:
        print("  exempt  %s:%d  %s" % (rel, lineno, line.strip()))
    if findings:
        for rel, lineno, cmd, line in findings:
            print("::error file=%s,line=%d::`%s` is invoked without `bundle exec` — it will use "
                  "whatever version the machine has, not khandaq-ios/Gemfile.lock: %s"
                  % (rel, lineno, cmd, line.strip()), file=sys.stderr)
        die("%d un-Bundlered CocoaPods/fastlane invocation(s). Prefix with `bundle exec` and set "
            "BUNDLE_GEMFILE to khandaq-ios/Gemfile (objcTox has its own Gemfile pinning a far older "
            "CocoaPods, so the working directory is not a safe default)." % len(findings))
    print("every pod/fastlane invocation goes through bundle exec")


# (what it is, the file's path, its text, whether an un-Bundlered invocation must be found in it)
SELF_TEST_CASES = (
    # The lines of two scripts that turned the check red: names, not calls.
    ("a variable named match", "scripts/a.py",
     "match = _java_method_pattern(JAVA_METHODS[udp]).search(src)\nif match is None:\n    raise SystemExit(1)\n", False),
    ("a generator's variable named match", "scripts/a.py",
     'def values(text):\n    return "\\n".join(match.group(1) for match in XML_ATTRIBUTE_VALUE.finditer(text))\n', False),
    ("names and words that are the tools' names", "scripts/a.py",
     'pod = load()\ngym, fastlane = 1, 2\ndef match(value):\n    return value\nWORDS = ("match", "pod")\n'
     'print("match the pinned pod, then run fastlane")\nre.match("pod install", line)\n', False),
    ("calls through Bundler", "scripts/a.py",
     'subprocess.run(["bundle", "exec", "pod", "install"], check=True)\n'
     'subprocess.run("bundle exec fastlane ios release", shell=True, check=True)\n'
     'os.system("BUNDLE_GEMFILE=khandaq-ios/Gemfile bundle exec pod install")\n'
     'subprocess.run(["env", "BUNDLE_GEMFILE=khandaq-ios/Gemfile", "bundle", "exec", "match", "appstore"])\n', False),
    ("a call that opts out with its reason", "scripts/a.py",
     'subprocess.run(["pod", "--version"])  # khandaq-bundler-ok: the host\'s version, for contrast\n', False),
    # Real calls from Python, each form once.
    ("pod in an argv list", "scripts/a.py", 'subprocess.run(["pod", "install"], check=True)\n', True),
    ("fastlane in an argv tuple behind sudo", "scripts/a.py",
     'subprocess.check_call(("sudo", "fastlane", "ios", "release"))\n', True),
    ("match in an argv a name holds", "scripts/a.py",
     'cmd = ["match", "appstore", "--readonly"]\nsubprocess.run(cmd, check=True)\n', True),
    ("pod in a command line", "scripts/a.py", 'os.system("cd khandaq-ios && pod install")\n', True),
    ("fastlane in an f-string for the shell", "scripts/a.py",
     'subprocess.run(f"fastlane ios release --verbose={level}", shell=True)\n', True),
    ("gym given to bash -c", "scripts/a.py", 'subprocess.run(["bash", "-c", "gym --scheme Khandaq"])\n', True),
    ("pod through shlex.split", "scripts/a.py", 'subprocess.run(shlex.split("pod install --repo-update"))\n', True),
    ("pod by its name alone", "scripts/a.py", 'subprocess.run("pod")\n', True),
    ("the original K-07 defect, from Python", "scripts/a.py",
     'subprocess.run(["sudo", "gem", "install", "fastlane", "-NV"])\n', True),
    # The rules of scripts, workflows and docs are what they were.
    ("pod in a script", "scripts/a.sh", "cd khandaq-ios\npod install\n", True),
    ("fastlane in a YAML step", ".github/workflows/a.yml", "      - run: fastlane ios release\n", True),
    ("match after if", "scripts/a.sh", "if match appstore --readonly; then echo ok; fi\n", True),
    ("the original K-07 defect", "scripts/a.sh", "sudo gem install fastlane -NV\n", True),
    ("pod in a fenced block of a doc", "docs/A.md", "Then:\n\n```\npod install\n```\n", True),
    ("Bundler in a script", "scripts/a.sh", "bundle exec pod install\n", False),
    ("the prose of a doc", "docs/A.md", "Run pod install through Bundler.\n", False),
)
# Real files with Bundler taken away, each must be caught: (what it is, the file, a text of it, what it becomes).
SELF_TEST_MUTANTS = (
    ("the iOS build script", "scripts/build-ios.sh", "  bundle exec pod install\n", "  pod install\n"),
    ("the release workflow", "khandaq-ios/.github/workflows/upload_release.yml",
     "bundle exec fastlane ios release", "fastlane ios release"),
    ("the build doc", "docs/BUILDING.md", "\nbundle exec pod install\n", "\npod install\n"),
    ("a call of match beside the variable named match", "scripts/bootstrap_nodes.py",
     "match = _java_method_pattern(JAVA_METHODS[udp]).search(src)",
     'match = _java_method_pattern(JAVA_METHODS[udp]).search(subprocess.run(["match", "appstore"]).stdout)'),
)


def self_test():
    failed = []
    texts = {}
    for rel, path in candidate_files():
        with open(path, encoding="utf-8", errors="replace") as fh:
            texts[rel] = fh.read()
    for rel, text in sorted(texts.items()):
        for lineno, line, cmd in scan(rel, text):
            failed.append("as it is, %s:%d is reported (`%s`): %s" % (rel, lineno, cmd, line.strip()))
    for name, rel, text, wanted in SELF_TEST_CASES:
        found = scan(rel, text)
        if bool(found) != wanted:
            failed.append("%s: %s" % (name, found if found else "nothing found"))
    for name, rel, old, new in SELF_TEST_MUTANTS:
        if old not in texts.get(rel, ""):
            failed.append("%s: `%s` is not in %s (the self-test has drifted)" % (name, old.strip(), rel))
        elif not scan(rel, texts[rel].replace(old, new, 1)):
            failed.append("%s without Bundler: not caught" % name)
    if failed:
        print("FAIL: check-ios-bundler.py self-test:", file=sys.stderr)
        for line in failed:
            print("  - " + line, file=sys.stderr)
        return 1
    print("ok: check-ios-bundler.py self-test, %d cases and %d mutated files"
          % (len(SELF_TEST_CASES), len(SELF_TEST_MUTANTS)))
    return 0


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        sys.exit(self_test())
    if sys.argv[1:]:
        print("usage: check-ios-bundler.py [--self-test]", file=sys.stderr)
        sys.exit(2)
    main()
