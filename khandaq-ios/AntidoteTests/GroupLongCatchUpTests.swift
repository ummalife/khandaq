// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (docs/NETWORK.md C6, GRP-32): the long catch-up of a public group's history, case by case as the shared vectors
 write it (ngc_histsync_vectors.py, catchup-*), against its rules apart from the packets and the profile
 (OCTNgcHistoryCatchUp, OCTNgcHistoryLongPart). GroupLiveSignatureTests and GroupFileRecordClientTests run the rows of
 the take cases through the history sync of the groups submanager, GroupLiveSignatureTests a long part through it and
 the profile, and GroupFileLiveSignatureTests the records of the files of a long part.
 */
final class GroupLongCatchUpTests: XCTestCase {
    private static let minute: UInt64 = 60
    private static let hour: UInt64 = 60 * minute
    private static let day: UInt64 = 24 * hour
    private static let now: UInt64 = 1_798_027_200

    /// catchup-take: whether its author's signature proves the row, its age in seconds (below 0 ahead of the clock),
    /// and what comes of it.
    private static let take: [(name: String, proved: Bool, age: Int64, want: String)] = [
        ("catchup-take-fresh", false, Int64(130 * minute), "take"),
        ("catchup-take-200-minutes", false, Int64(200 * minute), "take, silent"),
        ("catchup-take-201-minutes", false, Int64(200 * minute + 1), "drop"),
        ("catchup-take-proved", true, Int64(200 * minute + 1), "take, silent"),
        ("catchup-take-proved-day", true, Int64(day + 5 * minute), "take, silent"),
        ("catchup-take-proved-past", true, Int64(day + 5 * minute + 1), "drop"),
        ("catchup-take-record-proved", true, Int64(23 * hour), "take, silent"),
        ("catchup-take-record-unproved", false, Int64(200 * minute + 1), "drop"),
        ("catchup-take-ahead", true, -Int64(5 * minute), "take"),
        ("catchup-take-further-ahead", true, -Int64(5 * minute) - 1, "drop"),
    ]

    /// catchup-read: the request, by the since of its long form (nil: the plain one, 8 bytes) and the bytes it has
    /// more (below 0: fewer), and what a server makes of it at `now`: nil for no request, -1 for the plain one, or the
    /// since it serves its long part from.
    private static let readCases: [(name: String, since: UInt64?, more: Int, want: Int64?)] = [
        ("catchup-read-plain", nil, 0, -1),
        ("catchup-read-long", now - 3 * hour, 0, Int64(now - 3 * hour)),
        ("catchup-read-15", now - 3 * hour, -1, -1),
        ("catchup-read-17", now - 3 * hour, 1, -1),
        ("catchup-read-short", nil, -1, nil),
        ("catchup-read-future", now + 1, 0, -1),
        ("catchup-read-now", now, 0, Int64(now)),
        ("catchup-read-a-day", now - day, 0, Int64(now - day)),
        ("catchup-read-past-a-day", now - 30 * hour, 0, Int64(now - day)),
        ("catchup-read-top-bit", UInt64(1) << 63 | 5, 0, -1),
    ]

    /// catchup-parts: whether the request is the long form, the seconds since the last serve and since the last long
    /// part to that member (nil: none, below 0 ahead of the clock), and what the serve sends.
    private static let partCases: [(name: String, long: Bool, lastServe: Double?, lastLongPart: Double?,
                                    want: String)] = [
        ("catchup-parts-plain", false, nil, nil, "recent"),
        ("catchup-parts-plain-within-20-s", false, 19, nil, "none"),
        ("catchup-parts-plain-after-20-s", false, 20, nil, "recent"),
        ("catchup-parts-long", true, nil, nil, "recent, long"),
        ("catchup-parts-long-within-20-s", true, 5, nil, "long"),
        ("catchup-parts-long-again", true, nil, Double(30 * minute - 1), "recent"),
        ("catchup-parts-long-after-30-min", true, nil, Double(30 * minute), "recent, long"),
        ("catchup-parts-long-within-both", true, 3, Double(10 * minute), "none"),
        ("catchup-parts-clock-back", true, -30, -30, "recent, long"),
    ]

    /// A row of catchup-serve, `ago` seconds before now: a first-hand text the server can send signed, with 200 bytes
    /// of 01 02 and 02 02, unless it says.
    private struct Row {
        let name: String
        let ago: UInt64
        var file = false
        var signed = true
        var isPrivate = false
        var edited = false
        var firstHand = true
        var ends = false
        var asker = false
        var bytes = 200
    }

    /// The rows r001 to r`count`, 3 hours and `n` seconds old each, of `bytes` each.
    private static func numbered(_ range: ClosedRange<Int>, bytes: Int = 200) -> [Row] {
        return range.map { Row(name: String(format: "r%03d", $0), ago: 3 * hour + UInt64($0), bytes: bytes) }
    }

    private static func names(_ range: ClosedRange<Int>) -> [String] {
        return range.map { String(format: "r%03d", $0) }
    }

