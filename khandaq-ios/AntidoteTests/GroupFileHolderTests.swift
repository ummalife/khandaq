// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rules 6 and 7): the request to a member that holds another
 member's file, 02 54 (OCTGroupFileHolderRequest), byte for byte as the holder-request-* vectors of ngc_histsync_vectors.py
 say, and read as the holder-read-* cases say; what a holder answers, as the holder-serve-* cases say
 (OCTGroupFileHolderServe), which Android's GroupFileHolderTest runs too; and how it answers with what it holds in this
 run: one member's file at a time, the whole file twice a day to one member, chunks only after it, bytes read for the
 signed hash before they go.
 */
final class GroupFileHolderTests: XCTestCase {
    private static let group: UInt32 = 2
    private static let asker: UInt32 = 11
    private static let otherAsker: UInt32 = 12
    private static let askerKey = String(repeating: "A1", count: 32)
    private static let otherAskerKey = String(repeating: "A2", count: 32)
    private static let chunksOf200MiB = 5_676
    private static let lastChunkOf200MiB = 5_675
    private static let daySeconds: Int64 = 24 * 3600

    private var serve = OCTGroupFileHolderServe()
    private var device = HolderDevice()
    private var nowMs: UInt64 = 1_766_400_000_000

    private var fileIdHex: String {
        return GroupFileVectors.hex(GroupFileVectors.fileId).uppercased()
    }

    override func setUp() {
        super.setUp()
        start()
    }

    // MARK: - The packet

    /// holder-request-whole, holder-request-chunks and holder-request-256: their bytes and where each field goes. No
    /// packet of more than 256 chunks, of a chunk past 2^32 - 1 or of a file id of 31 bytes.
    func testTheRequestsToAHolderAreThoseOfTheSharedVectors() throws {
        let vectors = try GroupFileVectors.vectorsFile()
        let whole = try XCTUnwrap(packet([]))
        let chunks = try XCTUnwrap(packet([0, 7, 300, Self.lastChunkOf200MiB]))
        let most = try XCTUnwrap(packet(Array(0 ..< 256)))
        let cases: [(String, Data, Int, String)] = [
            ("holder-request-whole", whole, 44, "24e90545ebde9cc803d240fa56a60b737f551ce93721ecfd57f5172d2df279c7"),
            ("holder-request-chunks", chunks, 60, "da30b83a99907c0b34baa95bfdbc68f3139eb9e08117f0f05acb68090d408310"),
            ("holder-request-256", most, 1_068, "559eedaacd861cc0c5d60fc7b55489a0cee1ff5b1913493a331cd09081147722"),
        ]
        for (name, bytes, length, digest) in cases {
            XCTAssertEqual(bytes.count, length, name)
            XCTAssertEqual(GroupFileVectors.hex(GroupFileVectors.sha256(bytes)), digest, name)
            XCTAssertTrue(vectors.contains("\"\(name)\": \"\(digest)\""), "\(name) is not in ngc_histsync_vectors.py")
            XCTAssertTrue(OCTGroupFileHolderRequest.isHolderRequest(bytes), name)
            XCTAssertEqual(OCTGroupFileHolderRequest.fileId(bytes), GroupFileVectors.fileId, name)
        }
        let bytes = [UInt8](chunks)
        XCTAssertEqual(Array(bytes[0 ..< 8]), [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x02, 0x54])
        XCTAssertEqual(Data(bytes[8 ..< 40]), GroupFileVectors.fileId)
        XCTAssertEqual(Array(bytes[40 ..< 44]), GroupFileVectors.bigEndian(UInt32(4)))
        XCTAssertEqual(Array(bytes[52 ..< 56]), GroupFileVectors.bigEndian(UInt32(300)))
        XCTAssertEqual(Array(bytes[56 ..< 60]), GroupFileVectors.bigEndian(UInt32(Self.lastChunkOf200MiB)))

        XCTAssertNil(packet(Array(0 ..< 257)), "at most 256 chunks")
        XCTAssertNil(packet([3, -1]))
        XCTAssertNil(packet([Int(UInt32.max) + 1]))
        XCTAssertNotNil(packet([Int(UInt32.max)]))
        XCTAssertNil(OCTGroupFileHolderRequest.packet(fileId: GroupFileVectors.fileId.prefix(31), chunks: []))

        // No other reader's packet, nor a request of the author's (01 14), is one.
        XCTAssertFalse(OCTGroupFileRecord.isFileRecord(whole))
        XCTAssertFalse(OCTGroupFileSignature.isFileSignature(whole))
        var request = [UInt8](whole)
        request[6] = 0x01
        request[7] = 0x14
        XCTAssertFalse(OCTGroupFileHolderRequest.isHolderRequest(Data(request)))
        XCTAssertNil(OCTGroupFileHolderRequest.fileId(Data(request)))
        XCTAssertNil(OCTGroupFileHolderRequest.fileId(whole.prefix(43)))
        XCTAssertTrue(OCTGroupFileHolderRequest.isHolderRequest(whole.prefix(8)), "any length: no other reader takes it")
    }

