// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12, rule 1): the pre-image of 220 bytes an author signs of a
 file of the group (OCTGroupFileSignature), byte for byte as the file-* vectors of ngc_histsync_vectors.py say, which
 Android runs too. The pre-image made from the hash of a tail, as a record carries it, is the one made from the tail; a
 field of another size makes none; and the hash of a file kept here is the hash of its bytes, read a piece at a time.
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
