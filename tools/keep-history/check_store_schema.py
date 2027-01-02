#!/usr/bin/env python3
"""The builds of the iOS app that went to TestFlight, with the schema of their database, and the checks that a build
given to the App Store is not older than any of them and that testers get no build of a higher schema than the App
Store build while that build moves a newer database aside (docs/KEEP-HISTORY.md, "Releases").

A build of the App Store installed over a build of TestFlight keeps the database the TestFlight build wrote. When the
App Store build knows an older schema, it cannot open that database: a build that keeps a newer database
(kOCTKeepsNewerDatabase in the realm manager, "keepsNewer" of its record) then stops on a screen that asks for the
latest version and leaves the file as it is; a build before it moved the file aside and started with an empty one. So a
build goes to the App Store only when its schema is at least the highest schema of every build testers were given, its
Realm at least the highest Realm of them, and it keeps a newer database once a build on the App Store did. Testers get a
build whose schema is above that of the App Store build only when the App Store build keeps a newer database: until
then such a build goes to the App Store first (APP_STORE_FIRST=1 of upload-testflight.sh) and to testers once it is
there. Two builds of the same schema number must add the same properties: a number taken twice for two schemas is
refused as well.

    check_store_schema.py --preflight                       before a build: the schema number of the tree is not taken
                                                            by another schema
    check_store_schema.py --testers-preflight               before a build for testers: the tree's schema may go to
                                                            testers beside the App Store build
    check_store_schema.py --record --build N --version V    after an upload to TestFlight: records build N of the tree
    check_store_schema.py --testers N                       before build N is given to testers: 0 when it may go
    check_store_schema.py --candidate N                     before build N is given to the App Store: 0 when it may go
    check_store_schema.py --released N                      build N is on the App Store
    check_store_schema.py --check                           the records are whole and agree with each other and the tree
    check_store_schema.py --self-test

The App Store build is the one --store-build names (the build of the version the App Store sells, as App Store Connect
says), else the highest build recorded as released; it must be recorded. A record that lags behind the App Store refuses
more, never less.

--builds FILE (ios_builds.json next to this script) and --tree DIR (the repository) change what is read. Standard
library only.
"""
import argparse
import contextlib
import io
import json
import re
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
BUILDS = HERE / "ios_builds.json"
REALM_MANAGER = "khandaq-ios/local_pod_repo/objcTox/Classes/Private/Manager/Database/OCTRealmManager.m"
PODFILE_LOCK = "khandaq-ios/Podfile.lock"
SCHEMA_LINE = re.compile(r"kCurrentSchemeVersion\s*=\s*(\d+)\s*;\s*//\s*(\d+):\s*(.*?)\s\(")
KEEPS_NEWER_LINE = re.compile(r"\bkOCTKeepsNewerDatabase\s*=\s*(\d+)\s*;")
REALM_LINE = re.compile(r"^\s*- Realm \(([0-9.]+)\)", re.MULTILINE)
REQUIRED = ("build", "schema", "schemaAdds", "realm", "keepsNewer")
RELEASED = "released"


class Refused(Exception):
    pass


def read_tree(tree):
    """The schema of the tree's database, what its number added, the Realm it links, and whether it keeps a database
    of a newer schema as it is (kOCTKeepsNewerDatabase = 1, which the tests of objcTox hold to that)."""
    source = (Path(tree) / REALM_MANAGER).read_text(encoding="utf-8")
    found = SCHEMA_LINE.search(source)
    if not found or found.group(1) != found.group(2):
        raise Refused("%s: the schema and the first entry of its comment are not read as one number" % REALM_MANAGER)
    keeps = KEEPS_NEWER_LINE.findall(source)
    if len(keeps) > 1:
        raise Refused("%s sets kOCTKeepsNewerDatabase more than once" % REALM_MANAGER)
    lock = (Path(tree) / PODFILE_LOCK).read_text(encoding="utf-8")
    realm = REALM_LINE.search(lock)
    if not realm:
        raise Refused("%s names no Realm" % PODFILE_LOCK)
    return {"schema": int(found.group(1)), "schemaAdds": found.group(3).strip(), "realm": realm.group(1),
            "keepsNewer": keeps == ["1"]}


def version_key(text):
    return tuple(int(part) for part in text.split("."))


def load(path):
    with open(path, encoding="utf-8") as handle:
        return json.load(handle)


def save(path, document):
    document["builds"].sort(key=lambda record: record["build"])
    with open(path, "w", encoding="utf-8", newline="\n") as handle:
        handle.write(json.dumps(document, ensure_ascii=True, indent=1) + "\n")