    /// The 8 holder-read cases: the whole file, or the chunks of the file it lists, each once and the lowest first; any
    /// other length or count, a list with no chunk of the file and a bitmap are dropped.
    func testAHolderReadsWhatEachRequestAsksAsTheHolderReadCasesSay() throws {
        let vectors = try GroupFileVectors.vectorsFile()
        let cases: [(String, Data, Int, [Int]?)] = [
            ("holder-read-whole", try XCTUnwrap(packet([])), Self.chunksOf200MiB, []),
            ("holder-read-chunks", try XCTUnwrap(packet([Self.lastChunkOf200MiB, 7, 7, 0])), Self.chunksOf200MiB,
             [0, 7, Self.lastChunkOf200MiB]),
            ("holder-read-past-the-file", try XCTUnwrap(packet([3, 9])), 5, [3]),
            ("holder-read-none-of-the-file", try XCTUnwrap(packet([9])), 5, nil),
            ("holder-read-byte-after", try XCTUnwrap(packet([])) + Data([0x00]), 5, nil),
            ("holder-read-257", listed(257, Array(0 ..< 257)), Self.chunksOf200MiB, nil),
            ("holder-read-short", listed(3, [0, 1]), 5, nil),
            ("holder-read-bitmap", listed(5, []) + Data([0x1F]), 5, nil),
        ]
        for (name, bytes, totalChunks, want) in cases {
            XCTAssertTrue(vectors.contains("\"\(name)\""), "\(name) is not in ngc_histsync_vectors.py")
            let got = OCTGroupFileHolderRequest.read(bytes, totalChunks: UInt(totalChunks)).map { Array($0) }
            XCTAssertEqual(got, want, name)
        }
        // A count that a reader of signed numbers reads as below zero.
        XCTAssertNil(OCTGroupFileHolderRequest.read(listed(0x8000_0001, [0]), totalChunks: 5))
        // The author's own request is no request to a holder.
        var request = [UInt8](try XCTUnwrap(packet([1])))
        request[6] = 0x01
        request[7] = 0x14
        XCTAssertNil(OCTGroupFileHolderRequest.read(Data(request), totalChunks: 5))
    }

    // MARK: - The answer