    /// catchup-serve: a long part to a member first seen two days ago (nil: never), from a day back, unless it says,
    /// and the texts it holds, newest first. Its files take no place of a text: serveFiles has them.
    private static let serveCases: [(name: String, rows: [Row], sinceAgo: UInt64, firstSeenAgo: UInt64?,
                                     want: [String])] = [
        ("catchup-serve-newest-first",
         [Row(name: "t1", ago: 3 * hour), Row(name: "t2", ago: 5 * hour), Row(name: "t3", ago: 4 * hour)],
         day, 2 * day, ["t1", "t3", "t2"]),
        ("catchup-serve-130-minutes",
         [Row(name: "t1", ago: 130 * minute), Row(name: "t2", ago: 130 * minute - 1)], day, 2 * day, ["t1"]),
        ("catchup-serve-since",
         [Row(name: "t1", ago: 10 * hour), Row(name: "t2", ago: 10 * hour - 1)], 10 * hour, 2 * day, ["t2"]),
        ("catchup-serve-unsigned",
         [Row(name: "t1", ago: 3 * hour), Row(name: "t2", ago: 4 * hour, signed: false)], day, 2 * day, ["t1"]),
        ("catchup-serve-private",
         [Row(name: "t1", ago: 3 * hour), Row(name: "t2", ago: 4 * hour, isPrivate: true)], day, 2 * day, ["t1"]),
        ("catchup-serve-edited",
         [Row(name: "t1", ago: 3 * hour), Row(name: "t2", ago: 4 * hour, edited: true)], day, 2 * day, ["t1"]),
        ("catchup-serve-second-hand",
         [Row(name: "t1", ago: 3 * hour), Row(name: "t2", ago: 4 * hour, firstHand: false)], day, 2 * day, ["t1"]),
        ("catchup-serve-ending",
         [Row(name: "t1", ago: 3 * hour), Row(name: "t2", ago: 4 * hour, ends: true)], day, 2 * day, ["t1"]),
        ("catchup-serve-askers-own",
         [Row(name: "t1", ago: 3 * hour), Row(name: "t2", ago: 4 * hour, asker: true)], day, 2 * day, ["t1"]),
        ("catchup-serve-before-seen",
         [Row(name: "t1", ago: 5 * hour), Row(name: "t2", ago: 6 * hour), Row(name: "t3", ago: 7 * hour)],
         day, 6 * hour, ["t1"]),
        ("catchup-serve-never-seen", [Row(name: "t1", ago: 3 * hour)], day, nil, []),
        ("catchup-serve-files",
         [Row(name: "f1", ago: 3 * hour, file: true), Row(name: "f2", ago: 4 * hour, file: true, signed: false),
          Row(name: "t1", ago: 5 * hour)], day, 2 * day, ["t1"]),
        ("catchup-serve-500-rows", numbered(1 ... 501) + [Row(name: "f1", ago: 4 * hour, file: true)],
         day, 2 * day, names(1 ... 500)),
        ("catchup-serve-512-kib",
         numbered(1 ... 374, bytes: 1_400) + [Row(name: "r375", ago: 3 * hour + 375, bytes: 1_000),
                                              Row(name: "r376", ago: 3 * hour + 376, bytes: 100)],
         day, 2 * day, names(1 ... 374)),
        ("catchup-serve-512-kib-exactly",
         numbered(1 ... 373, bytes: 1_400) + [Row(name: "r374", ago: 3 * hour + 374, bytes: 512 * 1024 - 373 * 1_400),
                                              Row(name: "r375", ago: 3 * hour + 375, bytes: 1)],
         day, 2 * day, names(1 ... 374)),
    ]

    /// The files of each serve case whose signed records a long part offers to the cap of its serve (GRP-28,
    /// DESIGN-ngc-signed-history-sync.md section 12 rule 4), newest first; none for a case not named.
    private static let serveFiles: [String: [String]] = [
        "catchup-serve-files": ["f1"],
        "catchup-serve-500-rows": ["f1"],
    ]

    /// A row a client holds of the group in catchup-since, `ago` seconds old: a text, a file or a system line.
    private struct Held {
        let ago: UInt64
        var kind = "text"
        var isPrivate = false
    }

    /// catchup-since: the rows a client holds of a group, and what it asks with: none, or the long form from that far
    /// back.
    private static let sinceCases: [(name: String, rows: [Held], want: String)] = [
        ("catchup-since-no-rows", [], "none"),
        ("catchup-since-130-minutes", [Held(ago: 130 * minute)], "none"),
        ("catchup-since-away", [Held(ago: 130 * minute + 1), Held(ago: 5 * hour)], "since now - 8101"),
        ("catchup-since-a-day", [Held(ago: 30 * hour)], "since now - 86400"),
        ("catchup-since-system", [Held(ago: 10 * minute, kind: "system"), Held(ago: 5 * hour)], "since now - 18300"),
        ("catchup-since-private", [Held(ago: 10 * minute, isPrivate: true), Held(ago: 5 * hour, kind: "file")],
         "since now - 18300"),
    ]

    /// catchup-start: the seconds since the last catch-up of the group (nil: none), its since and the sinces of the
    /// run; whether a client starts one.
    private static let startCases: [(name: String, lastAgo: Double?, since: Int64, run: [Int64], want: Bool)] = [
        ("catchup-start-first", nil, 100, [], true),
        ("catchup-start-within-30-min", Double(30 * minute - 1), 200, [100], false),
        ("catchup-start-after-30-min", Double(30 * minute), 200, [100], true),
        ("catchup-start-same-since", Double(2 * hour), 100, [100], false),
    ]

    /// A member of catchup-ask: online or not, and its key known or not.
    typealias Member = (name: String, online: Bool, known: Bool)

    /// catchup-ask: the members in the order listed, and the seconds after it was asked that a member's answer comes;
    /// whom the catch-up asks, two at a time, and why it ends.
    private static let askCases: [(name: String, members: [Member], answers: [String: TimeInterval], want: String)] = [
        ("catchup-ask-first-pair", reachable(4), ["m2": 30], "m1 m2, answered"),
        ("catchup-ask-next-pair", reachable(4), ["m3": 10], "m1 m2 | m3 m4, answered"),
        ("catchup-ask-at-60-s", reachable(4), ["m1": 60], "m1 m2, answered"),
        ("catchup-ask-late-row", reachable(4), ["m1": 70], "m1 m2 | m3 m4, answered"),
        ("catchup-ask-three-pairs", reachable(8), [:], "m1 m2 | m3 m4 | m5 m6, three pairs"),
        ("catchup-ask-known-online",
         [("m1", true, false), ("m2", false, true), ("m3", true, true), ("m4", true, true), ("m5", true, true)], [:],
         "m3 m4 | m5, no one left"),
        ("catchup-ask-nobody", [("m1", true, false), ("m2", true, false)], [:], "no one left"),
    ]

    /// The members m1 to m`count`, online and known.
    private static func reachable(_ count: Int) -> [Member] {
        return (1 ... count).map { (name: "m\($0)", online: true, known: true) }
    }

    private static let asker = String(repeating: "A5", count: 32)
    private static let author = String(repeating: "B7", count: 32)

    /// The cases here are the vectors' own, by name.
    func testTheCasesAreThoseOfTheSharedVectors() throws {
        let vectors = try GroupFileVectors.vectorsFile()
        let names = Self.take.map { $0.name } + Self.readCases.map { $0.name } + Self.partCases.map { $0.name }
            + Self.serveCases.map { $0.name } + Self.sinceCases.map { $0.name } + Self.startCases.map { $0.name }
            + Self.askCases.map { $0.name }
        for name in names {
            XCTAssertTrue(vectors.contains("\"\(name)\""), "\(name) is not in ngc_histsync_vectors.py")
        }
    }

