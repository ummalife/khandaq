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

    // MARK: - The transfer asks them (OCTNgcGroupFileTransfer)

    /// A tap on such a row asks its sources one at a time, each alone, never the whole group: the relayer whose record
    /// said it holds the file with 02 54, then its author with 01 14, then a holder; each that sends nothing for a
    /// minute (rounds of 10 ms here) gives way, and with none left the file is given up as one its sender did not send.
    func testATapAsksTheSourcesOfTheRowOneAtATimeEachAlone() throws {
        let bed = try GroupFileTransferBed(name: "GroupFileSourcesTests", nackIntervalMs: 10)
        defer {
            bed.remove()
        }
        let file = GroupFileTransferBed.File()
        bed.record.members = [Self.other: 7, Self.author: 9, Self.holder1: 13]
        bed.record.sourced = file.sourced(author: Self.author)
        came(bed, Self.other, madeOrNamed: true)
        came(bed, Self.holder1, madeOrNamed: false)

        bed.fetch(file, author: Self.author)
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { bed.record.told.count >= 2 }, "\(bed.record.asked)")
        XCTAssertEqual(bed.record.asked, ["7 02 54 whole", "9 01 14 whole", "13 02 54 whole"])
        XCTAssertEqual(bed.record.told, ["not sent again " + Self.author, "dropped"])
        XCTAssertTrue(bed.record.toGroup.isEmpty, "the group is never asked (#126)")
    }

    /// The bytes of such a row come from the source asked alone: its author's BEGIN while another member is asked,
    /// that of a member not asked, and one that is not the name, the size and the tail its author signed take nothing,
    /// nor do the chunks after them. The BEGIN of the member asked binds the file to it, and the whole is told as its
    /// author's.
    func testTheBytesComeFromTheSourceAskedAloneAndTheRowStaysItsAuthors() throws {
        let bed = try GroupFileTransferBed(name: "GroupFileSourcesTests", nackIntervalMs: 200)
        defer {
            bed.remove()
        }
        let file = GroupFileTransferBed.File()
        bed.record.members = [Self.other: 7, Self.author: 9, Self.holder1: 13]
        bed.record.sourced = file.sourced(author: Self.author)
        came(bed, Self.other, madeOrNamed: true)
        came(bed, Self.holder1, madeOrNamed: false)
        bed.fetch(file, author: Self.author)
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 5) { !bed.record.asked.isEmpty })

        // Each with bytes of another file: had any been taken, the whole would have another hash and its member
        // would give way.
        let wrong = file.packets(data: file.otherData)
        bed.feed(wrong, peerId: 9, key: Self.author)
        bed.feed(wrong, peerId: 13, key: Self.holder1)
        bed.feed(file.packets(data: file.otherData, name: Data("renamed.pdf".utf8)), peerId: 7, key: Self.other)
        bed.feed(file.packets(data: file.otherData, tail: Data([0x01])), peerId: 7, key: Self.other)
        XCTAssertFalse(GroupFileTransferBed.within(seconds: 0.5) { !bed.record.arrived.isEmpty })
        XCTAssertEqual(bed.record.asked, ["7 02 54 whole"])
        XCTAssertNil(bed.transfer.sources.bytesFrom(inGroupNumber: 0, fileIdHex: file.idHex))
        for member in [Self.author, Self.holder1, Self.other] {
            XCTAssertTrue(bed.transfer.sources.files(ofGroupNumber: 0, memberKeyHex: member).contains(file.idHex),
                          "no bytes of \(member) were taken, so none had another hash")
        }

        bed.feed(file.packets(), peerId: 7, key: Self.other)
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 5) { !bed.record.arrived.isEmpty })
        let arrived = try XCTUnwrap(bed.record.arrived.first)
        XCTAssertEqual(arrived.sender.uppercased(), Self.author)
        XCTAssertEqual(arrived.msgIdHex.uppercased(), file.idHex)
        XCTAssertEqual(try Data(contentsOf: URL(fileURLWithPath: arrived.path)), file.data)
        XCTAssertEqual(bed.transfer.sources.bytesFrom(inGroupNumber: 0, fileIdHex: file.idHex), Self.other)
        XCTAssertEqual(bed.record.asked, ["7 02 54 whole"])
        XCTAssertTrue(bed.record.toGroup.isEmpty)
    }

    /// The whole of what the member asked sent has another hash: the bytes go, that member is not asked for the file
    /// again, and the next source is asked at once; the bytes of the author come whole.
    func testBytesWithAnotherHashGoAndTheirMemberIsNotAskedAgain() throws {
        let bed = try GroupFileTransferBed(name: "GroupFileSourcesTests", nackIntervalMs: 200)
        defer {
            bed.remove()
        }
        let file = GroupFileTransferBed.File()
        bed.record.members = [Self.other: 7, Self.author: 9]
        bed.record.sourced = file.sourced(author: Self.author)
        came(bed, Self.other, madeOrNamed: true)
        bed.fetch(file, author: Self.author)
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 5) { !bed.record.asked.isEmpty })

        // Its BEGIN as signed, its chunks of other bytes.
        var packets = file.packets()
        packets.replaceSubrange(1..., with: file.packets(data: file.otherData).dropFirst())
        bed.feed(packets, peerId: 7, key: Self.other)
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 5) { bed.record.asked.count >= 2 }, "\(bed.record.asked)")
        XCTAssertEqual(bed.record.asked, ["7 02 54 whole", "9 01 14 whole"])
        XCTAssertFalse(bed.transfer.sources.files(ofGroupNumber: 0, memberKeyHex: Self.other).contains(file.idHex))
        XCTAssertTrue(bed.record.arrived.isEmpty)

        bed.feed(file.packets(), peerId: 9, key: Self.author)
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 5) { !bed.record.arrived.isEmpty })
        let arrived = try XCTUnwrap(bed.record.arrived.first)
        XCTAssertEqual(arrived.sender.uppercased(), Self.author)
        XCTAssertEqual(try Data(contentsOf: URL(fileURLWithPath: arrived.path)), file.data)
        XCTAssertEqual(bed.record.asked, ["7 02 54 whole", "9 01 14 whole"])
    }

    /// A source is in the group only as a member toxcore has confirmed, as on Android (MED-16): toxcore drops a
    /// member silent for 58 s and lists them again at once, unconfirmed, while it tries to reach them. A tap asks a
    /// member that holds the file in place of such an author, and the author is not asked.
    func testATapAsksAHolderInPlaceOfAnAuthorToxcoreHasNotConfirmed() throws {
        let bed = try GroupFileTransferBed(name: "GroupFileSourcesTests", nackIntervalMs: 200)
        defer {
            bed.remove()
        }
        let file = GroupFileTransferBed.File()
        bed.record.members = [Self.author: 9, Self.holder1: 13]
        bed.record.unconfirmed = [9]
        bed.record.sourced = file.sourced(author: Self.author)
        came(bed, Self.holder1, madeOrNamed: false)

        bed.fetch(file, author: Self.author)
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 5) { !bed.record.asked.isEmpty })
        XCTAssertFalse(GroupFileTransferBed.within(seconds: 0.5) { bed.record.asked.count > 1 }, "\(bed.record.asked)")
        XCTAssertEqual(bed.record.asked, ["13 02 54 whole"])
        XCTAssertTrue(bed.record.toGroup.isEmpty, "the group is never asked (#126)")
    }

    /// The next source is one toxcore has confirmed too: an author it lists again unconfirmed is never asked, and the
    /// file stops once only such a source is left, as when none is in the group.
    func testTheNextSourceSkipsAnUnconfirmedAuthorAndTheFileStopsWithNoneLeft() throws {
        let bed = try GroupFileTransferBed(name: "GroupFileSourcesTests", nackIntervalMs: 10)
        defer {
            bed.remove()
        }
        let file = GroupFileTransferBed.File()
        bed.record.members = [Self.other: 7, Self.author: 9, Self.holder1: 13]
        bed.record.unconfirmed = [9]
        bed.record.sourced = file.sourced(author: Self.author)
        came(bed, Self.other, madeOrNamed: true)
        came(bed, Self.holder1, madeOrNamed: false)

        bed.fetch(file, author: Self.author)
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 10) { bed.record.told.count >= 2 }, "\(bed.record.asked)")
        XCTAssertEqual(bed.record.asked, ["7 02 54 whole", "13 02 54 whole"])
        XCTAssertEqual(bed.record.told, ["not sent again " + Self.author, "dropped"])
        XCTAssertTrue(bed.record.toGroup.isEmpty, "the group is never asked (#126)")
    }

    /// While toxcore has confirmed no source of the file, nobody is asked; once it confirms the author, the author
    /// alone is asked for the whole file.
    func testNobodyIsAskedUntilToxcoreConfirmsASource() throws {
        let bed = try GroupFileTransferBed(name: "GroupFileSourcesTests", nackIntervalMs: 200)
        defer {
            bed.remove()
        }
        let file = GroupFileTransferBed.File()
        bed.record.members = [Self.author: 9]
        bed.record.unconfirmed = [9]
        bed.record.sourced = file.sourced(author: Self.author)

        bed.fetch(file, author: Self.author)
        XCTAssertFalse(GroupFileTransferBed.within(seconds: 1) { !bed.record.alone.isEmpty }, "\(bed.record.asked)")

        bed.record.unconfirmed = []
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 3) { !bed.record.asked.isEmpty })
        XCTAssertEqual(bed.record.asked, ["9 01 14 whole"])
        XCTAssertTrue(bed.record.told.isEmpty, "\(bed.record.told)")
        XCTAssertTrue(bed.record.toGroup.isEmpty, "the group is never asked (#126)")
    }

    // MARK: - Helpers

    private func came(_ bed: GroupFileTransferBed, _ member: String, madeOrNamed: Bool) {
        bed.transfer.sources.recordCame(inGroupNumber: 0, fileIdHex: GroupFileTransferBed.File().idHex,
                                        authorKeyHex: Self.author, senderKeyHex: member, holds: true,
                                        madeOrNamed: madeOrNamed, nowMs: OCTGroupFileSourcesNowMs())
    }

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

