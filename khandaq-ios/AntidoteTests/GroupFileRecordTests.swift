// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12, rules 4 and 5): the record of a group's file in the
 history (02 53, OCTGroupFileRecord), byte for byte as the file-record-* vectors of ngc_histsync_vectors.py say, which
 Android runs too, and read back. What a reader drops (rule 5), and a record a reader would drop is never made. The size
 a record says that a file of v1 has, the name its row shows and the tail its row is drawn from.
 */
final class GroupFileRecordTests: XCTestCase {
    private static let magic: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35]
    /// The name of the photo of the vectors: 25 bytes.
    private static let photoName = "photo_20261222_101500.jpg"

    /// file-record-signed, file-record-unsigned and file-record-withheld: their bytes, where each field of them goes and
    /// what a reader takes back of them. An unsigned record carries zeros for the hash and the signature, whatever it is
    /// given. The numbers of the contract.
    func testTheRecordsAreThoseOfTheSharedVectors() throws {
        let vectors = try GroupFileVectors.vectorsFile()
        let signed = try XCTUnwrap(record(flags: 0x03))
        let unsigned = try XCTUnwrap(record(flags: 0x00, size: (1 << 32) + 1, sha: Data(count: 32),
                                            signature: Data(count: 64), name: Data("film.mp4".utf8),
                                            tailOf: GroupFileVectors.videoTail))
        let withheld = try XCTUnwrap(record(flags: 0x05, sent: Data()))
        let cases: [(String, Data, Int, String)] = [
            ("file-record-signed", signed, 524, "3d6b5e18c6d2ef01ea825babc5a8139827baa74745d077c574afedffd91cdff8"),
            ("file-record-unsigned", unsigned, 524, "9b5497664388cc3961b8a62d5cadf770bd9cea4a46714a80b4124260ed7d6b57"),
            ("file-record-withheld", withheld, 499, "0829d97cce80df41e5410da5f21e135b7471eeb261232ab6d16e1e70702a4b41"),
        ]
        for (name, packet, length, digest) in cases {
            XCTAssertEqual(packet.count, length, name)
            XCTAssertEqual(GroupFileVectors.hex(GroupFileVectors.sha256(packet)), digest, name)
            XCTAssertTrue(vectors.contains("\"\(name)\": \"\(digest)\""), "\(name) is not in ngc_histsync_vectors.py")
            XCTAssertTrue(OCTGroupFileRecord.isFileRecord(packet), name)
        }
        XCTAssertEqual(record(flags: 0x00, size: (1 << 32) + 1, name: Data("film.mp4".utf8),
                              tailOf: GroupFileVectors.videoTail), unsigned,
                       "an unsigned record carries the hash and the signature it was given")

        let bytes = [UInt8](signed)
        XCTAssertEqual(Array(bytes[0 ..< 8]), Self.magic + [0x02, 0x53])
        XCTAssertEqual(Data(bytes[8 ..< 40]), GroupFileVectors.fileId)
        XCTAssertEqual(Data(bytes[40 ..< 72]), GroupFileVectors.authorA)
        XCTAssertEqual(Array(bytes[72 ..< 80]), GroupFileVectors.bigEndian(GroupFileVectors.fileTs))
        XCTAssertEqual(Array(bytes[80 ..< 105]), Array("Author".utf8) + [UInt8](repeating: 0, count: 19))
        XCTAssertEqual(bytes[105], 0x03)
        XCTAssertEqual(Array(bytes[106 ..< 114]), GroupFileVectors.bigEndian(UInt64(GroupFileVectors.photo.count)))
        XCTAssertEqual(Data(bytes[114 ..< 146]), GroupFileVectors.sha256(GroupFileVectors.photo))
        XCTAssertEqual(Data(bytes[146 ..< 210]), GroupFileVectors.signaturePattern)
        XCTAssertEqual(Array(bytes[210 ..< 465]), Array(Self.photoName.utf8) + [UInt8](repeating: 0, count: 230))
        XCTAssertEqual(Data(bytes[465 ..< 497]), GroupFileVectors.sha256(GroupFileVectors.photoTail))
        XCTAssertEqual(Array(bytes[497 ..< 499]), [0x00, 0x19])
        XCTAssertEqual(Data(bytes[499...]), GroupFileVectors.photoTail)

        let read = try XCTUnwrap(OCTGroupFileRecord.read(signed))
        XCTAssertEqual(read.fileId, GroupFileVectors.fileId)
        XCTAssertEqual(read.fileIdHex, GroupFileVectors.hex(GroupFileVectors.fileId).uppercased())
        XCTAssertEqual(read.authorKey, GroupFileVectors.authorA)
        XCTAssertEqual(read.authorKeyHex, String(repeating: "AA", count: 32))
        XCTAssertEqual(read.timestamp, GroupFileVectors.fileTs)
        XCTAssertEqual(read.authorName, Data("Author".utf8))
        XCTAssertEqual(read.flags, 0x03)
        XCTAssertTrue(read.isSigned)
        XCTAssertTrue(read.holds)
        XCTAssertFalse(read.withheld)
        XCTAssertEqual(read.size, UInt64(GroupFileVectors.photo.count))
        XCTAssertEqual(read.fileSha256, GroupFileVectors.sha256(GroupFileVectors.photo))
        XCTAssertEqual(read.signature, GroupFileVectors.signaturePattern)
        XCTAssertEqual(read.name, Data(Self.photoName.utf8))
        XCTAssertEqual(read.displayName, Self.photoName)
        XCTAssertEqual(read.tailSha256, GroupFileVectors.sha256(GroupFileVectors.photoTail))
        XCTAssertEqual(read.tail, GroupFileVectors.photoTail)

        let bare = try XCTUnwrap(OCTGroupFileRecord.read(unsigned))
        XCTAssertEqual(bare.flags, 0x00)
        XCTAssertFalse(bare.isSigned)
        XCTAssertFalse(bare.holds)
        XCTAssertNil(bare.fileSha256)
        XCTAssertNil(bare.signature)
        XCTAssertEqual(bare.size, (1 << 32) + 1)
        XCTAssertEqual(bare.displayName, "film.mp4")
        XCTAssertEqual(bare.tail, GroupFileVectors.videoTail)

        let withoutTail = try XCTUnwrap(OCTGroupFileRecord.read(withheld))
        XCTAssertEqual(withoutTail.flags, 0x05)
        XCTAssertTrue(withoutTail.isSigned)
        XCTAssertFalse(withoutTail.holds)
        XCTAssertTrue(withoutTail.withheld)
        XCTAssertEqual(withoutTail.tail, Data())
        XCTAssertEqual(withoutTail.tailSha256, GroupFileVectors.sha256(GroupFileVectors.photoTail))
        XCTAssertEqual(withoutTail.signature, GroupFileVectors.signaturePattern)

        XCTAssertEqual(kOCTGroupFileRecordPacketId, 0x53)
        XCTAssertEqual(Int(kOCTGroupFileRecordHeaderLength), 499)
        XCTAssertEqual(kOCTGroupFileRecordFlagSigned, 0x01)
        XCTAssertEqual(kOCTGroupFileRecordFlagHolds, 0x02)
        XCTAssertEqual(kOCTGroupFileRecordFlagWithheld, 0x04)
        XCTAssertEqual(Int(kOCTGroupFileRecordsAServe), 64)
    }

    /// A reader drops (rule 5) a record of another length than 499 bytes and its n, one with an n over 12,303, a tail
    /// that came whose bytes have another hash, a signed record whose tail did not come, a withheld tail that came or
    /// whose hash is that of no bytes, and another magic, version or id. The flags it does not know it reads as 0.
    func testAReaderDropsWhatRule5Drops() throws {
        let signed = try XCTUnwrap(record(flags: 0x03))
        let withheld = try XCTUnwrap(record(flags: 0x05, sent: Data()))

        XCTAssertNil(OCTGroupFileRecord.read(signed.prefix(523)), "a byte short")
        XCTAssertNil(OCTGroupFileRecord.read(signed + Data([0])), "a byte more")
        XCTAssertNil(OCTGroupFileRecord.read(signed.prefix(498)), "shorter than a record")
        // Of any length, it goes to no other reader.
        XCTAssertTrue(OCTGroupFileRecord.isFileRecord(signed.prefix(8)))
        XCTAssertFalse(OCTGroupFileRecord.isFileRecord(signed.prefix(7)))

        // The largest tail is read; one byte more is not, though its hash and its n say it.
        let largest = Data(repeating: 0x5A, count: 12_303)
        let full = try XCTUnwrap(record(flags: 0x00, sha: nil, signature: nil, tailOf: largest))
        XCTAssertEqual(OCTGroupFileRecord.read(full)?.tail, largest)
        var over = full + Data([0x5A])
        over.replaceSubrange(465 ..< 497, with: GroupFileVectors.sha256(largest + Data([0x5A])))
        over.replaceSubrange(497 ..< 499, with: GroupFileVectors.bigEndian(UInt16(12_304)))
        XCTAssertNil(OCTGroupFileRecord.read(over), "a tail over 12,303 bytes")

        var flipped = signed
        flipped[flipped.count - 1] ^= 0x01
        XCTAssertNil(OCTGroupFileRecord.read(flipped), "a tail whose bytes have another hash")

        var noTail = signed.prefix(499)
        noTail.replaceSubrange(497 ..< 499, with: [0x00, 0x00])
        XCTAssertNil(OCTGroupFileRecord.read(noTail), "a signed record whose tail did not come")

        for flags: UInt8 in [0x05, 0x07] {
            var sentAnyway = signed
            sentAnyway[105] = flags
            XCTAssertNil(OCTGroupFileRecord.read(sentAnyway), String(format: "a withheld tail that came, flags %02X", flags))
        }

        var ofNothing = withheld
        ofNothing.replaceSubrange(465 ..< 497, with: GroupFileVectors.sha256(Data()))
        XCTAssertNil(OCTGroupFileRecord.read(ofNothing), "a withheld tail of no bytes")

        let changes: [(Int, UInt8)] = [(0, 0x67), (6, 0x01), (7, 0x52)]
        for (index, byte) in changes {
            var other = signed
            other[index] = byte
            XCTAssertNil(OCTGroupFileRecord.read(other), "byte \(index)")
            XCTAssertFalse(OCTGroupFileRecord.isFileRecord(other), "byte \(index)")
        }

        var unknownFlags = withheld
        unknownFlags[105] = 0xFD
        let read = try XCTUnwrap(OCTGroupFileRecord.read(unknownFlags), "flags it does not know")
        XCTAssertEqual(read.flags, 0x05)
        XCTAssertTrue(read.isSigned)
        XCTAssertTrue(read.withheld)
        XCTAssertFalse(read.holds)
    }

    /// A record a reader would drop is never made: a field of another size, an author's name over 25 bytes, a name over
    /// 255 bytes or with a zero byte, a tail over 12,303 bytes, a flag this client does not know, a signed record
    /// without its hash or its signature, a tail its hash is not of, a withheld tail that goes or whose hash is that of
    /// no bytes.
    func testARecordAReaderWouldDropIsNeverBuilt() {
        XCTAssertNotNil(record(flags: 0x03))
        XCTAssertNotNil(record(flags: 0x03, name: Data(), authorName: Data()), "no name and no author's name")
        XCTAssertNotNil(record(flags: 0x03, name: Data(repeating: 0x6E, count: 255),
                               authorName: Data(repeating: 0x41, count: 25)))
        XCTAssertNil(record(flags: 0x03, name: Data(repeating: 0x6E, count: 256)), "a name over 255 bytes")
        XCTAssertNil(record(flags: 0x03, name: Data("photo\u{0}.jpg".utf8)), "a name with a zero byte")
        XCTAssertNil(record(flags: 0x03, authorName: Data(repeating: 0x41, count: 26)), "an author's name over 25 bytes")
        XCTAssertNil(record(flags: 0x03, fileId: Data(count: 31)), "an id of 31 bytes")
        XCTAssertNil(record(flags: 0x03, author: Data(count: 33)), "an author of 33 bytes")
        XCTAssertNil(record(flags: 0x00, sha: nil, signature: nil, tailOf: Data(repeating: 0x5A, count: 12_304)),
                     "a tail over 12,303 bytes")
        XCTAssertNil(record(flags: 0x08), "a flag it does not know")
        XCTAssertNil(record(flags: 0x03, sha: nil), "signed, without its hash")
        XCTAssertNil(record(flags: 0x03, signature: GroupFileVectors.signaturePattern.prefix(63)), "a signature of 63 bytes")
        XCTAssertNil(record(flags: 0x03, sent: GroupFileVectors.videoTail), "a tail its hash is not of")
        XCTAssertNil(record(flags: 0x05), "a withheld tail that goes")
        XCTAssertNil(record(flags: 0x05, tailOf: Data(), sent: Data()), "a withheld tail of no bytes")
        XCTAssertNil(OCTGroupFileRecord.packet(fileId: GroupFileVectors.fileId, authorKey: GroupFileVectors.authorA,
                                               timestamp: 1, authorName: Data(), flags: 0, size: 1, fileSha256: nil,
                                               signature: nil, name: Data(), tailSha256: Data(count: 31), tail: Data()),
                     "a hash of the tail of 31 bytes")
    }

    /// A record says a size a file of v1 has, 1 byte to 200 MiB. Its row shows its name as the name of a BEGIN is read,
    /// "file" for none and for one that is no UTF-8, and is drawn from its tail as from the BEGIN it stands for: a tail
    /// of the kind of its name; none of another kind, nor when there is no tail.
    func testTheSizeAndTheNameARecordGivesItsRow() throws {
        XCTAssertFalse(OCTGroupFileRecord.takesSize(0))
        XCTAssertTrue(OCTGroupFileRecord.takesSize(1))
        XCTAssertTrue(OCTGroupFileRecord.takesSize(209_715_200))
        XCTAssertFalse(OCTGroupFileRecord.takesSize(209_715_201))
        XCTAssertFalse(OCTGroupFileRecord.takesSize((1 << 32) + 1))

        func shown(_ name: Data) throws -> String {
            let packet = try XCTUnwrap(record(flags: 0x03, name: name))
            return try XCTUnwrap(OCTGroupFileRecord.read(packet)).displayName
        }
        XCTAssertEqual(try shown(Data(GroupFileVectors.utf8Name.utf8)), GroupFileVectors.utf8Name)
        XCTAssertEqual(try shown(Data(GroupFileVectors.longName.utf8)), GroupFileVectors.longName)
        XCTAssertEqual(try shown(Data()), "file")
        XCTAssertEqual(try shown(Data([0xFF, 0xFE, 0x2E, 0x6A, 0x70, 0x67])), "file")

        let photo = try XCTUnwrap(OCTBeginTail.tail(recordFileId: GroupFileVectors.fileId, name: Data(Self.photoName.utf8),
                                                    tail: GroupFileVectors.photoTail))
        XCTAssertEqual(photo.kind, .photo)
        XCTAssertEqual(photo.width, 1200)
        XCTAssertEqual(photo.height, 1600)
        XCTAssertEqual(photo.durationMs, 0)
        let video = try XCTUnwrap(OCTBeginTail.tail(recordFileId: GroupFileVectors.fileId, name: Data("film.mp4".utf8),
                                                    tail: GroupFileVectors.videoTail))
        XCTAssertEqual(video.kind, .video)
        XCTAssertEqual(video.width, 1920)
        XCTAssertEqual(video.height, 1080)
        XCTAssertEqual(video.durationMs, 15_000)
        XCTAssertNil(OCTBeginTail.tail(recordFileId: GroupFileVectors.fileId, name: Data("film.mp4".utf8),
                                       tail: GroupFileVectors.photoTail), "a tail of another kind than its name")
        XCTAssertNil(OCTBeginTail.tail(recordFileId: GroupFileVectors.fileId, name: Data(Self.photoName.utf8), tail: Data()),
                     "no tail")
        XCTAssertNil(OCTBeginTail.tail(recordFileId: Data(count: 31), name: Data(Self.photoName.utf8),
                                       tail: GroupFileVectors.photoTail), "an id of 31 bytes")
    }

    /// A record of the inputs of the vectors, but for what a case says: `tailOf` is the tail whose hash it carries,
    /// `sent` the tail that goes, that tail unless it says.
    private func record(flags: UInt8,
                        size: UInt64 = UInt64(GroupFileVectors.photo.count),
                        sha: Data? = GroupFileVectors.sha256(GroupFileVectors.photo),
                        signature: Data? = GroupFileVectors.signaturePattern,
                        name: Data = Data(GroupFileRecordTests.photoName.utf8),
                        authorName: Data = Data("Author".utf8),
                        fileId: Data = GroupFileVectors.fileId,
                        author: Data = GroupFileVectors.authorA,
                        tailOf: Data = GroupFileVectors.photoTail,
                        sent: Data? = nil) -> Data? {
        return OCTGroupFileRecord.packet(fileId: fileId, authorKey: author, timestamp: GroupFileVectors.fileTs,
                                         authorName: authorName, flags: flags, size: size, fileSha256: sha,
                                         signature: signature, name: name, tailSha256: GroupFileVectors.sha256(tailOf),
                                         tail: sent ?? tailOf)
    }
}