def problems(records, tree=None):
    seen, adds = set(), {}
    for record in records:
        missing = [field for field in REQUIRED if field not in record]
        if missing:
            yield "build %s lacks %s" % (record.get("build"), ", ".join(missing))
            continue
        if record["build"] in seen:
            yield "build %d is recorded twice" % record["build"]
        seen.add(record["build"])
        known = adds.setdefault(record["schema"], record["schemaAdds"])
        if known != record["schemaAdds"]:
            yield "schema %d adds \"%s\" in build %d and \"%s\" in another" % (
                record["schema"], record["schemaAdds"], record["build"], known)
    if tree is not None and tree["schema"] in adds and adds[tree["schema"]] != tree["schemaAdds"]:
        yield "the tree's schema %d adds \"%s\"; recorded builds of %d add \"%s\"" % (
            tree["schema"], tree["schemaAdds"], tree["schema"], adds[tree["schema"]])


def preflight(records, tree):
    wrong = list(problems(records, tree))
    if wrong:
        raise Refused("; ".join(wrong))


def record(document, tree, build, version):
    preflight(document["builds"], tree)
    entry = {"build": build, "version": version, "schema": tree["schema"], "schemaAdds": tree["schemaAdds"],
             "realm": tree["realm"], "keepsNewer": tree["keepsNewer"]}
    for known in document["builds"]:
        if known["build"] == build:
            if any(known[field] != entry[field] for field in REQUIRED) or known.get("version", version) != version:
                raise Refused("build %d is recorded with other values: %s" % (build, json.dumps(known)))
            known["version"] = version
            return known
    document["builds"].append(entry)
    return entry


def whole(records):
    wrong = list(problems(records))
    if wrong:
        raise Refused("; ".join(wrong))


def recorded(records, build):
    chosen = next((one for one in records if one["build"] == build), None)
    if chosen is None:
        raise Refused("build %d is not recorded: record it from the tree it was built of first" % build)
    return chosen


def store_build(records, given=None):
    """The build the App Store sells: `given`, as App Store Connect says, else the highest build recorded as released."""
    if given is not None:
        return recorded(records, given)
    released = [one for one in records if one.get("appStore") == RELEASED]
    if not released:
        raise Refused("no build is recorded as released on the App Store")
    return max(released, key=lambda one: one["build"])


def testers(records, schema, what, given=None):
    """Whether a build of `schema` may go to testers beside the App Store build: at most its schema, or any schema once
    the App Store build keeps a newer database as it is."""
    whole(records)
    store = store_build(records, given)
    if schema > store["schema"] and not store["keepsNewer"]:
        raise Refused("%s has schema %d; the App Store has build %d with schema %d, which moves a newer database aside "
                      "and starts with an empty one: it goes to the App Store first (APP_STORE_FIRST=1), and to testers "
                      "once a build that keeps a newer database is on the App Store"
                      % (what, schema, store["build"], store["schema"]))
    return store


def released(document, build):
    whole(document["builds"])
    chosen = recorded(document["builds"], build)
    chosen["appStore"] = RELEASED
    return chosen