    /// A row of the history is taken by its age as the take cases say: up to 200 minutes, and older up to a day and 5
    /// minutes when its author's signature proves it; never more than 5 minutes ahead of the clock. A row older than
    /// 130 minutes never notifies, and on iOS no row of the history does.
    func testARowIsTakenByItsAgeAsTheTakeCasesSay() {
        for c in Self.take {
            let at = c.age >= 0 ? Self.now - UInt64(c.age) : Self.now + UInt64(-c.age)
            let age = OCTNgcHistoryCatchUp.age(ofRowAt: at, now: Self.now)
            let taken = age == .taken || (age == .proved && c.proved)
            let got = !taken ? "drop" : (c.age > Int64(130 * Self.minute) ? "take, silent" : "take")
            XCTAssertEqual(got, c.want, c.name)
        }
        // A time of 8 bytes with its top bit set is far ahead, not before 1970.
        XCTAssertEqual(OCTNgcHistoryCatchUp.age(ofRowAt: UInt64(1) << 63 | 5, now: Self.now), .dropped)
        XCTAssertEqual(OCTNgcHistoryCatchUp.age(ofRowAt: 0, now: Self.now), .dropped)
    }

    /// A server reads a request as the read cases say: exactly 16 bytes are the long form, any other length from 8 on
    /// the plain one; a since ahead of its clock the plain one too, and one more than a day back a day back.
    func testAServerReadsARequestAsTheReadCasesSay() {
        for c in Self.readCases {
            var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x01]
            if let since = c.since {
                bytes += (0 ..< 8).map { UInt8(truncatingIfNeeded: since >> UInt64(56 - 8 * $0)) }
            }
            if c.more < 0 {
                bytes.removeLast(-c.more)
            }
            else {
                bytes += [UInt8](repeating: 0, count: c.more)
            }
            XCTAssertEqual(OCTNgcHistoryCatchUp.since(ofRequest: Data(bytes), now: Self.now),
                           c.want ?? kOCTNgcHistoryCatchUpNoRequest, c.name)
        }
        XCTAssertEqual(kOCTNgcHistoryCatchUpPlain, -1)
        var record: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x02]
        record += [UInt8](repeating: 0, count: 8)
        XCTAssertEqual(OCTNgcHistoryCatchUp.since(ofRequest: Data(record), now: Self.now),
                       kOCTNgcHistoryCatchUpNoRequest, "a 01 02 is no request")
    }

    /// A serve sends its parts as the parts cases say: the 130 minutes 20 s after the last serve to the member, the
    /// long part of a long request 30 minutes after the last one to it, within the 20 s alone; a last time ahead of
    /// the clock holds nothing back. Each member of each group apart, and no long part to a member whose key is not
    /// known.
    func testAServeSendsItsPartsAsThePartsCasesSay() {
        let member = "0:" + Self.asker
        for c in Self.partCases {
            let served = NSMutableDictionary()
            let longParts = NSMutableDictionary()
            if let ago = c.lastServe {
                served[member] = NSNumber(value: Double(Self.now) - ago)
            }
            if let ago = c.lastLongPart {
                longParts[member] = NSNumber(value: Double(Self.now) - ago)
            }
            XCTAssertEqual(Self.partsSent(long: c.long, member: member, served: served, longParts: longParts), c.want,
                           c.name)
        }
        let served = NSMutableDictionary()
        let longParts = NSMutableDictionary()
        XCTAssertEqual(Self.partsSent(long: true, member: member, served: served, longParts: longParts), "recent, long")
        XCTAssertEqual(Self.partsSent(long: true, member: member, served: served, longParts: longParts), "none")
        XCTAssertEqual(Self.partsSent(long: true, member: "0:" + Self.author, served: served, longParts: longParts),
                       "recent, long")
        XCTAssertEqual(Self.partsSent(long: true, member: "1:" + Self.asker, served: served, longParts: longParts),
                       "recent, long")
        XCTAssertEqual(Self.partsSent(long: true, member: "1:id7", known: false, served: served, longParts: longParts),
                       "recent")
    }

    /// The times of the last long parts are never cleared, which would give every member kept another long part at
    /// once: while all 2000 members kept are within their 30 minutes, any other member gets none; 30 minutes on, the
    /// members whose time is over make room.
    func testAFullMapOfLongPartsGivesNoneAgainWithinTheirThirtyMinutes() {
        let longParts = NSMutableDictionary()
        let start = Double(Self.now)
        XCTAssertTrue(OCTNgcHistoryCatchUp.claimLongPart(of: "first", now: start, longParts: longParts))
        for i in 1 ..< 2000 {
            XCTAssertTrue(OCTNgcHistoryCatchUp.claimLongPart(of: "member-\(i)", now: start + 60, longParts: longParts))
        }
        XCTAssertEqual(longParts.count, Int(kOCTNgcHistoryCatchUpTrackedMembers))
        XCTAssertFalse(OCTNgcHistoryCatchUp.claimLongPart(of: "fresh", now: start + 120, longParts: longParts),
                       "a member not kept got a long part while every member kept is within its 30 minutes")
        XCTAssertFalse(OCTNgcHistoryCatchUp.claimLongPart(of: "member-7", now: start + 120, longParts: longParts),
                       "a member kept got another long part within its 30 minutes")
        XCTAssertEqual(longParts.count, Int(kOCTNgcHistoryCatchUpTrackedMembers))

        let later = start + kOCTNgcHistoryCatchUpLongPartGap
        XCTAssertTrue(OCTNgcHistoryCatchUp.claimLongPart(of: "fresh", now: later, longParts: longParts),
                      "the member whose 30 minutes are over made no room")
        XCTAssertNil(longParts["first"], "the member whose 30 minutes are over is still kept")
        XCTAssertFalse(OCTNgcHistoryCatchUp.claimLongPart(of: "second-fresh", now: later, longParts: longParts),
                       "a member got the place of another kept within its 30 minutes")
        XCTAssertEqual(longParts.count, Int(kOCTNgcHistoryCatchUpTrackedMembers))
    }

    /// A long part holds the texts the serve cases say, newest first: after since and the first sight, 130 minutes old
    /// or older, only with its 02 02, never private, edited, second-hand, ending or the asker's own; at most 500 texts
    /// and 512 KiB, ending at the first that would pass either. Its files by the same rules, also after the texts end;
    /// the cap of the serve sends a signed record of each alone (GroupFileRecordServeTests).
    func testALongPartHoldsTheRowsTheServeCasesSay() {
        for c in Self.serveCases {
            let firstSeen = c.firstSeenAgo.map { Double(Self.now - $0) } ?? 0
            let part = OCTNgcHistoryLongPart(askerPubHex: Self.asker, since: Self.now - c.sinceAgo,
                                             now: Double(Self.now), firstSeen: firstSeen)
            var taken: [String] = []
            var files: [String] = []
            for row in c.rows.sorted(by: { $0.ago < $1.ago }) {
                let author = row.asker ? Self.asker : Self.author
                let served = !row.isPrivate && row.firstHand && !row.ends
                if row.file {
                    if part.takesFile(at: Double(Self.now - row.ago), author: author, served: served,
                                      edited: row.edited), row.signed {
                        files.append(row.name)
                    }
                }
                else if part.takesText(at: Double(Self.now - row.ago), author: author, served: served,
                                       edited: row.edited, signedCopy: row.signed, bytes: UInt(row.bytes)) {
                    taken.append(row.name)
                }
            }
            XCTAssertEqual(taken, c.want, c.name)
            XCTAssertEqual(files, Self.serveFiles[c.name] ?? [], c.name)
            XCTAssertEqual(part.readsRows, c.firstSeenAgo != nil, c.name)
        }
    }

    /// A long part holds a file by the rules of a text but its 02 02 and the caps of the texts: after the later of
    /// since and the first sight, 130 minutes old or older, of an author, never edited, one the serve does not send or
    /// the asker's own; also once the texts are full. None for a member never seen.
    func testALongPartHoldsAFileByTheRulesOfATextButItsCaps() {
        let now = Double(Self.now)
        let after = now - Double(8 * Self.hour)
        let until = now - Double(130 * Self.minute)
        let part = OCTNgcHistoryLongPart(askerPubHex: Self.asker, since: Self.now - Self.day, now: now,
                                         firstSeen: after)
        XCTAssertTrue(part.takesFile(at: until, author: Self.author, served: true, edited: false))
        XCTAssertFalse(part.takesFile(at: until + 1, author: Self.author, served: true, edited: false),
                       "a file within the 130 minutes")
        XCTAssertFalse(part.takesFile(at: after, author: Self.author, served: true, edited: false),
                       "a file of the first sight")
        XCTAssertTrue(part.takesFile(at: after + 1, author: Self.author, served: true, edited: false))
        XCTAssertFalse(part.takesFile(at: until - 1, author: Self.asker.lowercased(), served: true, edited: false),
                       "the asker's own file")
        XCTAssertFalse(part.takesFile(at: until - 1, author: nil, served: true, edited: false), "a file of no author")
        XCTAssertFalse(part.takesFile(at: until - 1, author: Self.author, served: false, edited: false),
                       "a file the serve does not send")
        XCTAssertFalse(part.takesFile(at: until - 1, author: Self.author, served: true, edited: true), "an edited file")

        XCTAssertFalse(part.takesText(at: until - 2, author: Self.author, served: true, edited: false, signedCopy: true,
                                      bytes: kOCTNgcHistoryCatchUpLongBytes + 1))
        XCTAssertTrue(part.full)
        XCTAssertTrue(part.takesFile(at: until - 3, author: Self.author, served: true, edited: false),
                      "a file once the texts are full")
        XCTAssertEqual(part.files, 3)
        XCTAssertEqual(part.texts, 0)

        let never = OCTNgcHistoryLongPart(askerPubHex: Self.asker, since: Self.now - Self.day, now: now, firstSeen: 0)
        XCTAssertFalse(never.takesFile(at: until - 1, author: Self.author, served: true, edited: false),
                       "a file for a member never seen")
    }

    /// A long part reads no row for a member never seen, one first seen within the 130 minutes, a since within them or
    /// a member of no key; else the rows after the later of since and the first sight, to the 130 minutes.
    func testALongPartReadsRowsOnlyWhenTheyCanBeThere() {
        let now = Double(Self.now)
        func part(since: UInt64, firstSeen: Double, asker: String? = Self.asker) -> OCTNgcHistoryLongPart {
            return OCTNgcHistoryLongPart(askerPubHex: asker, since: since, now: now, firstSeen: firstSeen)
        }
        XCTAssertFalse(part(since: Self.now - Self.day, firstSeen: 0).readsRows, "a member never seen")
        XCTAssertFalse(part(since: Self.now - Self.day, firstSeen: now - Double(Self.hour)).readsRows,
                       "a member first seen within the 130 minutes")
        XCTAssertFalse(part(since: Self.now - Self.hour, firstSeen: now - Double(2 * Self.day)).readsRows,
                       "a since within the 130 minutes")
        XCTAssertFalse(part(since: Self.now - Self.day, firstSeen: now - Double(2 * Self.day), asker: nil).readsRows,
                       "a member of no key")
        let seen = part(since: Self.now - Self.day, firstSeen: now - Double(5 * Self.hour))
        XCTAssertTrue(seen.readsRows)
        XCTAssertEqual(seen.after, now - Double(5 * Self.hour))
        XCTAssertEqual(seen.until, now - Double(130 * Self.minute))
        XCTAssertEqual(part(since: Self.now - 3 * Self.hour, firstSeen: now - Double(2 * Self.day)).after,
                       now - Double(3 * Self.hour))
        XCTAssertEqual(kOCTNgcHistoryCatchUpLongPartRead, 4 * kOCTNgcHistoryCatchUpLongRows)
        XCTAssertEqual(kOCTNgcHistoryCatchUpLongPartRead, 2000)
        XCTAssertEqual(kOCTNgcHistoryCatchUpLongBytes, 512 * 1024)
    }

    // MARK: - Asking for it (rule 35)

    /// The long request is the frozen packet: the plain request, then since in 8 bytes, big-endian; a server reads its
    /// since back.
    func testTheLongRequestIsTheFrozenPacket() {
        XCTAssertEqual(OCTNgcHistoryCatchUp.longRequest(since: 0x0000_0001_0000_0001),
                       Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x01, 0, 0, 0, 1, 0, 0, 0, 1]))
        let since = Self.now - 3 * Self.hour
        XCTAssertEqual(OCTNgcHistoryCatchUp.since(ofRequest: OCTNgcHistoryCatchUp.longRequest(since: since),
                                                  now: Self.now), Int64(since))
    }

    /// A client starts a catch-up as the start cases say: once in 30 minutes for a group, and once a run for a since. A
    /// last start ahead of the clock holds nothing back.
    func testAClientStartsACatchUpAsTheStartCasesSay() {
        let now = Double(Self.now)
        for c in Self.startCases {
            XCTAssertEqual(OCTNgcHistoryCatchUp.mayStartCatchUp(from: c.since,
                                                                lastStart: c.lastAgo.map { NSNumber(value: now - $0) },
                                                                now: now,
                                                                sincesRun: Set(c.run.map { NSNumber(value: $0) })),
                           c.want, c.name)
        }
        XCTAssertTrue(OCTNgcHistoryCatchUp.mayStartCatchUp(from: 200, lastStart: NSNumber(value: now + 1), now: now,
                                                           sincesRun: [NSNumber(value: 100)]))
        XCTAssertEqual(kOCTNgcHistoryCatchUpGap, Double(30 * Self.minute))
    }

    /// A catch-up asks as the ask cases say, the client running it: two members online whose key it knows, the next
    /// two 60 s on while no row older than 130 minutes its author's signature proves came from one it asked, three
    /// pairs at most; a row from one asked before ends it at the next look, and one in the 60th second still counts.
    func testACatchUpAsksAsTheAskCasesSay() {
        for c in Self.askCases {
            let phone = Self.phone(c.members)
            phone.newest = phone.now - Double(5 * Self.hour)
            phone.answers = c.answers
            phone.requestAndRun()
            phone.run(until: phone.now + Double(10 * Self.minute))
            XCTAssertEqual(phone.ended.count, 1, c.name)
            let end = phone.ended.joined(separator: ", ")
            XCTAssertEqual(phone.pairs.isEmpty ? end : phone.pairs + ", " + end, c.want, c.name)
        }
    }

    /// A catch-up starts in a public group whose newest row is more than 130 minutes old, from that row less 5 minutes;
    /// once in 30 minutes, and once a run for one since.
    func testACatchUpStartsInAPublicGroupAfter130MinutesOnceIn30MinutesAndOnceForASince() {
        let phone = Self.phone(Self.reachable(4))
        // The newest row 130 minutes old as the client looks, or a group that is not public: no long request.
        phone.newest = phone.now + kOCTNgcHistoryCatchUpStartDelay - Double(130 * Self.minute)
        phone.requestAndRun()
        phone.newest = phone.now - Double(3 * Self.hour)
        phone.isPublic = false
        phone.requestAndRun()
        XCTAssertEqual(phone.pairs, "")
        XCTAssertEqual(phone.ended, [])

        // A second older: since is the newest row less 5 minutes.
        phone.isPublic = true
        phone.newest = phone.now + kOCTNgcHistoryCatchUpStartDelay - Double(130 * Self.minute) - 1
        let started = phone.requestAndRun()
        phone.run(until: started + Double(5 * Self.minute))
        XCTAssertEqual(phone.pairs, "m1 m2 | m3 m4")
        XCTAssertEqual(phone.ended, ["no one left"])
        let first = UInt64(phone.newest) - 5 * Self.minute
        XCTAssertEqual(phone.asked.first?.since, first)
        // Not again within 30 minutes, though the newest row moved on.
        phone.newest += 1
        phone.run(until: started + kOCTNgcHistoryCatchUpGap - 0.001 - kOCTNgcHistoryCatchUpStartDelay)
        phone.requestAndRun()
        XCTAssertEqual(phone.asked.count, 4)
        // Past them, for that since.
        let second = phone.requestAndRun()
        XCTAssertEqual(phone.asked.count, 6)
        XCTAssertEqual(phone.asked[4].since, first + 1)
        // Not for the since of the first again, in this run.
        phone.newest -= 1
        phone.run(until: second + Double(31 * Self.minute))
        phone.requestAndRun()
        XCTAssertEqual(phone.asked.count, 8)
        XCTAssertEqual(phone.ended.count, 2)
    }

    /// A catch-up that finds nobody to ask has not started: the same since starts one once a member whose key is known
    /// is online. The client reads the newest row as the first request goes and looks 10 s on, once for the requests
    /// meanwhile (GRP-32).
    func testACatchUpThatFindsNobodyToAskHasNotStartedAndTheRequestsMeanwhileLookOnce() {
        let phone = Self.phone([("m1", true, false), ("m2", false, true)])
        phone.newest = phone.now - Double(5 * Self.hour)
        let start = phone.now
        phone.client.requested(groupNumber: phone.groupNumber)
        XCTAssertEqual(phone.newestReads, 1)
        phone.client.requested(groupNumber: phone.groupNumber)
        phone.run(until: start + kOCTNgcHistoryCatchUpStartDelay - 0.001)
        phone.client.requested(groupNumber: phone.groupNumber)
        XCTAssertEqual(phone.newestReads, 1)
        XCTAssertEqual(phone.ended, [])
        phone.run(until: start + kOCTNgcHistoryCatchUpStartDelay)
        XCTAssertEqual(phone.newestReads, 1)
        XCTAssertEqual(phone.ended, ["no one left"])
        // A member whose key is known comes online a minute on.
        phone.online.append("m2")
        phone.run(until: phone.now + 60)
        phone.requestAndRun()
        XCTAssertEqual(phone.pairs, "m2")
    }

    /// A look starts from the newest row as the first request went, not from one the serves of the 130 minutes brought
    /// before the client looks (GRP-32).
    func testTheNewestRowIsTheOneAsTheRequestGoesNotOneThatCameBeforeTheClientLooks() {
        let phone = Self.phone(Self.reachable(4))
        phone.newest = phone.now - Double(5 * Self.hour)
        phone.client.requested(groupNumber: phone.groupNumber)
        // The serves of the 130 minutes brought a row 10 minutes old before it looks.
        phone.newest = phone.now - Double(10 * Self.minute)
        phone.run(until: phone.now + kOCTNgcHistoryCatchUpStartDelay)
        XCTAssertEqual(phone.pairs, "m1 m2")
        XCTAssertEqual(phone.asked.first?.since, Self.now - 5 * Self.hour - 5 * Self.minute)
    }

    /// A look that finds nobody to ask keeps the row it read, and a later look starts from the older of that row and
    /// its own: after looks that found nobody, from the oldest row they read, as the rows that came in between are
    /// newer than the absence.
    func testALookAfterOnesThatFoundNobodyToAskStartsFromTheOldestRowTheyRead() {
        let phone = Self.phone([("m1", true, false), ("m2", false, true)])
        phone.newest = phone.now - Double(5 * Self.hour)
        phone.requestAndRun()
        XCTAssertEqual(phone.ended, ["no one left"])
        // The serves of the 130 minutes bring a row 10 minutes old; a minute on, a look finds nobody to ask again.
        phone.newest = phone.now - Double(10 * Self.minute)
        phone.run(until: phone.now + 60)
        phone.requestAndRun()
        XCTAssertEqual(phone.ended, ["no one left", "no one left"])
        // A member whose key is known comes online: the look starts from the row the first look read.
        phone.online.append("m2")
        phone.run(until: phone.now + 60)
        phone.requestAndRun()
        XCTAssertEqual(phone.pairs, "m2")
        XCTAssertEqual(phone.asked.first?.since, Self.now - 5 * Self.hour - 5 * Self.minute)
    }

    /// A look that asks nothing as its row is of the 130 minutes keeps nothing: 40 minutes on, that row is older than
    /// them, and a look from a newest row 10 minutes old asks nothing though a member whose key is known is online.
    func testALookThatAskedNothingAsItsRowWasOfThe130MinutesKeepsNothing() {
        let phone = Self.phone([("m1", true, false), ("m2", false, true)])
        phone.newest = phone.now - Double(100 * Self.minute)
        phone.requestAndRun()
        XCTAssertEqual(phone.ended, [])
        phone.online.append("m2")
        phone.run(until: phone.now + Double(40 * Self.minute))
        phone.newest = phone.now - Double(10 * Self.minute)
        phone.requestAndRun()
        XCTAssertEqual(phone.pairs, "")
        XCTAssertEqual(phone.ended, [])
    }

    /// The row kept goes once a catch-up starts from it: past the 30 minutes of that one, a look from a newest row 10
    /// minutes old asks nothing.
    func testTheRowKeptIsForgottenOnceACatchUpStartsFromIt() {
        let phone = Self.phone([("m1", true, false), ("m2", false, true)])
        phone.newest = phone.now - Double(30 * Self.hour)
        phone.requestAndRun()
        XCTAssertEqual(phone.ended, ["no one left"])
        // A member whose key is known comes online, and the serves brought a row 10 minutes old: asked from a day back.
        phone.online.append("m2")
        phone.newest = phone.now - Double(10 * Self.minute)
        phone.run(until: phone.now + 60)
        let started = phone.requestAndRun()
        XCTAssertEqual(phone.pairs, "m2")
        XCTAssertEqual(phone.asked.first?.since, UInt64(started) - Self.day)
        phone.run(until: started + Double(31 * Self.minute))
        phone.newest = phone.now - Double(10 * Self.minute)
        phone.requestAndRun()
        XCTAssertEqual(phone.pairs, "m2")
    }

    /// The answer of a catch-up is a row older than 130 minutes its author's signature proves, from a member it asked,
    /// in its group: it ends the catch-up as it comes, and its next look asks nobody.
    func testTheAnswerIsAProvedRowOlderThan130MinutesFromAMemberItAsked() {
        let phone = Self.phone(Self.reachable(4))
        phone.newest = phone.now - Double(5 * Self.hour)
        phone.requestAndRun()
        XCTAssertEqual(phone.pairs, "m1 m2")
        let group = phone.groupNumber
        let now = UInt64(phone.now)
        phone.client.rowCame(groupNumber: group, from: "m2", at: now - 130 * Self.minute)
        phone.client.rowCame(groupNumber: group, from: "m3", at: now - 3 * Self.hour)
        phone.client.rowCame(groupNumber: group + 1, from: "m1", at: now - 3 * Self.hour)
        phone.client.rowCame(groupNumber: group, from: nil, at: now - 3 * Self.hour)
        phone.client.rowCame(groupNumber: group, from: "m1", at: now + 60)
        XCTAssertEqual(phone.ended, [])
        phone.client.rowCame(groupNumber: group, from: "M2", at: now - 130 * Self.minute - 1)
        XCTAssertEqual(phone.ended, ["answered"])
        phone.run(until: phone.now + Double(10 * Self.minute))
        XCTAssertEqual(phone.pairs, "m1 m2")
        XCTAssertEqual(phone.ended, ["answered"])
    }

    /// A phone of these members, the device of a client of its own.
    private static func phone(_ members: [Member]) -> CatchUpPhone {
        let phone = CatchUpPhone(now: Double(Self.now))
        phone.online = members.filter { $0.online }.map { $0.name }
        phone.known = Set(members.filter { $0.known }.map { $0.name })
        return phone
    }

    // MARK: - What a long part reads of the profile (OCTRealmManager)

    private static let groupNumber: UInt32 = 7
    private var directory: URL?

    override func tearDown() {
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        directory = nil
        super.tearDown()
    }

    /// A long part reads the texts and the files of the group it can hold, newest first: after the later of since and
    /// the first sight, to the 130 minutes, both to the second; never a private, system, waiting, second-hand, restored
    /// or edited row, the asker's own by the key frozen on it or kept with its file, one that ends in 60 s or less or
    /// has ended, nor one of another group.
    func testALongPartReadsOnlyTheRowsItCanHold() throws {
        let (realmManager, chat) = try profile()
        let other = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: Self.groupNumber + 1,
                                                                    chatIdHex: String(repeating: "D5", count: 32),
                                                                    groupName: "Another group",
                                                                    privacyState: .public))
        let now = Double(Self.now)
        let firstSeen = now - Double(8 * Self.hour)
        let until = now - Double(130 * Self.minute)
        let nowMs = Int64(Self.now) * 1000
        try store([
            text("at the 130 minutes", at: until, in: chat),
            text("a second within them", at: until + 1, in: chat),
            text("ours", at: until - 10, author: nil, in: chat),
            text("private", at: until - 20, in: chat) { $0.groupPrivateMessage = true },
            text("a system line", at: until - 30, in: chat) { $0.groupSystemMessage = true },
            text("waiting", at: until - 40, in: chat) { $0.groupPendingSend = true },
            text("second-hand", at: until - 50, in: chat) { $0.groupHistorySync = true },
            text("restored", at: until - 60, in: chat) { $0.restoredFromBackup = true },
            text("edited", at: until - 70, in: chat) { $0.edited = true },
            text("the asker's own", at: until - 80, author: Self.asker.lowercased(), in: chat),
            text("ending in 60 s", at: until - 90, in: chat) { $0.autoDeleteExpires = nowMs + 60_000 },
            text("ending in 61 s", at: until - 100, in: chat) { $0.autoDeleteExpires = nowMs + 61_000 },
            text("ended", at: until - 110, in: chat) { $0.autoDeleteExpires = nowMs - 1_000 },
            file("a file", at: until - 120, in: chat),
            file("the asker's own file", at: until - 125, in: chat) {
                $0.messageFile?.groupSenderPubkey = Self.asker.lowercased()
                $0.groupPrivatePeerPubkey = nil
            },
            text("of another group", at: until - 130, in: other),
            text("a second after the first sight", at: firstSeen + 1, in: chat),
            text("at the first sight", at: firstSeen, in: chat),
        ], into: realmManager)

        let part = OCTNgcHistoryLongPart(askerPubHex: Self.asker, since: Self.now - Self.day, now: now,
                                         firstSeen: firstSeen)
        var read: [String] = []
        let given = realmManager.groupHistoryLongPart(groupNumber: Self.groupNumber, part: part) { message in
            read.append(message.messageText?.text ?? message.messageFile?.fileName ?? "?")
            return true
        }
        XCTAssertEqual(read, ["at the 130 minutes", "ours", "ending in 61 s", "a file",
                              "a second after the first sight"])
        XCTAssertEqual(given, UInt(read.count))
    }

    /// A long part reads at most 2000 rows, the newest, and no more once the serve has what it holds; none at all for a
    /// member never seen.
    func testALongPartReadsAtMost2000RowsAndStopsWhenItIsFull() throws {
        let (realmManager, chat) = try profile()
        let now = Double(Self.now)
        let rows = try (1 ... 2005).map {
            try text(String(format: "r%04d", $0), at: now - Double(3 * Self.hour + UInt64($0)), in: chat)
        }
        try store(rows, into: realmManager)
        func part(firstSeen: TimeInterval) -> OCTNgcHistoryLongPart {
            return OCTNgcHistoryLongPart(askerPubHex: Self.asker, since: Self.now - Self.day, now: now,
                                         firstSeen: firstSeen)
        }

        var read: [String] = []
        XCTAssertEqual(realmManager.groupHistoryLongPart(groupNumber: Self.groupNumber,
                                                         part: part(firstSeen: now - Double(2 * Self.day))) {
            read.append($0.messageText?.text ?? "?")
            return true
        }, 2000)
        XCTAssertEqual(read, (1 ... 2000).map { String(format: "r%04d", $0) })

        var untilFull: [String] = []
        XCTAssertEqual(realmManager.groupHistoryLongPart(groupNumber: Self.groupNumber,
                                                         part: part(firstSeen: now - Double(2 * Self.day))) {
            untilFull.append($0.messageText?.text ?? "?")
            return untilFull.count < 3
        }, 3)
        XCTAssertEqual(untilFull, ["r0001", "r0002", "r0003"])

        XCTAssertEqual(realmManager.groupHistoryLongPart(groupNumber: Self.groupNumber, part: part(firstSeen: 0)) { _ in
            XCTFail("a row was read for a member never seen")
            return true
        }, 0)
    }

    /// The first sight of a member is read by its key in either case: 0 for a member this device keeps but never saw
    /// online, or does not keep.
    func testTheFirstSightOfAMemberIsReadByItsKey() throws {
        let (realmManager, chat) = try profile()
        let role = NSNumber(value: OCTToxGroupRole.user.rawValue)
        let seen = Double(Self.now) - Double(5 * Self.hour)
        realmManager.rememberGroupMembers([["publicKeyHex": Self.asker, "name": "Asker", "role": role, "online": true],
                                           ["publicKeyHex": Self.author, "name": "Author", "role": role,
                                            "online": false]],
                                          for: chat, at: seen)
        XCTAssertEqual(realmManager.groupMemberFirstSeen(chat: chat, key: Self.asker), seen)
        XCTAssertEqual(realmManager.groupMemberFirstSeen(chat: chat, key: Self.asker.lowercased()), seen)
        XCTAssertEqual(realmManager.groupMemberFirstSeen(chat: chat, key: Self.author), 0)
        XCTAssertEqual(realmManager.groupMemberFirstSeen(chat: chat, key: String(repeating: "C9", count: 32)), 0)
        XCTAssertEqual(realmManager.groupMemberFirstSeen(chat: chat, key: nil), 0)
        XCTAssertEqual(realmManager.groupMemberFirstSeen(chat: chat, key: "A5A5"), 0)
    }

    /// A client asks from its newest row as the since cases say, the profile reading it: the newest text or file of the
    /// group, of either direction, neither private nor a system line; past 130 minutes, from its time less 5 minutes,
    /// at most a day back. Each case is a group of its own.
    func testAClientAsksFromItsNewestRowAsTheSinceCasesSay() throws {
        let (realmManager, _) = try profile()
        let now = Double(Self.now)
        var rows: [OCTMessageAbstract] = []
        for (index, c) in Self.sinceCases.enumerated() {
            let chat = try group(Self.groupNumber + 1 + UInt32(index), of: realmManager)
            for held in c.rows {
                let at = now - Double(held.ago)
                if held.kind == "file" {
                    rows.append(try file("a file", at: at, in: chat))
                    continue
                }
                rows.append(try text(held.kind, at: at, in: chat) {
                    $0.groupSystemMessage = held.kind == "system"
                    $0.groupPrivateMessage = held.isPrivate
                })
            }
        }
        let ours = try group(Self.groupNumber + 20, of: realmManager)
        rows.append(try text("ours", at: now - Double(3 * Self.hour), author: nil, in: ours))
        try store(rows, into: realmManager)

        for (index, c) in Self.sinceCases.enumerated() {
            let newest = realmManager.groupNewestHistoryRow(groupNumber: Self.groupNumber + 1 + UInt32(index))
            let since = OCTNgcHistoryCatchUp.since(newestRowAt: newest, now: now)
            XCTAssertEqual(since == kOCTNgcHistoryCatchUpPlain ? "none" : "since now - \(Int64(Self.now) - since)",
                           c.want, c.name)
        }
        XCTAssertEqual(realmManager.groupNewestHistoryRow(groupNumber: Self.groupNumber + 20),
                       now - Double(3 * Self.hour), "a text of ours was not the newest row")
        XCTAssertEqual(realmManager.groupNewestHistoryRow(groupNumber: Self.groupNumber + 30), 0, "a group of no chat")
    }

    /// A profile of the test's own with a public group.
    private func profile() throws -> (OCTRealmManager, OCTChat) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("long-catch-up-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(
            databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let chat = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: Self.groupNumber,
                                                                   chatIdHex: String(repeating: "C4", count: 32),
                                                                   groupName: "Long catch-up",
                                                                   privacyState: .public))
        return (realmManager, chat)
    }

    /// Another public group of the profile, its chat id made of its number.
    private func group(_ number: UInt32, of realmManager: OCTRealmManager) throws -> OCTChat {
        return try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: number,
                                                               chatIdHex: String(format: "%064X", number),
                                                               groupName: "Group \(number)", privacyState: .public))
    }

    /// A text of a group's chat at `moment`: of the member whose key `author` its row froze (lower case), or ours
    /// (nil); `change` makes it what else it is.
    private func text(_ words: String, at moment: TimeInterval,
                      author: String? = GroupLongCatchUpTests.author.lowercased(), in chat: OCTChat,
                      change: (OCTMessageAbstract) -> Void = { _ in }) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.isDelivered = true
        text.messageId = 0x0102_0304
        text.groupPeerName = author == nil ? "" : "Author"
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.groupSenderPeerId = author == nil ? 0 : 9
        message.groupPrivatePeerPubkey = author
        message.dateInterval = moment
        message.sortTimestamp = moment
        message.messageText = text
        change(message)
        return message
    }

    /// A file of the member Author, all here; `change` makes it what else it is.
    private func file(_ name: String, at moment: TimeInterval, in chat: OCTChat,
                      change: (OCTMessageAbstract) -> Void = { _ in }) throws -> OCTMessageAbstract {
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.fileSize = OCTToxFileSize(1_000)
        file.fileType = .ready
        file.groupMsgIdHashHex = String(repeating: "8B", count: 32)
        file.groupSenderPubkey = Self.author
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.groupSenderPeerId = 9
        message.groupPrivatePeerPubkey = Self.author.lowercased()
        message.dateInterval = moment
        message.sortTimestamp = moment
        message.messageFile = file
        change(message)
        return message
    }

    /// The rows go into the profile in one write.
    private func store(_ rows: [OCTMessageAbstract], into realmManager: OCTRealmManager) throws {
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        for row in rows {
            realm.add(row)
        }
        try realm.commitWriteTransaction()
    }

    /// What a serve sends to a request, as OCTNgcGroupHistSync puts it together (handleHistoryRequestWithGroupNumber:):
    /// the 130 minutes 20 s after the last serve to the member, and the long part of a long request of a member known
    /// by its key 30 minutes after the last one to it.
    private static func partsSent(long: Bool, member: String, known: Bool = true, served: NSMutableDictionary,
                                  longParts: NSMutableDictionary) -> String {
        let now = Double(Self.now)
        let recent = OCTNgcHistoryCatchUp.isDue(after: served[member] as? NSNumber, gap: 20, now: now)
        let longPart = long && known && OCTNgcHistoryCatchUp.claimLongPart(of: member, now: now, longParts: longParts)
        if recent {
            served[member] = NSNumber(value: now)
        }
        let sent = [recent ? "recent" : nil, longPart ? "long" : nil].compactMap { $0 }
        return sent.isEmpty ? "none" : sent.joined(separator: ", ")
    }
}

