// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 6): the bytes of a row of the history that keeps its
 author's signature come from its sources, one at a time (OCTGroupFileSources): the member whose record made the row when
 it holds the file, the author, the other members that hold it. The member asked stays the source while it is one; bytes
 with another hash name the member that sent them; with no source left the file stops until a tap or a source comes. The
 order is that of the source cases of ngc_histsync_vectors.py, which Android's GroupFileSourcesTest runs too.
 */
final class GroupFileSourcesTests: XCTestCase {
    private static let group: UInt32 = 3
    private static let file = String(repeating: "5A", count: 32)
    private static let author = String(repeating: "AA", count: 32)
    private static let other = String(repeating: "BB", count: 32)
    private static let holder1 = String(repeating: "C1", count: 32)
    private static let holder2 = String(repeating: "C2", count: 32)
    private static let nowMs: UInt64 = 1_766_400_000_000

    private var sources = OCTGroupFileSources()
    private var inGroup: Set<String> = []

    override func setUp() {
        super.setUp()
        sources = OCTGroupFileSources()
        inGroup = [Self.author, Self.other, Self.holder1, Self.holder2]
    }

    /// The 15 source cases, each by its name in the vectors.
    func testTheSourcesOfAFileAreThoseOfTheSourceCases() throws {
        let vectors = try GroupFileVectors.vectorsFile()
        let nine = (1 ... 9).map { "holder-\($0)" }
        let cases: [(String, Case, [String])] = [
            ("source-relayer-first", Case(), ["relayer 02 54", "author 01 14", "holder-1 02 54"]),
            ("source-relayer-away", Case(inGroup: ["author", "holder-1"]), ["author 01 14", "holder-1 02 54"]),
            ("source-relayer-holds-not", Case(relayerHolds: false), ["author 01 14", "holder-1 02 54"]),
            ("source-author-away", Case(inGroup: ["relayer", "holder-1"]), ["relayer 02 54", "holder-1 02 54"]),
            ("source-wrong-bytes", Case(wrong: ["relayer"]), ["author 01 14", "holder-1 02 54"]),
            ("source-author-wrong-bytes", Case(wrong: ["author"]), ["relayer 02 54", "holder-1 02 54"]),
            ("source-silence", Case(silent: ["relayer"]), ["author 01 14", "holder-1 02 54"]),
            ("source-all-silent", Case(silent: ["relayer", "author", "holder-1"]), []),
            ("source-unsigned", Case(signed: false), ["author 01 14"]),
            ("source-unsigned-author-away", Case(signed: false, inGroup: ["relayer", "holder-1"]), []),
            ("source-eight-holders", Case(holders: nine, inGroup: ["author", "relayer"] + nine),
             ["relayer 02 54", "author 01 14"] + (1 ... 7).map { "holder-\($0) 02 54" }),
            ("source-author-relays", Case(relayer: "author", inGroup: ["author", "holder-1"]),
             ["author 01 14", "holder-1 02 54"]),
            ("source-named-twice", Case(holders: ["holder-1", "author", "relayer", "holder-1", "holder-2"],
                                        inGroup: ["author", "relayer", "holder-1", "holder-2"]),
             ["relayer 02 54", "author 01 14", "holder-1 02 54", "holder-2 02 54"]),
            ("source-asked-stays", Case(current: "author"), ["author 01 14", "relayer 02 54", "holder-1 02 54"]),
            ("source-asked-silent", Case(silent: ["relayer"], current: "relayer"), ["author 01 14", "holder-1 02 54"]),
        ]
        XCTAssertEqual(cases.count, 15)
        for (name, c, want) in cases {
            XCTAssertTrue(vectors.contains("\"\(name)\""), "\(name) is not in ngc_histsync_vectors.py")
            let order = OCTGroupFileSources.order(signed: c.signed, author: "author", relayer: c.relayer,
                                                  relayerHolds: c.relayerHolds, holders: c.holders)
            let got = OCTGroupFileSources.sources(order: order, inGroup: { c.inGroup.contains($0) }, wrong: c.wrong,
                                                  silent: c.silent, current: c.current)
            XCTAssertEqual(got.map { $0 + ($0 == "author" ? " 01 14" : " 02 54") }, want, name)
        }
    }