/**
 KHANDAQ (GRP-28): a transfer of objcTox (OCTNgcGroupFileTransfer) wired as the app wires it, in group 0: the members in
 the group with their peers, what it sends to the group and to each member alone, and what it tells.
 */
final class GroupFileTransferBed {
    static let chunkPayload = 37_000 - 48

    /// What the transfer sent and told; any thread.
    final class Record {
        private let lock = NSLock()
        private var membersInGroup: [String: UInt32] = [:]
        private var unconfirmedPeers: Set<UInt32> = []
        private var sentToGroup: [Data] = []
        private var sentAlone: [(peer: UInt32, packet: Data)] = []
        private var arrivedFiles: [(sender: String, path: String, msgIdHex: String)] = []
        private var toldEvents: [String] = []
        private var sourcedBlock: ((String, String, Data) -> OCTNgcSourcedFile?)?

        /// The members in the group, by key, upper case, with their peers.
        var members: [String: UInt32] {
            get { return locked { membersInGroup } }
            set { locked { membersInGroup = newValue } }
        }

        /// The peers of `members` toxcore has not confirmed: it lists them again while it tries to reach them, and its
        /// list of the members of the group has them not. None by default.
        var unconfirmed: Set<UInt32> {
            get { return locked { unconfirmedPeers } }
            set { locked { unconfirmedPeers = newValue } }
        }

