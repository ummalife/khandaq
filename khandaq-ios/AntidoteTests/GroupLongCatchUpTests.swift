// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (docs/NETWORK.md C6, GRP-32): the long catch-up of a public group's history, case by case as the shared vectors
 write it (ngc_histsync_vectors.py, catchup-*), against its rules apart from the packets and the profile
 (OCTNgcHistoryCatchUp, OCTNgcHistoryLongPart). GroupLiveSignatureTests and GroupFileRecordClientTests run the rows of
 the take cases through the history sync of the groups submanager, and GroupLiveSignatureTests a long part through it
 and the profile.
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
    /// and the texts it holds, newest first. iOS serves no record of a file (02 53) yet: the files of the cases do not
    /// go, and take no place of a text.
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

    private static let asker = String(repeating: "A5", count: 32)
    private static let author = String(repeating: "B7", count: 32)

    /// The cases here are the vectors' own, by name.
    func testTheCasesAreThoseOfTheSharedVectors() throws {
        let vectors = try GroupFileVectors.vectorsFile()
        let names = Self.take.map { $0.name } + Self.readCases.map { $0.name } + Self.partCases.map { $0.name }
            + Self.serveCases.map { $0.name }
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
    /// and 512 KiB, ending at the first that would pass either.
    func testALongPartHoldsTheTextsTheServeCasesSay() {
        for c in Self.serveCases {
            let firstSeen = c.firstSeenAgo.map { Double(Self.now - $0) } ?? 0
            let part = OCTNgcHistoryLongPart(askerPubHex: Self.asker, since: Self.now - c.sinceAgo,
                                             now: Double(Self.now), firstSeen: firstSeen)
            var taken: [String] = []
            for row in c.rows.sorted(by: { $0.ago < $1.ago }) where !row.file {
                if part.takesText(at: Double(Self.now - row.ago), author: row.asker ? Self.asker : Self.author,
                                  served: !row.isPrivate && row.firstHand && !row.ends, edited: row.edited,
                                  signedCopy: row.signed, bytes: UInt(row.bytes)) {
                    taken.append(row.name)
                }
            }
            XCTAssertEqual(taken, c.want, c.name)
            XCTAssertEqual(part.readsRows, c.firstSeenAgo != nil, c.name)
        }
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

    /// A long part reads the texts of the group it can hold, newest first: after the later of since and the first
    /// sight, to the 130 minutes, both to the second; never a private, system, waiting, second-hand, restored or edited
    /// row, a file, the asker's own by the key frozen on it, one that ends in 60 s or less or has ended, nor one of
    /// another group.
    func testALongPartReadsOnlyTheTextsItCanHold() throws {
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
            text("of another group", at: until - 130, in: other),
            text("a second after the first sight", at: firstSeen + 1, in: chat),
            text("at the first sight", at: firstSeen, in: chat),
        ], into: realmManager)

        let part = OCTNgcHistoryLongPart(askerPubHex: Self.asker, since: Self.now - Self.day, now: now,
                                         firstSeen: firstSeen)
        var read: [String] = []
        let given = realmManager.groupHistoryLongPart(groupNumber: Self.groupNumber, part: part) { message in
            read.append(message.messageText?.text ?? "?")
            return true
        }
        XCTAssertEqual(read, ["at the 130 minutes", "ours", "ending in 61 s", "a second after the first sight"])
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

    /// A file of the member Author, all here.
    private func file(_ name: String, at moment: TimeInterval, in chat: OCTChat) throws -> OCTMessageAbstract {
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