    func testARecordThatSaysItHoldsTheFileMakesItsMemberASourceInItsPlace() {
        // Before any record: its author alone.
        XCTAssertEqual(pick(), Self.author)

        sources = OCTGroupFileSources()
        // The record that made the row, then another member's; the author's own, one that does not hold the file and
        // one of a member named again change nothing.
        came(Self.other, holds: true, madeOrNamed: true)
        came(Self.holder1, holds: true, madeOrNamed: false)
        came(Self.author, holds: true, madeOrNamed: false)
        came(Self.holder2, holds: false, madeOrNamed: false)
        came(Self.other.lowercased(), holds: true, madeOrNamed: false)
        XCTAssertEqual(pick(), Self.other)
        inGroup.remove(Self.other)
        XCTAssertEqual(pick(), Self.author)
        inGroup.remove(Self.author)
        XCTAssertEqual(pick(), Self.holder1)
        inGroup.remove(Self.holder1)
        XCTAssertNil(pick())
        XCTAssertTrue(sources.stopped(inGroupNumber: Self.group, fileIdHex: Self.file))

        // At most 8 holders besides its author, the first that said so, for 24 hours from the first.
        sources = OCTGroupFileSources()
        inGroup.removeAll()
        let nine = (1 ... 9).map { String(repeating: String(format: "%02lX", 0xD0 + $0), count: 32) }
        came(Self.other, holds: true, madeOrNamed: true)
        for holder in nine {
            came(holder, holds: true, madeOrNamed: false)
        }
        inGroup.insert(nine[6])
        XCTAssertEqual(pick(), nine[6])
        inGroup = [nine[7]]
        XCTAssertNil(pick(), "the 9th member named is not kept")
        inGroup.insert(nine[6])
        XCTAssertEqual(pick(atMs: Self.nowMs + kOCTGroupFileSourcesHoldersKeptMs - 1), nine[6], "within a day")
        XCTAssertNil(pick(atMs: Self.nowMs + kOCTGroupFileSourcesHoldersKeptMs), "a day after the first, none")
        inGroup.insert(Self.author)
        XCTAssertEqual(pick(atMs: Self.nowMs + kOCTGroupFileSourcesHoldersKeptMs), Self.author)
    }

    func testTheMemberAskedStaysTheSourceWhileItIsOne() {
        came(Self.other, holds: true, madeOrNamed: true)
        came(Self.holder1, holds: true, madeOrNamed: false)
        inGroup.remove(Self.other)
        XCTAssertEqual(pick(), Self.author)
        // The first of the order back: the author keeps the file.
        inGroup.insert(Self.other)
        XCTAssertEqual(pick(), Self.author)
        XCTAssertEqual(sources.asked(inGroupNumber: Self.group, fileIdHex: Self.file), Self.author)
        XCTAssertTrue(hasSource())
        // Silent for a minute: the first of the order that is a source.
        sources.silent(inGroupNumber: Self.group, fileIdHex: Self.file)
        XCTAssertEqual(pick(), Self.other)
        sources.silent(inGroupNumber: Self.group, fileIdHex: Self.file)
        XCTAssertEqual(pick(), Self.holder1)
        sources.silent(inGroupNumber: Self.group, fileIdHex: Self.file)
        XCTAssertNil(pick())
        XCTAssertTrue(sources.stopped(inGroupNumber: Self.group, fileIdHex: Self.file))
        XCTAssertFalse(hasSource())

        // A tap, or a source that comes: from the first again.
        XCTAssertEqual(sources.files(ofGroupNumber: Self.group, memberKeyHex: Self.holder1), [Self.file])
        XCTAssertEqual(sources.files(ofGroupNumber: Self.group, memberKeyHex: Self.author.lowercased()), [Self.file])
        XCTAssertEqual(sources.files(ofGroupNumber: Self.group, memberKeyHex: Self.holder2), [])
        XCTAssertEqual(sources.files(ofGroupNumber: Self.group + 1, memberKeyHex: Self.holder1), [])
        sources.askedAgain(inGroupNumber: Self.group, fileIdHex: Self.file.lowercased())
        XCTAssertFalse(sources.stopped(inGroupNumber: Self.group, fileIdHex: Self.file))
        XCTAssertEqual(pick(), Self.other)
    }

