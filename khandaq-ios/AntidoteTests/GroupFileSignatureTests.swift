// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12, rules 1 to 3): the pre-image of 220 bytes an author signs
 of a file of the group (OCTGroupFileSignature), byte for byte as the file-* vectors of ngc_histsync_vectors.py say,
 which Android runs too. The pre-image made from the hash of a tail, as a record carries it, is the one made from the
 tail; a field of another size makes none. The packet 02 52 is file-signature-basic, and what a BEGIN or a 01 11 says
 for the pre-image is read from it, nothing else being an offer; the offers wait two minutes for their 02 52, 256 at
 most, and the tail of a BEGIN that waits is that of its file, its size and its peer, never one of a 01 11 (rule 5).
 The hash of a file kept here is the hash of its bytes, read 64 KiB at a time, one read of a file at a time, and
 ended by its stop or its file gone (main, 23.12.2026: task 48, the memory of the app); a stop that asks the main queue
 never waits for it.
 */
final class GroupFileSignatureTests: XCTestCase {
    /// The seven file vectors of section 12, each with the digest of its pre-image that ngc_histsync_vectors.py freezes.
    func testThePreImagesAreThoseOfTheSharedVectors() throws {
        let vectors = try GroupFileVectors.vectorsFile()
        let cases: [(String, String, Data?)] = [
            ("file-photo-with-tail", "2ccf2f74d149e32fe479d5491ae5d5fe71e8d64e8e8d6b4cd1536e5f077b1275",
             preimage(name: "photo_20261222_101500.jpg", tail: GroupFileVectors.photoTail)),
            ("file-one-packet-no-tail", "889f115a48fd5f7e6f8c6dd8313d2b8f1ba96a628c73e1e86fa732167b52f489",
             preimage(size: UInt64(GroupFileVectors.voice.count), sha: GroupFileVectors.sha256(GroupFileVectors.voice),
                      name: "voice_20261222.file.m4a")),
            ("file-utf8-name", "55f548b8fe3804a58dc7500d6148488340a5c489969cea90ced40118713995da",
             preimage(name: GroupFileVectors.utf8Name)),
            ("file-name-255-bytes", "39d69817e2fbb942c298fafa2ade8ee9c384ce6149047d58b64b53622b70f9ad",
             preimage(name: GroupFileVectors.longName)),
            ("file-size-above-32-bit", "067e6ea66cbbf895a3d349091ba0f81fe8d63585543f1603156f347daac6aaa7",
             preimage(size: (1 << 32) + 1, sha: GroupFileVectors.sha256(Data("x".utf8)), name: "film.mp4",
                      tail: GroupFileVectors.videoTail)),
            ("file-ts-above-32-bit", "435d24448f7473961344e8239b8f36d3122b76353a63bcf42024461721af0655",
             preimage(ts: (1 << 32) + 1, tail: GroupFileVectors.photoTail)),
            ("file-zero-everything", "05cf0aa17e1c539f04945531728c0366bbfeeedc64d72aa6b9b811d56fb5da15",
             preimage(groupId: GroupFileVectors.groupB, author: GroupFileVectors.authorB, fileId: Data(count: 32), ts: 0,
                      size: 0, sha: Data(count: 32), name: "")),
        ]
        XCTAssertEqual(Data(GroupFileVectors.longName.utf8).count, 255)
        XCTAssertEqual(GroupFileVectors.hex(GroupFileVectors.photoTail),
                       "4b514d010104b0064000000000000affd8706f73746572ffd9")
        for (name, digest, built) in cases {
            let made = try XCTUnwrap(built, name)
            XCTAssertEqual(made.count, Int(kOCTGroupFileSignaturePreimageLength), name)
            XCTAssertEqual(GroupFileVectors.hex(GroupFileVectors.sha256(made)), digest, name)
            XCTAssertTrue(vectors.contains("\"\(name)\": \"\(digest)\""), "\(name) is not in ngc_histsync_vectors.py")
        }
    }

    /// A record carries the hash of the tail of the BEGIN, whether it sends the tail or withholds it: the pre-image from
    /// that hash is the one from the tail, for the tails of the vectors, no tail and the largest one.
    func testThePreImageFromTheHashOfATailIsThatOfTheTail() throws {
        let largest = Data(repeating: 0x5A, count: Int(kOCTGroupFileSignatureMaxTail))
        for tail in [GroupFileVectors.photoTail, GroupFileVectors.videoTail, Data(), largest] {
            let fromTail = try XCTUnwrap(preimage(tail: tail), "\(tail.count) bytes")
            let fromHash = OCTGroupFileSignature.preimage(groupId: GroupFileVectors.groupA,
                                                          authorKey: GroupFileVectors.authorA,
                                                          fileId: GroupFileVectors.fileId,
                                                          timestamp: GroupFileVectors.fileTs,
                                                          size: UInt64(GroupFileVectors.photo.count),
                                                          fileSha256: GroupFileVectors.sha256(GroupFileVectors.photo),
                                                          name: Data("photo.jpg".utf8),
                                                          tailSha256: GroupFileVectors.sha256(tail))
            XCTAssertEqual(fromHash, fromTail, "\(tail.count) bytes")
        }
        XCTAssertEqual(Int(kOCTGroupFileSignatureMaxTail), 12_303)
        XCTAssertNil(preimage(tail: largest + Data([0x5A])), "a tail over 12,303 bytes")
    }