/**
 A phone for the client of the long catch-up (OCTNgcHistoryCatchUpClient), kept in memory: its clock, the newest row of
 its group, the members online and whose keys it knows, the long requests it sent and the catch-ups that ended, and the
 client's one queue, which a test runs by hand (run(until:)). The answer a test sets for a member comes that many
 seconds after it was asked, before what the queue has due then, as a row 3 hours old. GroupLiveSignatureTests and
 GroupFileRecordClientTests put its client in the history sync, which then hands it the rows that came, and
 GroupLiveSignatureTests may have it read its newest row as the history sync reads it of the profile (readNewest).
 */
final class CatchUpPhone: NSObject, OCTNgcHistoryCatchUpDevice {
    let groupNumber: UInt32
    var now: TimeInterval
    var isPublic = true
    var newest: TimeInterval = 0
    /// Where the newest row is read instead of `newest`, when set.
    var readNewest: (() -> TimeInterval)?
    private(set) var newestReads = 0
    var online: [String] = []
    var known: Set<String> = []
    /// The seconds after it was asked that the answer of a member comes, by its name in lower case.
    var answers: [String: TimeInterval] = [:]
    /// Each long request: when, to whom (lower case), from when.
    private(set) var asked: [(at: TimeInterval, member: String, since: UInt64)] = []
    /// How each catch-up ended.
    private(set) var ended: [String] = []
    /// What is due on the client's queue: when, before the rest then (0) or not (1), in the order it came.
    private var due: [(at: TimeInterval, rank: Int, order: Int, block: () -> Void)] = []
    private var order = 0
    /// The phone's client, which keeps its phone weakly.
    private(set) lazy var client = OCTNgcHistoryCatchUpClient(device: self)