    /// The 21 holder-serve cases, each by its name in the vectors.
    func testAHolderAnswersAsTheHolderServeCasesSay() throws {
        let vectors = try GroupFileVectors.vectorsFile()
        let cases: [(String, OCTGroupFileHolderAnswer, (OCTGroupFileHolderCase) -> Void)] = [
            ("holder-serve-whole", .whole, { _ in }),
            ("holder-serve-to-the-group", .nothing, { $0.alone = false }),
            ("holder-serve-own-file", .author, { $0.own = true }),
            ("holder-serve-own-file-to-the-group", .nothing, { $0.own = true; $0.alone = false }),
            ("holder-serve-no-signature", .nothing, { $0.signature = false }),
            ("holder-serve-other-hash", .nothing, { $0.signedHashHere = false }),
            ("holder-serve-a-day-old", .nothing, { $0.ageSeconds = Self.daySeconds }),
            ("holder-serve-almost-a-day", .whole, { $0.ageSeconds = Self.daySeconds - 1 }),
            ("holder-serve-private", .nothing, { $0.privateFile = true }),
            ("holder-serve-deleted", .nothing, { $0.deleted = true }),
            ("holder-serve-restored", .nothing, { $0.restored = true }),
            ("holder-serve-ending", .nothing, { $0.ends = true }),
            ("holder-serve-ended", .nothing, { $0.ends = true }),
            ("holder-serve-ends-later", .whole, { $0.ends = false }),
            ("holder-serve-setting", .nothing, { $0.takes = false }),
            ("holder-serve-busy", .nothing, { $0.serving = .other }),
            ("holder-serve-second-whole", .whole, { $0.wholeSent = 1 }),
            ("holder-serve-third-whole", .nothing, { $0.wholeSent = 2 }),
            ("holder-serve-chunks", .chunks, { $0.asksWhole = false; $0.wholeSent = 1 }),
            ("holder-serve-chunks-first", .nothing, { $0.asksWhole = false }),
            ("holder-serve-chunks-join", .joins, { $0.asksWhole = false; $0.serving = .this; $0.wholeSent = 1 }),
        ]
        XCTAssertEqual(cases.count, 21)
        for (name, want, change) in cases {
            XCTAssertTrue(vectors.contains("\"\(name)\""), "\(name) is not in ngc_histsync_vectors.py")
            let c = OCTGroupFileHolderCase()
            c.alone = true
            c.asksWhole = true
            c.signature = true
            c.signedHashHere = true
            c.ageSeconds = 3_600
            c.takes = true
            change(c)
            XCTAssertEqual(OCTGroupFileHolderServe.answer(of: c), want, name)
        }
        // The end by auto-delete is the device's to weigh: 60 s or less left, or past (OCTAutoDelete).
        XCTAssertFalse(OCTAutoDelete.serves(expiresMs: nowMs_ + 60_000, nowMs: nowMs_), "holder-serve-ending")
        XCTAssertFalse(OCTAutoDelete.serves(expiresMs: nowMs_ - 1_000, nowMs: nowMs_), "holder-serve-ended")
        XCTAssertTrue(OCTAutoDelete.serves(expiresMs: nowMs_ + 61_000, nowMs: nowMs_), "holder-serve-ends-later")
        XCTAssertTrue(OCTAutoDelete.serves(expiresMs: 0, nowMs: nowMs_), "no end")
    }

    // MARK: - What it answers in this run

    func testARequestForAFileOfItsOwnIsAnsweredAsIts0114() throws {
        device.file = ownFile()
        let asked = try XCTUnwrap(packet([1, 2]))
        ask(Self.asker, asked)
        XCTAssertEqual(device.asAuthor.count, 1)
        let request = [UInt8](device.asAuthor[0])
        XCTAssertEqual(request.count, asked.count)
        XCTAssertEqual(request[6], 0x01)
        XCTAssertEqual(request[7], 0x14)
        XCTAssertEqual(Array(request[8...]), Array([UInt8](asked)[8...]))
        ask(Self.asker, try XCTUnwrap(packet([])))
        XCTAssertEqual(device.asAuthor.count, 2)
        XCTAssertEqual(device.asAuthor[1].count, 44)
        // One the author cannot read is dropped as a holder drops it, before the author sees it.
        ask(Self.asker, listed(3, [0, 1]))
        XCTAssertEqual(device.asAuthor.count, 2)
        XCTAssertTrue(device.served.isEmpty)
        XCTAssertTrue(device.hashing.isEmpty)
    }