    /// The fields of the pre-image have their sizes: 32 bytes for the group, the author, the id and each hash; a name of
    /// at most 255 bytes and no zero byte, as the name field of a BEGIN holds it.
    func testNoPreImageIsMadeOfFieldsOfAnotherSize() {
        XCTAssertNotNil(preimage(name: ""), "an empty name")
        XCTAssertNotNil(preimage(name: String(repeating: "n", count: 255)))
        XCTAssertNil(preimage(name: String(repeating: "n", count: 256)), "a name over 255 bytes")
        XCTAssertNil(preimage(name: "photo\u{0}.jpg"), "a name with a zero byte")
        XCTAssertNil(preimage(groupId: Data(count: 31)), "a group of 31 bytes")
        XCTAssertNil(preimage(groupId: Data(count: 33)), "a group of 33 bytes")
        XCTAssertNil(preimage(author: Data(count: 31)), "an author of 31 bytes")
        XCTAssertNil(preimage(fileId: Data(count: 33)), "a file id of 33 bytes")
        XCTAssertNil(preimage(sha: Data(count: 31)), "a hash of 31 bytes")
        XCTAssertNil(OCTGroupFileSignature.preimage(groupId: GroupFileVectors.groupA, authorKey: GroupFileVectors.authorA,
                                                    fileId: GroupFileVectors.fileId, timestamp: GroupFileVectors.fileTs,
                                                    size: 1, fileSha256: GroupFileVectors.sha256(GroupFileVectors.photo),
                                                    name: Data("photo.jpg".utf8), tailSha256: Data(count: 33)),
                     "a hash of the tail of 33 bytes")
    }

    /// The hash a row's file is checked against: that of its bytes, a file of more than one piece of 4 MiB and an empty
    /// one; none of a file that is not there.
    func testTheHashOfAStoredFileIsThatOfItsBytes() throws {
        let folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("group-file-signature-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        defer {
            try? FileManager.default.removeItem(at: folder)
        }
        var bytes = Data(count: 4 * 1_048_576 + 1_001)
        for index in stride(from: 0, to: bytes.count, by: 4_096) {
            bytes[index] = UInt8(truncatingIfNeeded: index / 4_096 + 1)
        }
        let film = folder.appendingPathComponent("film.mp4").path
        XCTAssertTrue(FileManager.default.createFile(atPath: film, contents: bytes, attributes: nil))
        let empty = folder.appendingPathComponent("empty.bin").path
        XCTAssertTrue(FileManager.default.createFile(atPath: empty, contents: Data(), attributes: nil))

        XCTAssertEqual(OCTGroupFileSignature.sha256(storedFileAtPath: film), GroupFileVectors.sha256(bytes))
        XCTAssertEqual(OCTGroupFileSignature.sha256(storedFileAtPath: empty), GroupFileVectors.sha256(Data()))
        XCTAssertNil(OCTGroupFileSignature.sha256(storedFileAtPath: folder.appendingPathComponent("gone.bin").path))
        XCTAssertNil(OCTGroupFileSignature.sha256(storedFileAtPath: ""))
    }

    // MARK: - The packet 02 52 (rule 2) and what an offer says (rule 3)

    /// file-signature-basic, byte for byte, and read back: the id at 8, the time at 40 in all 8 bytes, the file's hash at
    /// 48, the signature at 80.
    func testThePacketIsMadeAndReadAsTheVectorsSay() throws {
        let sha = GroupFileVectors.sha256(GroupFileVectors.photo)
        let made = try XCTUnwrap(OCTGroupFileSignature.packet(fileId: GroupFileVectors.fileId,
                                                              timestamp: GroupFileVectors.fileTs, fileSha256: sha,
                                                              signature: GroupFileVectors.signaturePattern))
        let digest = "b48099cd78ce2d0cc0abeee3c02ea2f5cfa643ce98f1b2555be491b3ec580594"
        XCTAssertEqual(made.count, Int(kOCTGroupFileSignaturePacketLength))
        XCTAssertEqual(GroupFileVectors.hex(GroupFileVectors.sha256(made)), digest)
        XCTAssertTrue(try GroupFileVectors.vectorsFile().contains("\"file-signature-basic\": \"\(digest)\""),
                      "file-signature-basic is not in ngc_histsync_vectors.py")
        XCTAssertEqual([UInt8](made.prefix(8)), [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x02, kOCTGroupFileSignaturePacketId])
        XCTAssertTrue(OCTGroupFileSignature.isFileSignature(made))

        let read = try XCTUnwrap(OCTGroupFileSignature.read(made))
        XCTAssertEqual(read.fileId, GroupFileVectors.fileId)
        XCTAssertEqual(read.fileIdHex, GroupFileVectors.hex(GroupFileVectors.fileId).uppercased())
        XCTAssertEqual(read.timestamp, GroupFileVectors.fileTs)
        XCTAssertEqual(read.fileSha256, sha)
        XCTAssertEqual(read.signature, GroupFileVectors.signaturePattern)

        let late: UInt64 = (1 << 32) + 1
        let lateMade = try XCTUnwrap(OCTGroupFileSignature.packet(fileId: GroupFileVectors.fileId, timestamp: late,
                                                                  fileSha256: sha,
                                                                  signature: GroupFileVectors.signaturePattern))
        XCTAssertEqual(OCTGroupFileSignature.read(lateMade)?.timestamp, late, "a time over 32 bits")
    }