    func testBytesWithAnotherHashNameTheMemberThatSentThem() {
        came(Self.other, holds: true, madeOrNamed: true)
        came(Self.holder1, holds: true, madeOrNamed: false)
        XCTAssertEqual(pick(), Self.other)
        bytesCome(from: Self.other, bytesHere: false)
        // Another source is asked only once the bytes of this one go.
        XCTAssertTrue(otherBytes(than: Self.author))
        XCTAssertFalse(otherBytes(than: Self.other.lowercased()))
        XCTAssertEqual(sources.bytesFrom(inGroupNumber: Self.group, fileIdHex: Self.file), Self.other)
        XCTAssertEqual(sources.wrongBytes(inGroupNumber: Self.group, fileIdHex: Self.file), Self.other)
        XCTAssertFalse(otherBytes(than: Self.author))
        XCTAssertEqual(pick(), Self.author)
        XCTAssertFalse(sources.files(ofGroupNumber: Self.group, memberKeyHex: Self.other).contains(Self.file))

        // The author's bytes too.
        bytesCome(from: Self.author, bytesHere: false)
        XCTAssertEqual(sources.wrongBytes(inGroupNumber: Self.group, fileIdHex: Self.file), Self.author)
        XCTAssertEqual(pick(), Self.holder1)
        // A tap asks from the first again, but not of a member that sent bytes with another hash.
        sources.askedAgain(inGroupNumber: Self.group, fileIdHex: Self.file)
        XCTAssertEqual(pick(), Self.holder1)

        // Bytes from before this run, or another member's with them, are nobody's: none is blamed for them.
        bytesCome(from: Self.holder1, bytesHere: true)
        XCTAssertFalse(otherBytes(than: Self.holder2))
        XCTAssertNil(sources.wrongBytes(inGroupNumber: Self.group, fileIdHex: Self.file))
        XCTAssertEqual(pick(), Self.holder1)
        bytesCome(from: Self.holder1, bytesHere: false)
        bytesCome(from: Self.holder1, bytesHere: true)
        XCTAssertTrue(otherBytes(than: Self.holder2))
        sources.bytesDropped(inGroupNumber: Self.group, fileIdHex: Self.file)
        XCTAssertFalse(otherBytes(than: Self.holder2))
        XCTAssertNil(sources.bytesFrom(inGroupNumber: Self.group, fileIdHex: Self.file))
    }

    func testABeginOfSuchARowComesFromTheSourceAskedAlone() {
        came(Self.other, holds: true, madeOrNamed: true)
        came(Self.holder2, holds: false, madeOrNamed: false)
        // Nothing asked yet: its author's BEGIN, as before.
        XCTAssertFalse(notAsked(from: Self.author))
        XCTAssertFalse(holderAsked(Self.other))
        XCTAssertEqual(pick(), Self.other)
        XCTAssertTrue(notAsked(from: Self.author))
        XCTAssertFalse(notAsked(from: Self.other.lowercased()))
        // A holder asked: its BEGIN may be taken, under what its author signed; not one not asked, nor the author by
        // this rule, nor a member whose record did not say it holds the file.
        XCTAssertTrue(holderAsked(Self.other.lowercased()))
        XCTAssertFalse(holderAsked(Self.holder1))
        XCTAssertFalse(holderAsked(Self.author))
        XCTAssertFalse(holderAsked(Self.holder2))
        inGroup.remove(Self.other)
        XCTAssertEqual(pick(), Self.author)
        XCTAssertFalse(holderAsked(Self.other), "asked no more")
        XCTAssertFalse(holderAsked(Self.author))

        // A file nobody asked for: any BEGIN, as before; no holder's.
        XCTAssertFalse(sources.notAsked(inGroupNumber: Self.group, fileIdHex: String(repeating: "0F", count: 32),
                                        fromKeyHex: Self.holder1))
        XCTAssertFalse(sources.holderAsked(inGroupNumber: Self.group, fileIdHex: String(repeating: "0F", count: 32),
                                           memberKeyHex: Self.holder1))
    }