def candidate(records, build):
    whole(records)
    chosen = recorded(records, build)
    highest = max(records, key=lambda one: one["schema"])
    if chosen["schema"] < highest["schema"]:
        raise Refused("build %d has schema %d; testers have build %d with schema %d, whose database it cannot open"
                      % (build, chosen["schema"], highest["build"], highest["schema"]))
    newest_realm = max(records, key=lambda one: version_key(one["realm"]))
    if version_key(chosen["realm"]) < version_key(newest_realm["realm"]):
        raise Refused("build %d links Realm %s; testers have build %d with Realm %s"
                      % (build, chosen["realm"], newest_realm["build"], newest_realm["realm"]))
    keeping = [one for one in records if one.get("appStore") == RELEASED and one["keepsNewer"]]
    if keeping and not chosen["keepsNewer"]:
        raise Refused("build %d moves a newer database aside; the App Store had build %d, which keeps it"
                      % (build, keeping[0]["build"]))
    return chosen


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--builds", default=str(BUILDS))
    parser.add_argument("--tree", default=str(ROOT))
    parser.add_argument("--preflight", action="store_true")
    parser.add_argument("--testers-preflight", action="store_true")
    parser.add_argument("--record", action="store_true")
    parser.add_argument("--testers", type=int)
    parser.add_argument("--candidate", type=int)
    parser.add_argument("--released", type=int)
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--build", type=int)
    parser.add_argument("--version")
    parser.add_argument("--store-build", type=int)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv[1:])
    if args.self_test:
        suite = unittest.defaultTestLoader.loadTestsFromTestCase(SelfTest)
        return 0 if unittest.TextTestRunner(verbosity=1).run(suite).wasSuccessful() else 1
    try:
        document = load(args.builds)
        if args.record:
            if args.build is None or not args.version:
                raise Refused("--record needs --build and --version")
            entry = record(document, read_tree(args.tree), args.build, args.version)
            save(args.builds, document)
            print("recorded build %d: schema %d, Realm %s" % (entry["build"], entry["schema"], entry["realm"]))
        elif args.testers is not None:
            records = document["builds"]
            whole(records)
            chosen = recorded(records, args.testers)
            store = testers(records, chosen["schema"], "build %d" % chosen["build"], args.store_build)
            print("build %d may go to testers: schema %d, the App Store build %d has schema %d" % (
                chosen["build"], chosen["schema"], store["build"], store["schema"]))
        elif args.testers_preflight:
            tree = read_tree(args.tree)
            preflight(document["builds"], tree)
            store = testers(document["builds"], tree["schema"], "the tree", args.store_build)
            print("the tree's schema %d may go to testers: the App Store build %d has schema %d" % (
                tree["schema"], store["build"], store["schema"]))
        elif args.candidate is not None:
            chosen = candidate(document["builds"], args.candidate)
            print("build %d may go to the App Store: schema %d, Realm %s" % (chosen["build"], chosen["schema"],
                                                                          chosen["realm"]))
        elif args.released is not None:
            chosen = released(document, args.released)
            save(args.builds, document)
            print("build %d is recorded as released on the App Store: schema %d" % (chosen["build"], chosen["schema"]))
        elif args.preflight:
            tree = read_tree(args.tree)
            preflight(document["builds"], tree)
            print("the tree's schema %d is not taken by another schema" % tree["schema"])
        elif args.check:
            wrong = list(problems(document["builds"], read_tree(args.tree)))
            if wrong:
                raise Refused("; ".join(wrong))
            print("%d builds recorded; they agree with each other and with the tree" % len(document["builds"]))
        else:
            parser.print_usage(sys.stderr)
            return 2
    except Refused as refused:
        print("REFUSED: %s" % refused, file=sys.stderr)
        return 1
    return 0