    /// A 02 52 of another length is a 02 52 still, which no other reader takes, and is read as nothing; a packet of
    /// another magic, version or id is not one; a field of the wrong size makes none.
    func testAPacketOfAnotherShapeIsDropped() throws {
        let sha = GroupFileVectors.sha256(GroupFileVectors.photo)
        let made = try XCTUnwrap(OCTGroupFileSignature.packet(fileId: GroupFileVectors.fileId,
                                                              timestamp: GroupFileVectors.fileTs, fileSha256: sha,
                                                              signature: GroupFileVectors.signaturePattern))
        for other in [made + Data([0]), Data(made.dropLast()), Data(made.prefix(8))] {
            XCTAssertTrue(OCTGroupFileSignature.isFileSignature(other), "\(other.count) bytes")
            XCTAssertNil(OCTGroupFileSignature.read(other), "\(other.count) bytes")
        }
        var magic = made
        magic[0] = 0x67
        var version = made
        version[6] = 0x01
        var id = made
        id[7] = 0x51
        for (what, other) in [("magic", magic), ("version", version), ("id", id), ("7 bytes", Data(made.prefix(7)))] {
            XCTAssertFalse(OCTGroupFileSignature.isFileSignature(other), what)
            XCTAssertNil(OCTGroupFileSignature.read(other), what)
        }
        XCTAssertNil(OCTGroupFileSignature.packet(fileId: Data(count: 31), timestamp: 1, fileSha256: sha,
                                                  signature: GroupFileVectors.signaturePattern), "an id of 31 bytes")
        XCTAssertNil(OCTGroupFileSignature.packet(fileId: GroupFileVectors.fileId, timestamp: 1, fileSha256: Data(count: 33),
                                                  signature: GroupFileVectors.signaturePattern), "a hash of 33 bytes")
        XCTAssertNil(OCTGroupFileSignature.packet(fileId: GroupFileVectors.fileId, timestamp: 1, fileSha256: sha,
                                                  signature: Data(count: 63)), "a signature of 63 bytes")
    }

    /// What a BEGIN of v1 and a 01 11 say of their file for the pre-image: its id, its created in 4 bytes, the size its
    /// BEGIN says or the length of the bytes of a 01 11 with their hash, the name up to its first zero byte or all 255
    /// bytes of it, and every byte of a BEGIN after its first 315 for the tail. The pre-image of an offer is the one of
    /// those fields.
    func testAnOfferSaysWhatItsPreImageTakes() throws {
        let created: UInt32 = 0x8000_0001
        let begin = try XCTUnwrap(OCTGroupFileSignature.offer(of: Self.begin(name: "photo.jpg", size: 5_000_000,
                                                                             created: created,
                                                                             tail: GroupFileVectors.photoTail)))
        XCTAssertEqual(begin.fileId, GroupFileVectors.fileId)
        XCTAssertEqual(begin.fileIdHex, GroupFileVectors.hex(GroupFileVectors.fileId).uppercased())
        XCTAssertEqual(begin.created, UInt64(created))
        XCTAssertEqual(begin.size, 5_000_000)
        XCTAssertEqual(begin.name, Data("photo.jpg".utf8))
        XCTAssertEqual(begin.tail, GroupFileVectors.photoTail)
        XCTAssertNil(begin.dataSha256, "a BEGIN carries no bytes of its file")
        let sha = GroupFileVectors.sha256(GroupFileVectors.photo)
        XCTAssertEqual(OCTGroupFileSignature.preimage(groupId: GroupFileVectors.groupA, authorKey: GroupFileVectors.authorA,
                                                      offer: begin, timestamp: GroupFileVectors.fileTs, fileSha256: sha),
                       preimage(size: 5_000_000, sha: sha, name: "photo.jpg", tail: GroupFileVectors.photoTail))

        let single = try XCTUnwrap(OCTGroupFileSignature.offer(of: Self.single(name: GroupFileVectors.longName,
                                                                               bytes: GroupFileVectors.voice,
                                                                               created: created)))
        XCTAssertEqual(single.created, UInt64(created))
        XCTAssertEqual(single.size, UInt64(GroupFileVectors.voice.count))
        XCTAssertEqual(single.name, Data(GroupFileVectors.longName.utf8), "all 255 bytes of a name with no zero after it")
        XCTAssertEqual(single.tail, Data())
        XCTAssertEqual(single.dataSha256, GroupFileVectors.sha256(GroupFileVectors.voice))
        XCTAssertNotNil(OCTGroupFileSignature.offer(of: Self.begin(name: "film.mp4", size: 1, created: 0,
                                                                   tail: Data(count: Int(kOCTGroupFileSignatureMaxTail)))),
                        "a tail of 12,303 bytes")
    }