    func testAHolderServesOneMembersFileAtATimeAndTheWholeFileTwiceADay() throws {
        checked()
        ask(Self.asker, try XCTUnwrap(packet([])))
        XCTAssertEqual(device.served, ["11 whole"])
        // Another member waits while it goes.
        ask(Self.otherAsker, try XCTUnwrap(packet([])))
        XCTAssertEqual(device.served.count, 1)
        // The member it goes to: the chunks it asks for join it; the whole file goes already.
        ask(Self.asker, try XCTUnwrap(packet([5, 2, 99])))
        XCTAssertEqual(device.served, ["11 whole", "11 2,5"])
        ask(Self.asker, try XCTUnwrap(packet([])))
        XCTAssertEqual(device.served.count, 2)

        device.running.removeAll()
        // Chunks only to a member it sent the file whole.
        ask(Self.otherAsker, try XCTUnwrap(packet([1])))
        XCTAssertEqual(device.served.count, 2)
        ask(Self.asker, try XCTUnwrap(packet([3])))
        XCTAssertEqual(device.served.last, "11 3")
        device.running.removeAll()
        ask(Self.asker, try XCTUnwrap(packet([])))
        XCTAssertEqual(device.served.last, "11 whole")
        device.running.removeAll()
        // Not a third time that day; another member counts its own.
        ask(Self.asker, try XCTUnwrap(packet([])))
        XCTAssertEqual(device.served.count, 4)
        ask(Self.otherAsker, try XCTUnwrap(packet([])))
        XCTAssertEqual(device.served.last, "12 whole")
        device.running.removeAll()

        // A day after the first, of a file signed later: the whole file once more.
        nowMs += UInt64(Self.daySeconds) * 1_000
        device.file?.sigTs = Int64(nowMs / 1_000) - 3_600
        ask(Self.asker, try XCTUnwrap(packet([])))
        XCTAssertEqual(device.served.last, "11 whole")
        XCTAssertEqual(device.served.count, 6)
        device.running.removeAll()

        // Nor one for a file it has no row of, nor one it cannot read.
        var another = GroupFileVectors.fileId
        another[5] ^= 0x01
        ask(Self.otherAsker, try XCTUnwrap(OCTGroupFileHolderRequest.packet(fileId: another, chunks: [])))
        ask(Self.otherAsker, try XCTUnwrap(packet([40])))
        ask(Self.otherAsker, try XCTUnwrap(packet([])) + Data([0x00]))
        XCTAssertEqual(device.served.count, 6)
        XCTAssertTrue(device.asAuthor.isEmpty)
    }

    func testBytesThisRunDidNotReadAreReadOnceBeforeTheyGo() throws {
        ask(Self.asker, try XCTUnwrap(packet([])))
        XCTAssertEqual(device.hashing.count, 1)
        XCTAssertTrue(device.served.isEmpty)
        // One read of the file at a time, whoever asks meanwhile.
        ask(Self.otherAsker, try XCTUnwrap(packet([])))
        XCTAssertEqual(device.hashing.count, 1)
        device.hashing[0](true)
        XCTAssertEqual(device.served, ["11 whole"])
        XCTAssertEqual(serve.checked(fileIdHex: fileIdHex, groupNumber: Self.group, sha256: sha)?.boolValue, true)
        device.running.removeAll()
        // Read: the next one goes at once.
        ask(Self.otherAsker, try XCTUnwrap(packet([])))
        XCTAssertEqual(device.served, ["11 whole", "12 whole"])
        XCTAssertEqual(device.hashing.count, 1)
        // The bytes of a file read in another group count there only.
        XCTAssertNil(serve.checked(fileIdHex: fileIdHex, groupNumber: Self.group + 1, sha256: sha))
    }

    func testBytesWithAnotherHashNeverGoAndTheFileIsNotReadAgain() throws {
        ask(Self.asker, try XCTUnwrap(packet([])))
        XCTAssertTrue(holds())
        device.hashing[0](false)
        XCTAssertTrue(device.served.isEmpty)
        ask(Self.asker, try XCTUnwrap(packet([])))
        XCTAssertEqual(device.hashing.count, 1)
        XCTAssertTrue(device.served.isEmpty)
        XCTAssertFalse(holds())
        XCTAssertEqual(serve.checked(fileIdHex: fileIdHex, groupNumber: Self.group, sha256: sha)?.boolValue, false)
    }

    func testAReadThatCouldNotStartOrAMemberGoneMeanwhileSendsNothing() throws {
        device.hashStarts = false
        ask(Self.asker, try XCTUnwrap(packet([])))
        XCTAssertTrue(device.hashing.isEmpty)
        device.hashStarts = true
        ask(Self.asker, try XCTUnwrap(packet([])))
        XCTAssertEqual(device.hashing.count, 1)
        // The peer number is another member's by the time the file is read.
        device.gone.insert(Self.asker)
        device.hashing[0](true)
        XCTAssertTrue(device.served.isEmpty)
        device.gone.removeAll()
        ask(Self.asker, try XCTUnwrap(packet([])))
        XCTAssertEqual(device.served, ["11 whole"])

        // Its row gone while it was read: nothing goes.
        start()
        ask(Self.asker, try XCTUnwrap(packet([])))
        XCTAssertEqual(device.hashing.count, 1)
        device.file = nil
        device.hashing[0](true)
        XCTAssertTrue(device.served.isEmpty)
    }