    init(now: TimeInterval, groupNumber: UInt32 = 3) {
        self.now = now
        self.groupNumber = groupNumber
        super.init()
    }

    /// The members asked, a pair by the time it was asked: "m1 m2 | m3 m4".
    var pairs: String {
        var times: [TimeInterval] = []
        var byTime: [TimeInterval: [String]] = [:]
        for request in asked {
            if byTime[request.at] == nil {
                times.append(request.at)
            }
            byTime[request.at, default: []].append(request.member)
        }
        return times.map { (byTime[$0] ?? []).joined(separator: " ") }.joined(separator: " | ")
    }

    /// A request for the history of its group, and the queue run until the look to start is done: its time.
    @discardableResult
    func requestAndRun() -> TimeInterval {
        client.requested(groupNumber: groupNumber)
        run(until: now + kOCTNgcHistoryCatchUpStartDelay)
        return now
    }

    /// Runs what is due until `until`, in its order, the clock with it.
    func run(until: TimeInterval) {
        while let next = due.indices.filter({ due[$0].at <= until })
            .min(by: { (due[$0].at, due[$0].rank, due[$0].order) < (due[$1].at, due[$1].rank, due[$1].order) }) {
            let item = due.remove(at: next)
            now = max(now, item.at)
            item.block()
        }
        now = max(now, until)
    }