        /// The row of the history the file is, by its id, the member its BEGIN came from and the BEGIN.
        var sourced: ((String, String, Data) -> OCTNgcSourcedFile?)? {
            get { return locked { sourcedBlock } }
            set { locked { sourcedBlock = newValue } }
        }

        var toGroup: [Data] {
            return locked { sentToGroup }
        }

        var alone: [(peer: UInt32, packet: Data)] {
            return locked { sentAlone }
        }

        var arrived: [(sender: String, path: String, msgIdHex: String)] {
            return locked { arrivedFiles }
        }

        var told: [String] {
            return locked { toldEvents }
        }

        /// Each request that went to a member alone, "peer 01 14 whole" or "peer 02 54 3 chunks", one in a row.
        var asked: [String] {
            var asked: [String] = []
            for (peer, packet) in alone where packet.count >= 44 {
                let bytes = [UInt8](packet)
                let type = String(format: "%02x %02x", bytes[6], bytes[7])
                guard type == "01 14" || type == "02 54" else {
                    continue
                }
                let count = bytes[40 ..< 44].reduce(0) { $0 << 8 | Int($1) }
                let request = "\(peer) \(type) " + (count == 0 ? "whole" : "\(count) chunks")
                if asked.last != request {
                    asked.append(request)
                }
            }
            return asked
        }

