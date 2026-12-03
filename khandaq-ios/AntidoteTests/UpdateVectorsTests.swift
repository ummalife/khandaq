// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 15): the update rules of docs/UPDATES.md against tools/updates/update_vectors.json, the cases the
 desktop and Android run too: the builds and versions compared, what is kept of a verified manifest, the rollout
 buckets, the notes chosen, Later, and what the app does now. The test bundle carries a copy of the vectors; it must
 be the repository's file byte for byte, so a change of the contract cannot pass here unseen.
 */
final class UpdateVectorsTests: XCTestCase {
    private static let repositoryVectors = URL(fileURLWithPath: #file)
        .deletingLastPathComponent()
        .appendingPathComponent("../../tools/updates/update_vectors.json")
        .standardized

    private var vectors: [String: Any] = [:]

    override func setUpWithError() throws {
        try super.setUpWithError()
        let url = try XCTUnwrap(Bundle(for: UpdateVectorsTests.self).url(forResource: "update_vectors", withExtension: "json"),
                                "update_vectors.json is not a resource of the tests")
        let object = try JSONSerialization.jsonObject(with: Data(contentsOf: url), options: [])
        vectors = try XCTUnwrap(object as? [String: Any])
    }

    static func sha256(of url: URL) throws -> String {
        return SHA256.hash(data: try Data(contentsOf: url)).map { String(format: "%02x", $0) }.joined()
    }

    private func section(_ name: String) throws -> [[String: Any]] {
        return try XCTUnwrap(vectors[name] as? [[String: Any]], name)
    }

    /// A JSON number or text as the client has it: as text; nil for null or absent.
    private func text(_ value: Any?) -> String? {
        if let string = value as? String {
            return string
        }
        if let number = value as? NSNumber {
            return String(number.int64Value)
        }
        return nil
    }

    private func number(_ value: Any?) -> Int64? {
        return (value as? NSNumber)?.int64Value
    }

    private func seed(_ name: String) throws -> [UInt8] {
        let seeds = try XCTUnwrap(vectors["seeds"] as? [String: String])
        let hex = Array(try XCTUnwrap(seeds[name], name).utf8)
        XCTAssertEqual(hex.count % 2, 0, name)
        var out: [UInt8] = []
        var at = 0
        while at + 1 < hex.count {
            out.append(try XCTUnwrap(UInt8(String(decoding: hex[at...at + 1], as: UTF8.self), radix: 16), name))
            at += 2
        }
        return out
    }

    private func orNull(_ value: Any?) -> Any {
        return value ?? NSNull()
    }

    private func osValue(_ platform: String, _ axis: [Int64]?) -> Any {
        guard let axis = axis else {
            return NSNull()
        }
        if platform == UpdatePolicy.android {
            return NSNumber(value: axis[0])
        }
        return axis.map { String($0) }.joined(separator: ".")
    }

    /// An entry as update_reference.summary spells it.
    private func summary(_ platform: String, _ entry: UpdateEntry) -> NSDictionary {
        var out: [String: Any] = [
            "axis": UpdatePolicy.axisText(platform, entry.axis),
            "version": entry.version,
            "released": entry.released,
            "kind": entry.kind,
            "rollout": NSNumber(value: entry.rollout),
            "remindHours": NSNumber(value: entry.remindHours),
            "minOs": osValue(platform, entry.minOs),
            "notes": entry.notes.keys.sorted(),
            "notesUrl": orNull(entry.notesUrl),
            "file": orNull(entry.file),
            "size": orNull(entry.size.map { NSNumber(value: $0) }),
            "sha256": orNull(entry.sha256),
        ]
        if let minimum = entry.minimum {
            out["minimum"] = [
                "axis": UpdatePolicy.axisText(platform, minimum.axis),
                "reason": minimum.reason,
                "detail": minimum.detail.keys.sorted(),
            ] as [String: Any]
        }
        else {
            out["minimum"] = NSNull()
        }
        return out as NSDictionary
    }

    func testTheCopyInTheTestsIsTheRepositorysFile() throws {
        let bundled = try XCTUnwrap(Bundle(for: UpdateVectorsTests.self).url(forResource: "update_vectors", withExtension: "json"))
        let source = URL(fileURLWithPath: #file).deletingLastPathComponent().appendingPathComponent("update_vectors.json")
        let repository = UpdateVectorsTests.repositoryVectors
        guard FileManager.default.fileExists(atPath: repository.path) else {
            throw XCTSkip("the repository is not reachable from here: \(repository.path)")
        }
        let expected = try UpdateVectorsTests.sha256(of: repository)
        XCTAssertEqual(try UpdateVectorsTests.sha256(of: bundled), expected,
                       "the bundled vectors differ from tools/updates/update_vectors.json")
        XCTAssertEqual(try UpdateVectorsTests.sha256(of: source), expected,
                       "AntidoteTests/update_vectors.json differs from tools/updates/update_vectors.json")
    }

    func testTheVectorsAreThoseOfThisContract() throws {
        XCTAssertEqual(vectors["schema"] as? String, UpdatePolicy.schema)
        XCTAssertEqual(number(vectors["version"]), 2)
        let limits = try XCTUnwrap(vectors["limits"] as? [String: Any])
        XCTAssertEqual(number(limits["manifestBytes"]), Int64(UpdatePolicy.manifestLimit))
        XCTAssertEqual(number(limits["signatureBytes"]), Int64(UpdatePolicy.signatureLimit))
        XCTAssertEqual(number(limits["notesUtf16"]), Int64(UpdatePolicy.notesLimit))
        XCTAssertEqual(number(limits["detailUtf16"]), Int64(UpdatePolicy.detailLimit))
        XCTAssertEqual(number(limits["freshSeconds"]), UpdatePolicy.freshSeconds)
        XCTAssertEqual(number(limits["skewSeconds"]), UpdatePolicy.skewSeconds)
        let remind = try XCTUnwrap(limits["remindHours"] as? [String: [NSNumber]])
        for kind in [UpdatePolicy.regular, UpdatePolicy.important] {
            let range = try XCTUnwrap(remind[kind], kind)
            XCTAssertEqual(range.count, 2, kind)
            XCTAssertEqual(range[0].int64Value * 3600, UpdatePolicy.remindSeconds(kind, 1), kind)
            XCTAssertEqual(range[1].int64Value * 3600, UpdatePolicy.remindSeconds(kind, UpdatePolicy.remindLimit), kind)
        }
    }

    func testComparesVersionsPartByPartAndBuildsAsNumbers() throws {
        let versions = try section("versions")
        XCTAssertGreaterThanOrEqual(versions.count, 5)
        for item in versions {
            let a = try XCTUnwrap(UpdatePolicy.parseVersion(item["a"] as? String), "\(item)")
            let b = try XCTUnwrap(UpdatePolicy.parseVersion(item["b"] as? String), "\(item)")
            XCTAssertEqual(UpdatePolicy.compare(a, b), Int(try XCTUnwrap(number(item["compare"]))), "\(item)")
        }
        for item in try section("buildPairs") {
            let a = try XCTUnwrap(UpdatePolicy.parseBuild(text(item["a"])), "\(item)")
            let b = try XCTUnwrap(UpdatePolicy.parseBuild(text(item["b"])), "\(item)")
            XCTAssertEqual(UpdatePolicy.compare(a, b), Int(try XCTUnwrap(number(item["compare"]))), "\(item)")
        }
    }

    func testRefusesWhatIsNotAVersion() throws {
        let cases = try XCTUnwrap(vectors["badVersions"] as? [String])
        XCTAssertGreaterThanOrEqual(cases.count, 10)
        for value in cases {
            XCTAssertNil(UpdatePolicy.parseVersion(value), value.debugDescription)
        }
    }

    func testReadsBuilds() throws {
        for item in try section("builds") {
            let value = try XCTUnwrap(item["text"] as? String)
            let build = UpdatePolicy.parseBuild(value)
            XCTAssertEqual(build == nil, item["value"] is NSNull, value.debugDescription)
            if let build = build {
                XCTAssertEqual(build, [try XCTUnwrap(number(item["value"]))], value.debugDescription)
                XCTAssertEqual(UpdatePolicy.axisText(UpdatePolicy.ios, build), value)
            }
        }
    }

    func testReadsSystems() throws {
        for item in try section("systems") {
            let platform = try XCTUnwrap(item["platform"] as? String)
            let parsed = UpdatePolicy.parseOs(platform, item["text"] as? String)
            let got = osValue(platform, parsed) as AnyObject
            let want = try XCTUnwrap(item["parsed"]) as AnyObject
            XCTAssertTrue(got.isEqual(want), "\(item): \(got)")
        }
    }

    func testTakesOnlyANewerOrTheSameSerial() throws {
        for item in try section("serials") {
            let highest = number(item["highest"]) ?? 0
            let serial = try XCTUnwrap(number(item["serial"]))
            XCTAssertEqual(UpdatePolicy.serialOk(serial, highest), item["ok"] as? Bool, "\(item)")
        }
    }

    func testKeepsWhatTheReferenceKeeps() throws {
        let cases = try section("manifests")
        XCTAssertGreaterThanOrEqual(cases.count, 100)
        for item in cases {
            let name = try XCTUnwrap(item["name"] as? String)
            let source = try XCTUnwrap(item["text"] as? String, name)
            let manifest = UpdatePolicy.read(Data(source.utf8))
            XCTAssertEqual(manifest == nil, item["expect"] is NSNull, name)
            guard let read = manifest, let want = item["expect"] as? [String: Any] else {
                continue
            }
            XCTAssertEqual(read.serial, number(want["serial"]), name)
            XCTAssertEqual(read.enabled, want["enabled"] as? Bool, name)
            var platforms: [String: Any] = [:]
            var kept: [String] = []
            for (platform, group) in read.platforms {
                platforms[platform] = group.enabled
                for channel in group.channels.keys {
                    kept.append(platform + "/" + channel)
                }
            }
            let wantPlatforms = try XCTUnwrap(want["platforms"] as? NSDictionary, name)
            XCTAssertTrue((platforms as NSDictionary).isEqual(wantPlatforms), "\(name): \(platforms)")
            // kept names every entry kept; a case of a whole manifest has none, and its channels are all of them
            // (docs/UPDATES.md section 14).
            let channels = try XCTUnwrap(want["channels"] as? [String: Any], name)
            let wantKept = (want["kept"] as? [String]) ?? Array(channels.keys)
            XCTAssertEqual(kept.sorted(), wantKept.sorted(), name)
            let dropped = read.dropped.map { why -> String in
                return String(why.split(separator: ":", maxSplits: 1, omittingEmptySubsequences: false).first ?? "")
            }
            XCTAssertEqual(dropped.sorted(), try XCTUnwrap(want["dropped"] as? [String], name), name)
            for (key, value) in channels {
                let parts = key.split(separator: "/", maxSplits: 1).map(String.init)
                XCTAssertEqual(parts.count, 2, "\(name): \(key)")
                guard parts.count == 2 else {
                    continue
                }
                let entry = try XCTUnwrap(read.platforms[parts[0]]?.channels[parts[1]], "\(name): \(key)")
                let got = summary(parts[0], entry)
                let expected = try XCTUnwrap(value as? NSDictionary, "\(name): \(key)")
                XCTAssertTrue(got.isEqual(expected), "\(name): \(key) \(got)")
            }
        }
    }

    func testPutsAnInstallInTheBucketOfTheReference() throws {
        let cases = try section("buckets")
        XCTAssertGreaterThanOrEqual(cases.count, 10)
        for item in cases {
            let got = UpdatePolicy.bucket(try seed(try XCTUnwrap(item["seed"] as? String)),
                                          try XCTUnwrap(item["platform"] as? String),
                                          try XCTUnwrap(item["channel"] as? String),
                                          try XCTUnwrap(item["axis"] as? String))
            XCTAssertEqual(got.map { Int64($0) }, number(item["bucket"]), "\(item)")
        }
        // A seed that is not 32 bytes puts nobody in a bucket.
        XCTAssertNil(UpdatePolicy.bucket([UInt8](repeating: 0, count: 31), UpdatePolicy.ios, UpdatePolicy.testFlight,
                                         "143031"))
        XCTAssertNil(UpdatePolicy.bucket(nil, UpdatePolicy.ios, UpdatePolicy.testFlight, "143031"))
    }

    func testPicksTheNotesOfTheInterface() throws {
        let cases = try section("notes")
        XCTAssertGreaterThanOrEqual(cases.count, 10)
        for item in cases {
            let notes = try XCTUnwrap(item["notes"] as? [String: String], "\(item)")
            let picked = UpdatePolicy.pickNotes(notes, item["language"] as? String)
            XCTAssertEqual(picked, item["expect"] as? String, "\(item)")
            XCTAssertEqual(picked.flatMap { notes[$0] }, item["text"] as? String, "\(item)")
        }
    }

    private func store(_ name: String?) -> UpdateStore {
        switch name {
            case "available"?:
                return .available
            case "not-available"?:
                return .notAvailable
            default:
                return .unknown
        }
    }

    func testDecidesAsTheReference() throws {
        let cases = try section("decide")
        XCTAssertGreaterThanOrEqual(cases.count, 60)
        var whys = Set<String>()
        for item in cases {
            let name = try XCTUnwrap(item["name"] as? String)
            var situation = UpdateSituation()
            if let source = item["manifest"] as? String {
                situation.manifest = UpdatePolicy.read(Data(source.utf8))
            }
            situation.fetchedAt = number(item["fetchedAt"])
            situation.now = try XCTUnwrap(number(item["now"]), name)
            situation.platform = try XCTUnwrap(item["platform"] as? String, name)
            situation.channel = text(item["channel"])
            situation.running = text(item["running"])
            situation.os = text(item["os"])
            situation.seed = try seed(try XCTUnwrap(item["seed"] as? String, name))
            XCTAssertEqual(situation.seed?.count, 32, name)
            situation.highestSeen = text(item["highestSeen"])
            for (axis, until) in try XCTUnwrap(item["laterUntil"] as? [String: NSNumber], name) {
                situation.laterUntil[axis] = until.int64Value
            }
            situation.shownThisSession = try XCTUnwrap(item["shownThisSession"] as? Bool, name)
            situation.busy = try XCTUnwrap(item["busy"] as? Bool, name)
            situation.manual = try XCTUnwrap(item["manual"] as? Bool, name)
            situation.store = store(item["store"] as? String)

            let decision = UpdatePolicy.decide(situation)
            let expect = try XCTUnwrap(item["expect"] as? [String: Any], name)
            XCTAssertEqual(decision.action.rawValue, expect["action"] as? String, name)
            XCTAssertEqual(decision.why, expect["why"] as? String, name)
            XCTAssertEqual(decision.kind, expect["kind"] as? String, name)
            XCTAssertEqual(decision.reason, expect["reason"] as? String, name)
            whys.insert(decision.why)
        }
        // Every reason code of the contract is reached by some case.
        for why in ["no-manifest", "disabled", "platform-disabled", "no-channel", "no-entry", "up-to-date",
                    "older-than-seen", "os-too-old", "store-not-ready", "required", "required-busy", "rollout", "busy",
                    "manual", "session", "later", "prompt"] {
            XCTAssertTrue(whys.contains(why), why)
        }
    }

    func testRemindsAfterTheClampedInterval() throws {
        for item in try section("later") {
            let until = UpdatePolicy.laterUntil(try XCTUnwrap(item["kind"] as? String),
                                                try XCTUnwrap(number(item["remindHours"])),
                                                try XCTUnwrap(number(item["now"])))
            XCTAssertEqual(until, number(item["until"]), "\(item)")
        }
    }
}