    func testNothingThatRule7KeepsFromGoingGoesNorSaysItHoldsTheFile() throws {
        XCTAssertTrue(holds())
        assertKept("private") { $0.privateFile = true }
        assertKept("restored") { $0.restored = true }
        assertKept("a day old") { $0.sigTs = Int64(self.nowMs / 1_000) - Self.daySeconds }
        assertKept("no signature kept") { $0.signature = false }
        assertKept("deleted") { $0.deleted = true }
        assertKept("ending by auto-delete") { $0.ends = true }
        assertKept("not taken by itself") { $0.takes = false }
        assertKept("not whole") { $0.whole = false }
        assertKept("no signed name") { $0.signedName = nil }
        assertKept("its tail not kept") { $0.tail = nil }
        assertKept("no signed hash") { $0.fileSha256 = nil }

        // Almost a day old, and a file with no tail: it goes.
        start()
        device.file?.sigTs = Int64(nowMs / 1_000) - Self.daySeconds + 1
        device.file?.tail = Data()
        checked()
        XCTAssertTrue(holds())
        ask(Self.asker, try XCTUnwrap(packet([])))
        XCTAssertEqual(device.served, ["11 whole"])
        // Ours says it holds its file by the rule of the author (OCTGroupFileRecordServer), not by this one.
        XCTAssertFalse(serve.holds(file: ownFile(), groupNumber: Self.group, nowMs: nowMs))
    }

    // MARK: - The transfer sends it (OCTNgcGroupFileTransfer)