    func catchUpNow() -> TimeInterval {
        return now
    }

    func catchUpIsPublic(groupNumber: UInt32) -> Bool {
        return isPublic
    }

    func catchUpNewestRow(groupNumber: UInt32) -> TimeInterval {
        newestReads += 1
        return readNewest?() ?? newest
    }

    func catchUpOnlineMembers(groupNumber: UInt32) -> [String] {
        return online
    }

    func catchUpKnows(member: String, groupNumber: UInt32) -> Bool {
        return known.contains(member)
    }

    func catchUpAsk(member: String, groupNumber: UInt32, since: UInt64) {
        let name = member.lowercased()
        asked.append((at: now, member: name, since: since))
        if let after = answers[name] {
            add(at: now + after, rank: 0) { [weak self] in
                guard let self = self else {
                    return
                }
                self.client.rowCame(groupNumber: groupNumber, from: member, at: UInt64(self.now) - 3 * 3600)
            }
        }
    }

    func catchUpEnded(groupNumber: UInt32, end: OCTNgcHistoryCatchUpEnd, pairs: UInt) {
        switch end {
        case .answered:
            ended.append("answered")
        case .threePairs:
            ended.append("three pairs")
        case .noOneLeft:
            ended.append("no one left")
        default:
            ended.append("going on")
        }
    }

    func catchUpSchedule(_ block: @escaping () -> Void, after delay: TimeInterval) {
        add(at: now + delay, rank: 1, block: block)
    }

    private func add(at: TimeInterval, rank: Int, block: @escaping () -> Void) {
        order += 1
        due.append((at: at, rank: rank, order: order, block: block))
    }
}