        func peer(of key: String) -> UInt32 {
            return locked { membersInGroup[key.uppercased()] ?? 0 }
        }

        func isConfirmed(_ peer: UInt32) -> Bool {
            return locked { !unconfirmedPeers.contains(peer) }
        }

        func sent(toGroup packet: Data) {
            locked { sentToGroup.append(packet) }
        }

        func sent(_ packet: Data, to peer: UInt32) {
            locked { sentAlone.append((peer, packet)) }
        }

        func arrive(sender: String?, path: String, msgIdHex: String) {
            locked { arrivedFiles.append((sender ?? "", path, msgIdHex)) }
        }

        func tell(_ event: String) {
            locked { toldEvents.append(event) }
        }

        private func locked<T>(_ body: () -> T) -> T {
            lock.lock()
            defer {
                lock.unlock()
            }
            return body()
        }
    }

    /// A file of 2 chunks and 77 bytes of a member, its id, its name and the bytes of another file of its size.
    struct File {
        let id = Data((0 ..< 32).map { UInt8(0x60 + $0) })
        let data = GroupFileTransferBed.content(count: 2 * GroupFileTransferBed.chunkPayload + 77, multiplier: 13,
                                                 offset: 5)
        let otherData = GroupFileTransferBed.content(count: 2 * GroupFileTransferBed.chunkPayload + 77, multiplier: 17,
                                                      offset: 1)
        let name = Data("lecture.pdf".utf8)
        let created: UInt32 = 1_766_400_000
        let tail = Data()

        var idHex: String {
            return GroupFileVectors.hex(id).uppercased()
        }

        /// Its BEGIN of v1 as its author sends it, then its chunks.
        func packets(data: Data? = nil, name: Data? = nil, tail: Data? = nil) -> [Data] {
            return GroupFileTransferBed.packets(fileId: id, name: name ?? self.name, data: data ?? self.data,
                                                created: created, tail: tail ?? self.tail)
        }

        /// The row of the history `author` signed: its file is this one, a BEGIN as signed when it says its name, its
        /// size and its tail.
        func sourced(author: String) -> (String, String, Data) -> OCTNgcSourcedFile? {
            let file = self
            return { msgIdHex, _, begin in
                guard msgIdHex.caseInsensitiveCompare(file.idHex) == .orderedSame else {
                    return nil
                }
                let sourced = OCTNgcSourcedFile()
                sourced.authorKeyHex = author
                sourced.signedSha256 = GroupFileVectors.sha256(file.data)
                let signedBegin = file.packets()[0]
                sourced.beginAsSigned = begin.count == signedBegin.count
                    && begin.subdata(in: 44 ..< 307) == signedBegin.subdata(in: 44 ..< 307)
                    && begin.subdata(in: 315 ..< begin.count) == signedBegin.subdata(in: 315 ..< signedBegin.count)
                return sourced
            }
        }
    }

    let record: Record
    let directory: URL
    let transfer: OCTNgcGroupFileTransfer