class SelfTest(unittest.TestCase):
    ADDS = "+OCTMessageAbstract.beginCaptionOf and +OCTMessageFile.beginCaptionTail"

    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.tree = Path(self.folder.name)
        self.write_tree(60, self.ADDS, "10.36.0")
        self.builds = self.tree / "builds.json"
        save(self.builds, {"comment": "test", "builds": [
            {"build": 143052, "version": "1.4.45", "schema": 56, "schemaAdds": "+OCTMessageFile.fileSig",
             "realm": "10.36.0", "keepsNewer": False, "appStore": RELEASED},
            {"build": 143059, "version": "1.4.46", "schema": 59, "schemaAdds": "+OCTMessageText.groupWholeWords",
             "realm": "10.36.0", "keepsNewer": False, "appStore": "submitted for review on 2027-01-01"},
        ]})

    def tearDown(self):
        self.folder.cleanup()

    def write_tree(self, schema, adds, realm, keeps=None):
        """A tree of `schema`; `keeps` the value of kOCTKeepsNewerDatabase, None for a tree without it."""
        manager = self.tree / REALM_MANAGER
        manager.parent.mkdir(parents=True, exist_ok=True)
        keeps_line = "" if keeps is None else "static const NSInteger kOCTKeepsNewerDatabase = %d;\n" % keeps
        manager.write_text("static const uint64_t kCurrentSchemeVersion = %d; // %d: %s (GRP-37, 29.12.2026 the "
                           "caption); 59: +older (task 50)\n%s" % (schema, schema, adds, keeps_line), encoding="utf-8")
        (self.tree / PODFILE_LOCK).write_text("PODS:\n  - Realm (%s):\n    - Realm/Headers (= %s)\n" % (realm, realm),
                                              encoding="utf-8")

    def run_tool(self, *args):
        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            return main(["check_store_schema.py", "--builds", str(self.builds), "--tree", str(self.tree)] + list(args))

    def record_of(self, build):
        return next(one for one in load(self.builds)["builds"] if one["build"] == build)

    def test_the_tree_is_read(self):
        self.assertEqual(read_tree(self.tree), {"schema": 60, "schemaAdds": self.ADDS, "realm": "10.36.0",
                                                "keepsNewer": False})
        self.write_tree(60, self.ADDS, "10.36.0", keeps=1)
        self.assertTrue(read_tree(self.tree)["keepsNewer"])
        self.write_tree(60, self.ADDS, "10.36.0", keeps=0)
        self.assertFalse(read_tree(self.tree)["keepsNewer"])

    def test_a_tree_that_sets_the_mark_twice_is_refused(self):
        self.write_tree(60, self.ADDS, "10.36.0", keeps=1)
        manager = self.tree / REALM_MANAGER
        manager.write_text(manager.read_text(encoding="utf-8") + "static const NSInteger kOCTKeepsNewerDatabase = 0;\n",
                           encoding="utf-8")
        self.assertEqual(self.run_tool("--preflight"), 1)

    def test_a_build_is_recorded_once_with_the_schema_of_its_tree(self):
        self.assertEqual(self.run_tool("--record", "--build", "143060", "--version", "1.4.47"), 0)
        self.assertEqual(self.run_tool("--record", "--build", "143060", "--version", "1.4.47"), 0)
        records = load(self.builds)["builds"]
        self.assertEqual([one["build"] for one in records], [143052, 143059, 143060])
        self.assertEqual(records[-1]["schema"], 60)
        self.assertFalse(records[-1]["keepsNewer"])
        self.write_tree(61, "+OCTMessageText.pushRow", "10.36.0")
        self.assertEqual(self.run_tool("--record", "--build", "143060", "--version", "1.4.47"), 1)

    def test_a_build_records_whether_it_keeps_a_newer_database(self):
        self.write_tree(60, self.ADDS, "10.36.0", keeps=1)
        self.assertEqual(self.run_tool("--record", "--build", "143060", "--version", "1.4.47"), 0)
        self.assertTrue(self.record_of(143060)["keepsNewer"])
        self.write_tree(60, self.ADDS, "10.36.0")
        self.assertEqual(self.run_tool("--record", "--build", "143060", "--version", "1.4.47"), 1)

    def test_a_build_of_the_highest_schema_may_go(self):
        self.assertEqual(self.run_tool("--candidate", "143059"), 0)

    def test_a_build_below_a_testers_schema_is_refused(self):
        self.assertEqual(self.run_tool("--candidate", "143052"), 1)
        self.assertEqual(self.run_tool("--record", "--build", "143060", "--version", "1.4.47"), 0)
        self.assertEqual(self.run_tool("--candidate", "143059"), 1)
        self.assertEqual(self.run_tool("--candidate", "143060"), 0)

    def test_a_build_not_recorded_is_refused(self):
        self.assertEqual(self.run_tool("--candidate", "143999"), 1)
        self.assertEqual(self.run_tool("--testers", "143999"), 1)
        self.assertEqual(self.run_tool("--released", "143999"), 1)

    def test_an_older_realm_is_refused(self):
        self.write_tree(60, self.ADDS, "10.40.0")
        self.assertEqual(self.run_tool("--record", "--build", "143060", "--version", "1.4.47"), 0)
        self.write_tree(60, self.ADDS, "10.36.0")
        self.assertEqual(self.run_tool("--record", "--build", "143061", "--version", "1.4.47"), 0)
        self.assertEqual(self.run_tool("--candidate", "143061"), 1)
        self.assertEqual(self.run_tool("--candidate", "143060"), 0)

    def test_one_number_for_two_schemas_is_refused(self):
        self.write_tree(59, "+OCTMessageText.pushRow", "10.36.0")
        self.assertEqual(self.run_tool("--preflight"), 1)
        self.assertEqual(self.run_tool("--testers-preflight"), 1)
        self.assertEqual(self.run_tool("--record", "--build", "143060", "--version", "1.4.47"), 1)
        self.assertEqual(self.run_tool("--check"), 1)
        self.write_tree(59, "+OCTMessageText.groupWholeWords", "10.36.0")
        self.assertEqual(self.run_tool("--preflight"), 0)
        self.assertEqual(self.run_tool("--check"), 0)

    def test_records_that_disagree_refuse_every_candidate(self):
        document = load(self.builds)
        document["builds"].append({"build": 143060, "version": "1.4.47", "schema": 59, "schemaAdds": "+other",
                                   "realm": "10.36.0", "keepsNewer": False})
        save(self.builds, document)
        self.assertEqual(self.run_tool("--candidate", "143060"), 1)
        self.assertEqual(self.run_tool("--testers", "143060"), 1)
        self.assertEqual(self.run_tool("--check"), 1)

    def test_a_record_without_its_fields_is_told(self):
        self.assertEqual(list(problems([{"build": 1, "schema": 2}])), ["build 1 lacks schemaAdds, realm, keepsNewer"])

    def test_a_build_entered_without_its_version_takes_it_when_recorded(self):
        document = load(self.builds)
        document["builds"].append({"build": 143060, "schema": 60, "schemaAdds": self.ADDS, "realm": "10.36.0",
                                   "keepsNewer": False})
        save(self.builds, document)
        self.assertEqual(self.run_tool("--record", "--build", "143060", "--version", "1.4.47"), 0)
        self.assertEqual(self.record_of(143060)["version"], "1.4.47")
        self.assertEqual(self.run_tool("--record", "--build", "143060", "--version", "1.4.48"), 1)

    # D8b: testers get no build of a higher schema than the App Store build that moves a newer database aside.

    def test_testers_get_no_higher_schema_than_an_app_store_build_that_moves_it_aside(self):
        self.assertEqual(self.run_tool("--testers-preflight"), 1)
        self.assertEqual(self.run_tool("--record", "--build", "143060", "--version", "1.4.47"), 0)
        self.assertEqual(self.run_tool("--testers", "143060"), 1)
        self.assertEqual(self.run_tool("--testers", "143052"), 0, "the schema of the App Store build itself")
        # The App Store build App Store Connect names, not the record: 143059 once it sells, whose schema is 59.
        self.assertEqual(self.run_tool("--testers", "143059"), 1)
        self.assertEqual(self.run_tool("--testers", "143059", "--store-build", "143059"), 0)
        self.assertEqual(self.run_tool("--testers", "143060", "--store-build", "143059"), 1)

    def test_testers_get_a_higher_schema_once_the_app_store_build_keeps_a_newer_database(self):
        self.write_tree(60, self.ADDS, "10.36.0", keeps=1)
        self.assertEqual(self.run_tool("--record", "--build", "143060", "--version", "1.4.47"), 0)
        self.assertEqual(self.run_tool("--testers", "143060"), 1, "the App Store sells 143052 still")
        self.assertEqual(self.run_tool("--candidate", "143060"), 0, "it goes to the App Store first")
        self.assertEqual(self.run_tool("--released", "143060"), 0)
        self.assertEqual(self.record_of(143060)["appStore"], RELEASED)
        self.assertEqual(self.run_tool("--testers", "143060"), 0)
        self.write_tree(61, "+OCTMessageText.pushRow", "10.36.0", keeps=1)
        self.assertEqual(self.run_tool("--testers-preflight"), 0)
        self.assertEqual(self.run_tool("--record", "--build", "143061", "--version", "1.4.48"), 0)
        self.assertEqual(self.run_tool("--testers", "143061"), 0)
        self.assertEqual(self.run_tool("--testers", "143061", "--store-build", "143060"), 0)
        self.assertEqual(self.run_tool("--testers", "143061", "--store-build", "143052"), 1,
                         "App Store Connect says the App Store sells a build before it")

    def test_an_app_store_build_not_recorded_refuses_testers(self):
        self.assertEqual(self.run_tool("--testers", "143052", "--store-build", "143045"), 1)
        document = load(self.builds)
        for one in document["builds"]:
            one.pop("appStore", None)
        save(self.builds, document)
        self.assertEqual(self.run_tool("--testers", "143052"), 1, "no build is recorded as released")
        self.assertEqual(self.run_tool("--testers-preflight"), 1)

    def test_no_app_store_build_moves_a_newer_database_aside_once_one_kept_it(self):
        self.write_tree(60, self.ADDS, "10.36.0", keeps=1)
        self.assertEqual(self.run_tool("--record", "--build", "143060", "--version", "1.4.47"), 0)
        self.assertEqual(self.run_tool("--released", "143060"), 0)
        self.write_tree(60, self.ADDS, "10.36.0")
        self.assertEqual(self.run_tool("--record", "--build", "143061", "--version", "1.4.48"), 0)
        self.assertEqual(self.run_tool("--candidate", "143061"), 1)
        self.write_tree(60, self.ADDS, "10.36.0", keeps=1)
        self.assertEqual(self.run_tool("--record", "--build", "143062", "--version", "1.4.48"), 0)
        self.assertEqual(self.run_tool("--candidate", "143062"), 0)


if __name__ == "__main__":
    sys.exit(main(sys.argv))