    /// The files kept: 1024 at most, the least used going first.
    func testAtMost1024FilesAreKeptTheLeastUsedGoingFirst() {
        let ids = (0 ..< 1025).map { String(format: "%064lX", $0) }
        for (i, id) in ids.enumerated() {
            sources.recordCame(inGroupNumber: Self.group, fileIdHex: id, authorKeyHex: Self.author,
                               senderKeyHex: Self.other, holds: true, madeOrNamed: true, nowMs: Self.nowMs)
            if i == 1 {
                // The first is used again: the second is the least used now.
                XCTAssertNil(sources.asked(inGroupNumber: Self.group, fileIdHex: ids[0]))
            }
        }
        let kept = sources.files(ofGroupNumber: Self.group, memberKeyHex: Self.other)
        XCTAssertEqual(kept.count, 1024)
        XCTAssertFalse(kept.contains(ids[1]), "the least used went")
        XCTAssertTrue(kept.contains(ids[0]))
        XCTAssertTrue(kept.contains(ids[1024]))
    }

    // MARK: - Helpers

    /// A case of the sources: the defaults of source_case in ngc_histsync_vectors.py.
    private struct Case {
        var signed = true
        var relayer: String? = "relayer"
        var relayerHolds = true
        var holders = ["holder-1"]
        var inGroup = ["author", "relayer", "holder-1"]
        var wrong: [String] = []
        var silent: [String] = []
        var current: String?
    }

    private func came(_ member: String, holds: Bool, madeOrNamed: Bool) {
        sources.recordCame(inGroupNumber: Self.group, fileIdHex: Self.file, authorKeyHex: Self.author,
                           senderKeyHex: member, holds: holds, madeOrNamed: madeOrNamed, nowMs: Self.nowMs)
    }

    private func pick(atMs nowMs: UInt64 = GroupFileSourcesTests.nowMs) -> String? {
        let members = inGroup
        return sources.pick(inGroupNumber: Self.group, fileIdHex: Self.file, authorKeyHex: Self.author,
                            inGroup: { members.contains($0.uppercased()) }, nowMs: nowMs)
    }

    private func hasSource() -> Bool {
        let members = inGroup
        return sources.hasSource(inGroupNumber: Self.group, fileIdHex: Self.file, authorKeyHex: Self.author,
                                 inGroup: { members.contains($0.uppercased()) }, nowMs: Self.nowMs)
    }

    private func bytesCome(from member: String, bytesHere: Bool) {
        sources.bytesCome(inGroupNumber: Self.group, fileIdHex: Self.file, authorKeyHex: Self.author,
                          fromKeyHex: member, bytesHere: bytesHere)
    }

    private func otherBytes(than member: String) -> Bool {
        return sources.otherBytes(inGroupNumber: Self.group, fileIdHex: Self.file, thanKeyHex: member)
    }

    private func notAsked(from member: String) -> Bool {
        return sources.notAsked(inGroupNumber: Self.group, fileIdHex: Self.file, fromKeyHex: member)
    }

    private func holderAsked(_ member: String) -> Bool {
        return sources.holderAsked(inGroupNumber: Self.group, fileIdHex: Self.file, memberKeyHex: member)
    }
}