    /// Nothing else is an offer: a BEGIN of v2, a chunk, a BEGIN short of its 315 bytes or with a tail over 12,303, a
    /// 01 11 with no bytes or longer than a packet, a packet of another magic.
    func testNothingElseIsAnOffer() {
        var v2 = Self.begin(name: "film.mp4", size: 300_000_000, created: 0, tail: Data())
        v2[6] = 0x02
        var chunk = Self.begin(name: "photo.jpg", size: 1, created: 0, tail: Data())
        chunk[7] = 0x13
        var magic = Self.single(name: "a.bin", bytes: Data([1]), created: 0)
        magic[0] = 0x67
        let cases: [(String, Data)] = [
            ("a BEGIN of v2", v2),
            ("a chunk", chunk),
            ("a BEGIN of 314 bytes", Data(Self.begin(name: "photo.jpg", size: 1, created: 0, tail: Data()).dropLast())),
            ("a tail of 12,304 bytes", Self.begin(name: "photo.jpg", size: 1, created: 0,
                                                  tail: Data(count: Int(kOCTGroupFileSignatureMaxTail) + 1))),
            ("a 01 11 with no bytes", Self.single(name: "a.bin", bytes: Data(), created: 0)),
            ("a 01 11 over 37,000 bytes", Self.single(name: "a.bin", bytes: Data(count: 37_000 - 299 + 1), created: 0)),
            ("another magic", magic),
        ]
        for (what, packet) in cases {
            XCTAssertNil(OCTGroupFileSignature.offer(of: packet), what)
        }
    }