    /// Another member's file goes to the member that asked it alone as its author sent it: the BEGIN of v1 with the
    /// time its author signed, the name its signature covers and its tail, then its chunks, and nothing else, never a
    /// 02 52 nor a packet to the group. Chunks asked go lowest first without a BEGIN; one past the file is none of it.
    func testAnotherMembersFileGoesToTheMemberThatAskedItAloneAsItsAuthorSentIt() throws {
        let bed = try GroupFileTransferBed(name: "GroupFileHolderTests")
        defer {
            bed.remove()
        }
        let file = GroupFileTransferBed.File()
        let path = bed.directory.appendingPathComponent("held.pdf")
        try file.data.write(to: path)
        let tail = GroupFileVectors.photoTail
        let packets = file.packets(tail: tail)
        let size = UInt64(file.data.count)
        XCTAssertEqual(OCTNgcGroupFileTransfer.chunks(ofFileSize: size), 3)

        bed.transfer.serveTheirFile(atPath: path.path, groupNumber: 0, peerId: Self.asker, msgIdHex: file.idHex,
                                    fileSize: size, signedName: file.name, created: file.created, tail: tail,
                                    chunks: nil)
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 5) {
            !bed.transfer.servesTheirFile(withMsgIdHex: file.idHex, groupNumber: 0, toPeerId: Self.asker)
        })
        XCTAssertEqual(bed.record.alone.map { $0.peer }, Array(repeating: Self.asker, count: 4))
        XCTAssertEqual(bed.record.alone.map { $0.packet }, packets)
        XCTAssertTrue(bed.record.toGroup.isEmpty)

        bed.transfer.serveTheirFile(atPath: path.path, groupNumber: 0, peerId: Self.asker, msgIdHex: file.idHex,
                                    fileSize: size, signedName: file.name, created: file.created, tail: tail,
                                    chunks: IndexSet([2, 0, 5]))
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 5) { bed.record.alone.count >= 6 })
        XCTAssertFalse(GroupFileTransferBed.within(seconds: 0.3) { bed.record.alone.count > 6 })
        XCTAssertEqual(bed.record.alone.suffix(2).map { $0.packet }, [packets[1], packets[3]])

        // A name of more than 255 bytes is cut, as its author's BEGIN cuts it.
        let long = Data(GroupFileVectors.longName.utf8) + Data("-and-more".utf8)
        bed.transfer.serveTheirFile(atPath: path.path, groupNumber: 0, peerId: Self.otherAsker, msgIdHex: file.idHex,
                                    fileSize: size, signedName: long, created: file.created, tail: tail, chunks: nil)
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 5) { bed.record.alone.count >= 10 })
        let begin = try XCTUnwrap(bed.record.alone.first { $0.peer == Self.otherAsker }?.packet)
        XCTAssertEqual(begin.subdata(in: 44 ..< 299), long.prefix(255))
        XCTAssertEqual(begin.subdata(in: 299 ..< begin.count), packets[0].subdata(in: 299 ..< packets[0].count))
    }

    /// What a holder sends comes whole to the member that asked it: its 02 54 for the whole file is read as such, the
    /// BEGIN as its author's, the chunks after it, and the file is its author's, with the hash its author signed.
    func testTheFileAHolderSendsComesWholeToTheMemberThatAskedIt() throws {
        let holder = try GroupFileTransferBed(name: "GroupFileHolderTests")
        let asker = try GroupFileTransferBed(name: "GroupFileHolderTests")
        defer {
            holder.remove()
            asker.remove()
        }
        let file = GroupFileTransferBed.File()
        let author = String(repeating: "AB", count: 32)
        let holderKey = String(repeating: "CD", count: 32)
        asker.record.members = [author: 9, holderKey: 13]
        asker.record.sourced = file.sourced(author: author)
        asker.transfer.sources.recordCame(inGroupNumber: 0, fileIdHex: file.idHex, authorKeyHex: author,
                                          senderKeyHex: holderKey, holds: true, madeOrNamed: true,
                                          nowMs: OCTGroupFileSourcesNowMs())
        asker.fetch(file, author: author)
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 5) { !asker.record.alone.isEmpty })
        let request = try XCTUnwrap(asker.record.alone.first)
        XCTAssertEqual(request.peer, 13)
        let chunks = OCTNgcGroupFileTransfer.chunks(ofFileSize: UInt64(file.data.count))
        XCTAssertEqual(OCTGroupFileHolderRequest.read(request.packet, totalChunks: chunks).map { Array($0) }, [])

        let path = holder.directory.appendingPathComponent("held.pdf")
        try file.data.write(to: path)
        holder.transfer.serveTheirFile(atPath: path.path, groupNumber: 0, peerId: 21, msgIdHex: file.idHex,
                                       fileSize: UInt64(file.data.count), signedName: file.name,
                                       created: file.created, tail: file.tail, chunks: nil)
        XCTAssertTrue(GroupFileTransferBed.within(seconds: 5) { holder.record.alone.count >= 4 })
        asker.feed(holder.record.alone.map { $0.packet }, peerId: 13, key: holderKey)

        XCTAssertTrue(GroupFileTransferBed.within(seconds: 5) { !asker.record.arrived.isEmpty })
        let arrived = try XCTUnwrap(asker.record.arrived.first)
        XCTAssertEqual(arrived.sender.uppercased(), author)
        XCTAssertEqual(try Data(contentsOf: URL(fileURLWithPath: arrived.path)), file.data)
        XCTAssertEqual(asker.transfer.sources.bytesFrom(inGroupNumber: 0, fileIdHex: file.idHex), holderKey)
        XCTAssertTrue(asker.record.toGroup.isEmpty)
    }

    // MARK: - Helpers

    /// What a test reads and sends: one file, the members of two peers.
    private final class HolderDevice: NSObject, OCTGroupFileHolderDevice {
        var file: OCTGroupFileHolderFile?
        var keys: [UInt32: String] = [GroupFileHolderTests.asker: GroupFileHolderTests.askerKey,
                                      GroupFileHolderTests.otherAsker: GroupFileHolderTests.otherAskerKey]
        /// Peers whose number is another member's now.
        var gone: Set<UInt32> = []
        var hashStarts = true
        var hashing: [(Bool) -> Void] = []
        var served: [String] = []
        var running: Set<String> = []
        var asAuthor: [Data] = []

        func holderMemberKey(groupNumber: UInt32, peerId: UInt32) -> String? {
            return gone.contains(peerId) ? String(repeating: "EE", count: 32) : keys[peerId]
        }

        func holderFile(groupNumber: UInt32, fileIdHex: String, nowMs: UInt64) -> OCTGroupFileHolderFile? {
            guard groupNumber == GroupFileHolderTests.group, let file = file,
                  file.fileIdHex.caseInsensitiveCompare(fileIdHex) == .orderedSame else {
                return nil
            }
            return file
        }

        func holderHash(file: OCTGroupFileHolderFile, then: @escaping (Bool) -> Void) -> Bool {
            guard hashStarts else {
                return false
            }
            hashing.append(then)
            return true
        }

        func holderAnswerAsAuthor(groupNumber: UInt32, peerId: UInt32, request: Data) {
            asAuthor.append(request)
        }

        func holderServe(file: OCTGroupFileHolderFile, groupNumber: UInt32, peerId: UInt32, chunks: IndexSet?) {
            served.append("\(peerId) " + (chunks.map { $0.map { String($0) }.joined(separator: ",") } ?? "whole"))
            running.insert("\(file.fileIdHex)|\(peerId)")
        }

        func holderServes(fileIdHex: String, groupNumber: UInt32, peerId: UInt32) -> Bool {
            return running.contains("\(fileIdHex)|\(peerId)")
        }
    }

    private var nowMs_: Int64 {
        return Int64(nowMs)
    }

    private var sha: Data {
        return GroupFileVectors.sha256(GroupFileVectors.photo)
    }

    /// A member's photo of 11 chunks an hour old, whole here, whose signature this device keeps.
    private func memberFile() -> OCTGroupFileHolderFile {
        let file = OCTGroupFileHolderFile()
        file.fileIdHex = fileIdHex
        file.size = 11 * 1_000
        file.totalChunks = 11
        file.fileSha256 = sha
        file.signature = true
        file.whole = true
        file.sigTs = Int64(nowMs / 1_000) - 3_600
        file.takes = true
        file.path = "/files/photo.jpg"
        file.signedName = Data("photo_20261222_101500.jpg".utf8)
        file.tail = GroupFileVectors.photoTail
        return file
    }

    private func ownFile() -> OCTGroupFileHolderFile {
        let file = memberFile()
        file.own = true
        return file
    }

    private func start() {
        serve = OCTGroupFileHolderServe()
        device = HolderDevice()
        device.file = memberFile()
        serve.device = device
        serve.nowMsBlock = { [unowned self] in self.nowMs }
    }

    private func checked() {
        serve.setChecked(true, fileIdHex: fileIdHex, groupNumber: Self.group, sha256: sha)
    }

    private func holds() -> Bool {
        guard let file = device.file else {
            return false
        }
        return serve.holds(file: file, groupNumber: Self.group, nowMs: nowMs)
    }

    private func ask(_ peerId: UInt32, _ request: Data) {
        serve.takeRequest(request, groupNumber: Self.group, peerId: peerId)
    }

    /// The fact changed keeps the file from going, read or not, and from saying it holds it.
    private func assertKept(_ why: String, file: StaticString = #filePath, line: UInt = #line,
                            _ change: (OCTGroupFileHolderFile) -> Void) {
        start()
        checked()
        change(device.file!)
        XCTAssertFalse(holds(), why, file: file, line: line)
        ask(Self.asker, packet([])!)
        XCTAssertTrue(device.served.isEmpty, why, file: file, line: line)
        start()
        change(device.file!)
        ask(Self.asker, packet([])!)
        XCTAssertTrue(device.hashing.isEmpty, "\(why): not read either", file: file, line: line)
        XCTAssertTrue(device.served.isEmpty, why, file: file, line: line)
    }

    private func packet(_ chunks: [Int]) -> Data? {
        return OCTGroupFileHolderRequest.packet(fileId: GroupFileVectors.fileId,
                                                chunks: chunks.map { NSNumber(value: $0) })
    }

    /// A 02 54 whose count and chunks are written apart, as a careless writer would (ngc_histsync_vectors.listed).
    private func listed(_ count: UInt32, _ chunks: [Int]) -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x02, 0x54]
        bytes += [UInt8](GroupFileVectors.fileId)
        bytes += GroupFileVectors.bigEndian(count)
        for chunk in chunks {
            bytes += GroupFileVectors.bigEndian(UInt32(chunk))
        }
        return Data(bytes)
    }
}