    init(name: String, nackIntervalMs: UInt64 = 200) throws {
        let record = Record()
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("\(name)-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let path = directory.path
        let transfer = OCTNgcGroupFileTransfer(
            sendPacketBlock: { _, packet, _ in
                record.sent(toGroup: packet)
                return true
            },
            incomingFilesDirectory: { _ in path },
            incomingBegin: nil,
            incomingComplete: { _, _, sender, _, filePath, _, msgIdHex, _, _ in
                record.arrive(sender: sender, path: filePath, msgIdHex: msgIdHex)
            },
            transferProgressBlock: nil)
        transfer.nackIntervalMs = nackIntervalMs
        transfer.sendPrivatePacketBlock = { _, peer, packet, _ in
            record.sent(packet, to: peer)
            return true
        }
        transfer.peerIdForPublicKeyBlock = { _, key in record.peer(of: key) }
        transfer.peerConfirmedBlock = { _, peer in record.isConfirmed(peer) }
        transfer.incomingNotSentAgainBlock = { _, sender, _ in record.tell("not sent again " + (sender ?? "")) }
        transfer.incomingDroppedBlock = { _, _, _ in record.tell("dropped") }
        transfer.sourcedFileBlock = { _, msgIdHex, from, begin in record.sourced?(msgIdHex, from, begin) }
        self.record = record
        self.directory = directory
        self.transfer = transfer
    }

    func remove() {
        try? FileManager.default.removeItem(at: directory)
    }

    /// A tap on the row of `file` that `author` signed.
    func fetch(_ file: File, author: String) {
        transfer.fetchSourcedFile(withGroupNumber: 0, authorPublicKeyHex: author, fileName: "lecture.pdf",
                                  fileSize: UInt64(file.data.count), msgIdHex: file.idHex,
                                  signedSha256: GroupFileVectors.sha256(file.data))
    }

    /// `packets` come from the member `key`, at `peerId`, as the custom packet callback hands them over.
    func feed(_ packets: [Data], peerId: UInt32, key: String) {
        for packet in packets {
            transfer.handleIncomingPacket(withGroupNumber: 0, peerId: peerId, peerPublicKeyHex: key, data: packet)
        }
    }

    /// The BEGIN of v1 of `data` (created, the name field, size, chunk, count of chunks, tail), then its chunks.
    static func packets(fileId: Data, name: Data, data: Data, created: UInt32, tail: Data) -> [Data] {
        func head(_ type: UInt8) -> Data {
            var head = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, type])
            head.append(fileId)
            return head
        }
        var nameField = name.prefix(255)
        nameField.append(Data(count: 255 - nameField.count))
        let count = (data.count + chunkPayload - 1) / chunkPayload
        var begin = head(0x12)
        begin.append(contentsOf: GroupFileVectors.bigEndian(created))
        begin.append(nameField)
        begin.append(contentsOf: GroupFileVectors.bigEndian(UInt64(data.count)))
        begin.append(contentsOf: GroupFileVectors.bigEndian(UInt32(chunkPayload)))
        begin.append(contentsOf: GroupFileVectors.bigEndian(UInt32(count)))
        begin.append(tail)
        var packets = [begin]
        for index in 0 ..< count {
            let part = data.subdata(in: index * chunkPayload ..< min(data.count, (index + 1) * chunkPayload))
            var chunk = head(0x13)
            chunk.append(contentsOf: GroupFileVectors.bigEndian(UInt32(index)))
            chunk.append(contentsOf: GroupFileVectors.bigEndian(UInt32(part.count)))
            chunk.append(part)
            packets.append(chunk)
        }
        return packets
    }

    static func content(count: Int, multiplier: Int, offset: Int) -> Data {
        return Data((0 ..< count).map { UInt8(($0 * multiplier + offset) % 251) })
    }

    /// Whether `condition` holds within `seconds`, the main run loop turning meanwhile.
    static func within(seconds: TimeInterval, _ condition: () -> Bool) -> Bool {
        let deadline = Date().addingTimeInterval(seconds)
        while !condition() {
            if Date() >= deadline {
                return false
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.01))
        }
        return true
    }
}