    /// The offers wait two minutes for their 02 52, by group, file and the key of the peer they came from, in either case
    /// of their hex, and so long the other way when the clock was set back; at most 256 of them, the oldest going first.
    /// An offer again takes the place of the one before and of the 02 52 that waited with it: a 02 52 stays only with the
    /// offer it verified over.
    func testTheOffersWaitTwoMinutesAtMost256TheOldestGoingFirst() throws {
        let author = String(repeating: "a17a", count: 16)
        let other = String(repeating: "b2b2", count: 16)
        let group = "group-1"
        let at: Int64 = 1_766_400_000_000
        let kept = kOCTGroupFileSignatureOfferKeptMs
        let offer = try XCTUnwrap(OCTGroupFileSignature.offer(of: Self.begin(name: "photo.jpg", size: 9, created: 1,
                                                                             tail: Data())))
        let offers = OCTGroupFileOffers()
        offers.note(offer, fromKey: author, groupKey: group, nowMs: at)
        XCTAssertTrue(offers.offer(fileIdHex: offer.fileIdHex.lowercased(), fromKey: author.uppercased(), groupKey: group,
                                   nowMs: at + kept) === offer, "the offer did not wait two minutes")
        XCTAssertNil(offers.offer(fileIdHex: offer.fileIdHex, fromKey: other, groupKey: group, nowMs: at), "another peer")
        XCTAssertNil(offers.offer(fileIdHex: offer.fileIdHex, fromKey: author, groupKey: "group-2", nowMs: at),
                     "another group")
        XCTAssertNil(offers.offer(fileIdHex: offer.fileIdHex, fromKey: author, groupKey: group, nowMs: at + kept + 1),
                     "an offer waited over two minutes")
        XCTAssertEqual(Int(offers.count(atMs: at)), 0)
        offers.note(offer, fromKey: author, groupKey: group, nowMs: at)
        XCTAssertNil(offers.offer(fileIdHex: offer.fileIdHex, fromKey: author, groupKey: group, nowMs: at - kept - 1),
                     "an offer outlived a clock set back")

        let many = try (0 ... 256).map { index -> OCTGroupFileOffer in
            var id = [UInt8](repeating: 0x5A, count: 32)
            id[0] = UInt8(index >> 8)
            id[1] = UInt8(index & 0xFF)
            return try XCTUnwrap(OCTGroupFileSignature.offer(of: Self.begin(fileId: Data(id), name: "f.bin", size: 1,
                                                                            created: 1, tail: Data())))
        }
        let full = OCTGroupFileOffers()
        for came in many {
            full.note(came, fromKey: author, groupKey: group, nowMs: at)
        }
        XCTAssertEqual(Int(full.count(atMs: at)), Int(kOCTGroupFileSignatureOffersMost))
        XCTAssertNil(full.offer(fileIdHex: many[0].fileIdHex, fromKey: author, groupKey: group, nowMs: at),
                     "the oldest offer did not go")
        XCTAssertTrue(full.offer(fileIdHex: many[1].fileIdHex, fromKey: author, groupKey: group, nowMs: at) === many[1])
        XCTAssertTrue(full.offer(fileIdHex: many[256].fileIdHex, fromKey: author, groupKey: group, nowMs: at) === many[256])

        let packet = try XCTUnwrap(OCTGroupFileSignature.read(try XCTUnwrap(OCTGroupFileSignature.packet(
            fileId: GroupFileVectors.fileId, timestamp: 1, fileSha256: Data(count: 32),
            signature: GroupFileVectors.signaturePattern))))
        let held = OCTGroupFileOffers()
        held.note(offer, fromKey: author, groupKey: group, nowMs: at)
        held.hold(packet, of: offer, fromKey: author, groupKey: group)
        XCTAssertTrue(held.heldPacket(fileIdHex: offer.fileIdHex, fromKey: author, groupKey: group, nowMs: at) === packet)
        let again = try XCTUnwrap(OCTGroupFileSignature.offer(of: Self.begin(name: "photo.jpg", size: 9, created: 1,
                                                                             tail: Data())))
        held.note(again, fromKey: author, groupKey: group, nowMs: at + 1)
        XCTAssertNil(held.heldPacket(fileIdHex: offer.fileIdHex, fromKey: author, groupKey: group, nowMs: at + 1),
                     "the 02 52 of the offer before stayed with the one again")
        held.hold(packet, of: offer, fromKey: author, groupKey: group)
        XCTAssertNil(held.heldPacket(fileIdHex: offer.fileIdHex, fromKey: author, groupKey: group, nowMs: at + 1),
                     "a 02 52 verified over the offer before stayed with the one again")
        held.hold(packet, of: again, fromKey: author, groupKey: group)
        XCTAssertTrue(held.heldPacket(fileIdHex: offer.fileIdHex, fromKey: author, groupKey: group, nowMs: at + 1) === packet)
        XCTAssertNil(held.heldPacket(fileIdHex: offer.fileIdHex, fromKey: author, groupKey: group, nowMs: at + 2 + kept),
                     "a 02 52 outlived its offer")
    }

    /// KHANDAQ (GRP-28, rule 5): the tail of the BEGIN of a file that waits, which its author's own BEGIN gives the row
    /// of the history nobody named: that of the file, the peer and the size the BEGIN says while it waits, empty for a
    /// BEGIN of no tail; none for a 01 11 of the file, another size, another peer or an offer that waited over two
    /// minutes (Android's GroupFileSignature.tailOfBegin).
    func testTheTailOfABeginThatWaitsIsThatOfItsFileSizeAndPeer() throws {
        let author = String(repeating: "a17a", count: 16)
        let other = String(repeating: "b2b2", count: 16)
        let group = "group-1"
        let at: Int64 = 1_766_400_000_000
        let kept = kOCTGroupFileSignatureOfferKeptMs
        let begin = try XCTUnwrap(OCTGroupFileSignature.offer(of: Self.begin(name: "film.mp4", size: 90_000, created: 1,
                                                                             tail: GroupFileVectors.videoTail)))
        let offers = OCTGroupFileOffers()
        offers.note(begin, fromKey: author, groupKey: group, nowMs: at)
        XCTAssertEqual(offers.tailOfBegin(fileIdHex: begin.fileIdHex.lowercased(), fromKey: author.uppercased(),
                                          groupKey: group, size: 90_000, nowMs: at + kept),
                       GroupFileVectors.videoTail, "not the tail of the BEGIN that waits")
        XCTAssertNil(offers.tailOfBegin(fileIdHex: begin.fileIdHex, fromKey: author, groupKey: group, size: 90_001,
                                        nowMs: at), "the tail of a BEGIN of another size")
        XCTAssertNil(offers.tailOfBegin(fileIdHex: begin.fileIdHex, fromKey: other, groupKey: group, size: 90_000,
                                        nowMs: at), "the tail of a BEGIN of another peer")
        XCTAssertNil(offers.tailOfBegin(fileIdHex: begin.fileIdHex, fromKey: author, groupKey: group, size: 90_000,
                                        nowMs: at + kept + 1), "the tail of a BEGIN that waited over two minutes")

        let plain = OCTGroupFileOffers()
        plain.note(try XCTUnwrap(OCTGroupFileSignature.offer(of: Self.begin(name: "film.mp4", size: 90_000, created: 1,
                                                                            tail: Data()))),
                   fromKey: author, groupKey: group, nowMs: at)
        XCTAssertEqual(plain.tailOfBegin(fileIdHex: begin.fileIdHex, fromKey: author, groupKey: group, size: 90_000,
                                         nowMs: at), Data(), "a BEGIN of no tail")

        let single = try XCTUnwrap(OCTGroupFileSignature.offer(of: Self.single(name: "film.mp4", bytes: Self.bytes(900),
                                                                               created: 1)))
        let singles = OCTGroupFileOffers()
        singles.note(single, fromKey: author, groupKey: group, nowMs: at)
        let waiting = singles.offer(fileIdHex: single.fileIdHex, fromKey: author, groupKey: group, nowMs: at)
        XCTAssertTrue(waiting === single, "the 01 11 does not wait")
        XCTAssertNil(singles.tailOfBegin(fileIdHex: single.fileIdHex, fromKey: author, groupKey: group, size: 900,
                                         nowMs: at), "the tail of a 01 11")
    }

    // MARK: - The read of a kept file for its hash (main, 23.12.2026)

    /// The hash of a kept file is read 64 KiB at a time, its stop asked before each piece and once at its end: a file of
    /// three pieces and a part, one of two whole pieces, an empty one.
    func testTheHashOfAKeptFileIsRead64KiBAtATime() throws {
        let folder = try Self.folder()
        defer {
            try? FileManager.default.removeItem(at: folder)
        }
        let piece = Int(kOCTGroupFileSignatureHashPiece)
        XCTAssertEqual(piece, 65_536)
        for (count, asks) in [(3 * piece + 5, 5), (2 * piece, 3), (0, 1)] {
            let bytes = Self.bytes(count)
            let path = folder.appendingPathComponent("file-\(count).bin").path
            XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: bytes, attributes: nil))
            var asked = 0
            let sha = OCTGroupFileSignature.sha256(storedFileAtPath: path, stop: {
                asked += 1
                return false
            })
            XCTAssertEqual(sha, GroupFileVectors.sha256(bytes), "\(count) bytes")
            XCTAssertEqual(asked, asks, "the stop of the read of \(count) bytes")
        }
    }

    /// A read ends with no hash once its stop says so, and once its file is gone: a row or a file deleted ends the read
    /// of its file.
    func testAStopOrTheFileGoneEndsTheRead() throws {
        let folder = try Self.folder()
        defer {
            try? FileManager.default.removeItem(at: folder)
        }
        let path = folder.appendingPathComponent("film.mp4").path
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: Self.bytes(4 * Int(kOCTGroupFileSignatureHashPiece)),
                                                     attributes: nil))
        var asked = 0
        XCTAssertNil(OCTGroupFileSignature.sha256(storedFileAtPath: path, stop: {
            asked += 1
            return asked == 3
        }), "a read stopped has a hash")
        XCTAssertEqual(asked, 3, "the read went on after its stop")

        asked = 0
        XCTAssertNil(OCTGroupFileSignature.sha256(storedFileAtPath: path, stop: {
            asked += 1
            if asked == 2 {
                try? FileManager.default.removeItem(atPath: path)
            }
            return false
        }), "a file deleted while it was read has a hash")
        XCTAssertEqual(asked, 2, "the read went on after its file was gone")
    }

    /// One read of a file at a time: an ask for a file another read has under way waits for that read and takes its
    /// hash; an ask whose own stop says so ends its wait with none; and when the read under way stops, an ask that waited
    /// for it reads the file itself.
    func testTwoAsksForOneFileShareOneRead() throws {
        let folder = try Self.folder()
        defer {
            try? FileManager.default.removeItem(at: folder)
        }
        let bytes = Self.bytes(16 * Int(kOCTGroupFileSignatureHashPiece))
        let path = folder.appendingPathComponent("film.mp4").path
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: bytes, attributes: nil))
        let expected = GroupFileVectors.sha256(bytes)

        // The first read holds at its first piece until the test lets it go on.
        let firstHolds = DispatchSemaphore(value: 0)
        let firstGoesOn = DispatchSemaphore(value: 0)
        let firstRead = Self.read(path, stop: { asked in
            if asked == 1 {
                firstHolds.signal()
                firstGoesOn.wait()
            }
            return false
        })
        XCTAssertEqual(firstHolds.wait(timeout: .now() + 10), .success, "the first read did not start")
        let secondRead = Self.read(path, stop: { _ in false })
        XCTAssertEqual(secondRead.done.wait(timeout: .now() + 0.5), .timedOut,
                       "a second read of the file ran while the first was under way")
        let stoppedRead = Self.read(path, stop: { _ in true })
        XCTAssertEqual(stoppedRead.done.wait(timeout: .now() + 5), .success, "an ask that stopped waited on")
        XCTAssertNil(stoppedRead.sha256)
        firstGoesOn.signal()
        XCTAssertEqual(firstRead.done.wait(timeout: .now() + 10), .success)
        XCTAssertEqual(secondRead.done.wait(timeout: .now() + 10), .success)
        XCTAssertEqual(firstRead.sha256, expected)
        XCTAssertEqual(secondRead.sha256, expected, "the ask that waited took no hash")

        // The read under way stops at its first piece: the ask that waited for it reads the file itself.
        let ownerHolds = DispatchSemaphore(value: 0)
        let ownerStops = DispatchSemaphore(value: 0)
        let ownerRead = Self.read(path, stop: { asked in
            if asked == 1 {
                ownerHolds.signal()
                ownerStops.wait()
                return true
            }
            return false
        })
        XCTAssertEqual(ownerHolds.wait(timeout: .now() + 10), .success, "the read did not start")
        let waiterRead = Self.read(path, stop: { _ in false })
        XCTAssertEqual(waiterRead.done.wait(timeout: .now() + 0.5), .timedOut,
                       "a second read of the file ran while the first was under way")
        ownerStops.signal()
        XCTAssertEqual(ownerRead.done.wait(timeout: .now() + 10), .success)
        XCTAssertEqual(waiterRead.done.wait(timeout: .now() + 10), .success)
        XCTAssertNil(ownerRead.sha256)
        XCTAssertEqual(waiterRead.sha256, expected, "an ask whose read under way stopped took no hash")
    }

    /// A stop that asks the main queue never waits for it: it says NO until the main queue answered YES, and YES from then
    /// on; it asks at most once a second.
    func testAStopThatAsksTheMainQueueNeverWaitsForIt() {
        var gone = true
        var asked = 0
        let stop = OCTGroupFileSignature.stopAskingMainQueue {
            XCTAssertTrue(Thread.isMainThread, "the main queue was not asked")
            asked += 1
            return gone
        }
        let answered = DispatchSemaphore(value: 0)
        var first: Bool?
        DispatchQueue.global().async {
            first = stop()
            answered.signal()
        }
        // The main thread waits here: a stop that waited for it would not answer.
        XCTAssertEqual(answered.wait(timeout: .now() + 2), .success, "the stop waited for the main queue")
        XCTAssertEqual(first, false)
        XCTAssertEqual(asked, 0)
        RunLoop.current.run(until: Date().addingTimeInterval(0.2))
        XCTAssertEqual(asked, 1)
        XCTAssertTrue(stop(), "the stop did not take the answer of the main queue")
        gone = false
        XCTAssertTrue(stop(), "a stop said YES and then NO")

        var calls = 0
        let slow = OCTGroupFileSignature.stopAskingMainQueue {
            calls += 1
            return false
        }
        let start = Date()
        while Date().timeIntervalSince(start) < 0.9 {
            XCTAssertFalse(slow())
            RunLoop.current.run(until: Date().addingTimeInterval(0.03))
        }
        XCTAssertEqual(calls, 1, "the main queue was asked more than once in a second")
    }

    /// A read of the file at `path` on a queue of its own, its stop told how many times it was asked.
    private final class Read {
        let done = DispatchSemaphore(value: 0)
        private(set) var sha256: Data?

        init(path: String, stop: @escaping (Int) -> Bool) {
            var asked = 0
            DispatchQueue.global().async {
                self.sha256 = OCTGroupFileSignature.sha256(storedFileAtPath: path, stop: {
                    asked += 1
                    return stop(asked)
                })
                self.done.signal()
            }
        }
    }

    private static func read(_ path: String, stop: @escaping (Int) -> Bool) -> Read {
        return Read(path: path, stop: stop)
    }

    /// A BEGIN of v1 (01 12): the id, `created`, the name field, the size, the payload of a chunk and their count
    /// (docs/LARGE-FILES.md), then `tail`.
    private static func begin(fileId: Data = GroupFileVectors.fileId, name: String, size: UInt64, created: UInt32,
                              tail: Data) -> Data {
        let payload: UInt64 = 37_000 - 48
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x12]
        bytes += [UInt8](fileId)
        bytes += GroupFileVectors.bigEndian(created)
        bytes += nameField(name)
        bytes += GroupFileVectors.bigEndian(size)
        bytes += GroupFileVectors.bigEndian(UInt32(payload))
        bytes += GroupFileVectors.bigEndian(UInt32((size + payload - 1) / payload))
        return Data(bytes) + tail
    }

    /// A file in one packet (01 11): the id, `created`, the name field and the bytes.
    private static func single(name: String, bytes data: Data, created: UInt32) -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x11]
        bytes += [UInt8](GroupFileVectors.fileId)
        bytes += GroupFileVectors.bigEndian(created)
        bytes += nameField(name)
        return Data(bytes) + data
    }

    /// The 255 bytes of a name field: the name, then zeros.
    private static func nameField(_ name: String) -> [UInt8] {
        let bytes = Array(name.utf8.prefix(255))
        return bytes + [UInt8](repeating: 0, count: 255 - bytes.count)
    }

    private static func bytes(_ count: Int) -> Data {
        return Data((0 ..< count).map { UInt8(truncatingIfNeeded: $0 * 31 + $0 / 4_096) })
    }

    private static func folder() throws -> URL {
        let folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("group-file-signature-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        return folder
    }

    /// The pre-image of the inputs of the vectors, but for what a case says.
    private func preimage(groupId: Data = GroupFileVectors.groupA,
                          author: Data = GroupFileVectors.authorA,
                          fileId: Data = GroupFileVectors.fileId,
                          ts: UInt64 = GroupFileVectors.fileTs,
                          size: UInt64 = UInt64(GroupFileVectors.photo.count),
                          sha: Data = GroupFileVectors.sha256(GroupFileVectors.photo),
                          name: String = "photo.jpg",
                          tail: Data = Data()) -> Data? {
        return OCTGroupFileSignature.preimage(groupId: groupId, authorKey: author, fileId: fileId, timestamp: ts,
                                              size: size, fileSha256: sha, name: Data(name.utf8), tail: tail)
    }
}

/// The fixed inputs of the file vectors of ngc_histsync_vectors.py (section 12), which GroupFileSignatureTests and
/// GroupFileRecordTests build their cases of.
enum GroupFileVectors {
    /// FILE_ID: ff, 01 to 1e, 00, so that a client that reads it as a C string, or as hex, fails at once.
    static let fileId: Data = {
        var bytes: [UInt8] = [0xFF]
        bytes += (1 ... 30).map { UInt8($0) }
        bytes.append(0x00)
        return Data(bytes)
    }()
    static let groupA = Data((0 ..< 32).map { UInt8($0) })
    static let groupB = Data(repeating: 0xFF, count: 32)
    static let authorA = Data(repeating: 0xAA, count: 32)
    static let authorB = Data(count: 32)
    static let fileTs: UInt64 = 1_766_400_000
    /// PHOTO: ff d8 ff e0, the bytes 00 to ff four times, ff d9.
    static let photo: Data = {
        var bytes: [UInt8] = [0xFF, 0xD8, 0xFF, 0xE0]
        for _ in 0 ..< 4 {
            bytes += (0 ... 255).map { UInt8($0) }
        }
        bytes += [0xFF, 0xD9]
        return Data(bytes)
    }()
    static let voice = Data(String(repeating: "voice ", count: 100).utf8)
    static let poster: Data = {
        var bytes: [UInt8] = [0xFF, 0xD8]
        bytes += Array("poster".utf8)
        bytes += [0xFF, 0xD9]
        return Data(bytes)
    }()
    static let photoTail = posterTail(kind: 0x01, width: 1200, height: 1600, lengthMs: 0)
    static let videoTail = posterTail(kind: 0x02, width: 1920, height: 1080, lengthMs: 15_000)
    /// SIG_PATTERN: the bytes 0x40 to 0x7F where a signature goes.
    static let signaturePattern = Data((0x40 ..< 0x80).map { UInt8($0) })
    /// "Foto morya" in Cyrillic and a waving hand: a client that hashes a name as UTF-16 fails only here.
    static let utf8Name = "\u{424}\u{43E}\u{442}\u{43E} \u{43C}\u{43E}\u{440}\u{44F} \u{1F44B}.jpg"
    /// 125 Cyrillic letters of 2 bytes and ".jpeg": all 255 bytes of the name field, with no zero after them.
    static let longName = String(repeating: "\u{44F}", count: 125) + ".jpeg"

    /// poster_tail: "KQM", version 1, the kind, the sides and the length (big-endian), the poster's length, the poster.
    static func posterTail(kind: UInt8, width: UInt16, height: UInt16, lengthMs: UInt32) -> Data {
        var bytes: [UInt8] = Array("KQM".utf8)
        bytes += [0x01, kind]
        bytes += bigEndian(width)
        bytes += bigEndian(height)
        bytes += bigEndian(lengthMs)
        bytes += bigEndian(UInt16(poster.count))
        bytes += [UInt8](poster)
        return Data(bytes)
    }

    static func bigEndian<T: FixedWidthInteger>(_ value: T) -> [UInt8] {
        return withUnsafeBytes(of: value.bigEndian) { Array($0) }
    }

    static func sha256(_ data: Data) -> Data {
        return Data(SHA256.hash(data: data))
    }

    static func hex(_ data: Data) -> String {
        return data.map { String(format: "%02x", $0) }.joined()
    }

    /// The text of ngc_histsync_vectors.py, at the root of the repository.
    static func vectorsFile() throws -> String {
        let root = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
        return try String(contentsOf: root.appendingPathComponent("ngc_histsync_vectors.py"), encoding: .utf8)
    }
}
