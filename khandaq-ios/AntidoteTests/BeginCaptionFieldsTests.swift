// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): the fields of a group BEGIN as iOS reads them (OCTBeginCaption), against
/// the vectors every client runs, tools/large-files/large_file_vectors.json: the caption after the poster of a tail of
/// v1, after the header of a tail of kind 00 and after the 355 bytes of a BEGIN of v2; the same caption from the tail
/// the record of the file carries; the hash of the bytes it came in; the times of its rows; and how long a caption
/// waits for the row of its file (OCTBeginCaptions).
final class BeginCaptionFieldsTests: XCTestCase {
    func testTheConstantsAreThoseOfTheVectors() throws {
        let said = try XCTUnwrap(try Self.vectors()["fieldsConstants"] as? [String: Any],
                                 "the vectors have no fieldsConstants")
        XCTAssertEqual(Self.number(said["fieldHeader"]), Int64(kOCTBeginFieldHeader))
        XCTAssertEqual(Self.number(said["captionType"]), Int64(kOCTBeginFieldCaption))
        XCTAssertEqual(Self.number(said["captionMaxMessages"]), Int64(kOCTBeginCaptionMostMessages))
        XCTAssertEqual(Self.number(said["messageMaxBytes"]), Int64(kOCTBeginCaptionMessageMostBytes))
        XCTAssertEqual(Self.number(said["tailKindNone"]), Int64(kOCTBeginTailKindNone))
        XCTAssertEqual(Self.number(said["tailMaxBytes"]), Int64(kOCTBeginTailMostBytes))
        XCTAssertEqual(Self.number(said["beginV2Length"]), Int64(kOCTLargeFileBeginV2Length))
        XCTAssertEqual(Self.number(said["beginV2MaxBytes"]), Int64(kOCTBeginV2MostBytes))
    }

    /// Every BEGIN of v1 of the vectors, and the caption its fields carry or none: after a poster, after a tail of kind
    /// 00, a field of another type before it, two captions, a caption that says nothing, a tail that is ignored or too
    /// long, no tail.
    func testEveryCaseOfTheFieldsOfATail() throws {
        try assertEveryCase(of: "tailFieldsRead", atLeast: 23)
    }

    /// Every BEGIN of v2 of the vectors, and the caption its fields carry or none: a BEGIN that section 3 does not take
    /// carries none.
    func testEveryCaseOfTheFieldsOfABeginOfV2() throws {
        try assertEveryCase(of: "beginV2FieldsRead", atLeast: 6)
    }

    /// The BEGIN of v1 a writer makes of the vectors (tailFields) says its caption of three messages, with the hash of
    /// its tail; the tail alone, as the record of the file carries it, says the same caption with the same hash. A
    /// record that withholds its tail brings none, and neither does the tail of a photo on the name of a video.
    func testTheCaptionOfABeginAndOfTheRecordOfItsFileAreOne() throws {
        let one = try XCTUnwrap(try Self.vectors()["tailFields"] as? [String: Any], "the vectors have no tailFields")
        let begin = Self.bytes(one["expectHex"] as? String ?? "")
        XCTAssertEqual(begin.count, Int(Self.number(one["expectLength"])))
        let want = (one["captionHex"] as? [String] ?? []).map { $0.lowercased() }
        XCTAssertEqual(want.count, 3)

        let read = try XCTUnwrap(OCTBeginCaption.caption(begin: begin), "the BEGIN of the writer says no caption")
        XCTAssertEqual(read.messages.map(Self.hex), want)
        let tail = Self.bytes(one["expectTailHex"] as? String ?? "")
        XCTAssertEqual(begin.subdata(in: 315 ..< begin.count), tail)
        XCTAssertEqual(read.tailSha256, GroupFileVectors.sha256(tail))

        let fileId = Self.bytes(one["msgIdHex"] as? String ?? "")
        let name = Data((one["name"] as? String ?? "").utf8)
        let record = try XCTUnwrap(OCTBeginCaption.caption(recordFileId: fileId, name: name, tail: tail),
                                   "the tail of the record says no caption")
        XCTAssertEqual(record.messages.map(Self.hex), want)
        XCTAssertEqual(record.texts, read.texts)
        XCTAssertEqual(record.tailSha256, read.tailSha256)

        XCTAssertNil(OCTBeginCaption.caption(recordFileId: fileId, name: name, tail: Data()), "a withheld tail")
        XCTAssertNil(OCTBeginCaption.caption(recordFileId: fileId, name: Data("IMG_2041.mp4".utf8), tail: tail),
                     "the tail of a photo on the name of a video")
        XCTAssertNil(OCTBeginCaption.caption(recordFileId: fileId.prefix(31), name: name, tail: tail),
                     "an id of 31 bytes")
    }

    /// The BEGIN of v2 a writer makes of the vectors (beginV2Fields) says its caption, its fields right after its 355
    /// bytes; the largest caption, 14 messages of 1,372 bytes, stays within what a sender writes and is read whole, and
    /// a message more says nothing.
    func testTheCaptionOfABeginOfV2AndTheLargestOne() throws {
        let one = try XCTUnwrap(try Self.vectors()["beginV2Fields"] as? [String: Any],
                                "the vectors have no beginV2Fields")
        let begin = Self.bytes(one["expectHex"] as? String ?? "")
        XCTAssertEqual(begin.count, Int(Self.number(one["expectLength"])))
        XCTAssertEqual(OCTBeginCaption.fieldsOffset(begin: begin), UInt(kOCTLargeFileBeginV2Length))
        let read = try XCTUnwrap(OCTBeginCaption.caption(begin: begin), "the BEGIN of v2 of the writer says no caption")
        XCTAssertEqual(read.messages.map(Self.hex), (one["captionHex"] as? [String] ?? []).map { $0.lowercased() })
        let tail = begin.subdata(in: Int(kOCTLargeFileBeginV2Length) ..< begin.count)
        XCTAssertEqual(read.tailSha256, GroupFileVectors.sha256(tail))

        let bare = Self.bytes(one["beginHex"] as? String ?? "")
        XCTAssertEqual(bare.count, Int(kOCTLargeFileBeginV2Length))
        let most = Int(kOCTBeginCaptionMostMessages)
        let messages = (0 ..< most).map { String(repeating: String(Character(UnicodeScalar(UInt8(0x61 + $0)))),
                                                 count: Int(kOCTBeginCaptionMessageMostBytes)) }
        let largest = bare + Self.captionField(messages)
        XCTAssertEqual(largest.count, Int(Self.number(one["largestCaptionLength"])))
        XCTAssertLessThanOrEqual(largest.count, Int(kOCTBeginV2MostBytes))
        XCTAssertEqual(OCTBeginCaption.caption(begin: largest)?.texts, messages)
        XCTAssertNil(OCTBeginCaption.caption(begin: bare + Self.captionField(messages + ["o"])), "15 messages")
    }

    /// The rows of a caption stand right after the row of their file, at its time plus 1 + j ms.
    func testTheRowsOfACaptionStandRightAfterTheRowOfTheirFile() throws {
        let all = try XCTUnwrap(try Self.vectors()["captionRows"] as? [[String: Any]],
                                "the vectors have no captionRows")
        XCTAssertGreaterThanOrEqual(all.count, 2)
        for one in all {
            let times = OCTBeginCaption.rowTimesMs(fileRowMs: Self.number(one["fileRowMs"]),
                                                   count: UInt(clamping: Self.number(one["messages"])))
            XCTAssertEqual(times.map { $0.int64Value }, (one["expect"] as? [NSNumber] ?? []).map { $0.int64Value })
        }
    }

    /// A caption waits for the row of its file 120 s, by group, file and the peer it came from, in any case of their
    /// hex; the one of a file from a peer takes the place of the one before; at most 256 wait, the oldest going first;
    /// and one that came more than 120 s after now goes too: the clock was set back.
    func testACaptionWaitsForTheRowOfItsFileTwoMinutes() throws {
        let begin = Self.photoBegin(caption: ["The sea this morning"])
        let first = try XCTUnwrap(OCTBeginCaption.caption(begin: begin))
        let second = try XCTUnwrap(OCTBeginCaption.caption(begin: Self.photoBegin(caption: ["Look"])))
        let store = OCTBeginCaptions()
        let now: Int64 = 1_797_327_000_123
        store.note(first, fileIdHex: "ab01", fromKey: "cd02", groupKey: "group", nowMs: now)
        let kept = store.caption(fileIdHex: "AB01", fromKey: "CD02", groupKey: "group", nowMs: now + 120_000)
        XCTAssertEqual(kept?.texts, ["The sea this morning"])
        XCTAssertNil(store.caption(fileIdHex: "AB01", fromKey: "EF03", groupKey: "group", nowMs: now), "another peer")
        XCTAssertNil(store.caption(fileIdHex: "AB01", fromKey: "CD02", groupKey: "other", nowMs: now), "another group")
        store.note(second, fileIdHex: "AB01", fromKey: "cd02", groupKey: "group", nowMs: now + 1)
        XCTAssertEqual(store.count(atMs: now + 1), 1)
        XCTAssertEqual(store.caption(fileIdHex: "ab01", fromKey: "cd02", groupKey: "group", nowMs: now + 1)?.texts,
                       ["Look"])
        XCTAssertNil(store.caption(fileIdHex: "ab01", fromKey: "cd02", groupKey: "group", nowMs: now + 120_002),
                     "a caption waited more than 120 s")

        for index in 0 ..< 257 {
            store.note(first, fileIdHex: String(format: "%04x", index), fromKey: "cd02", groupKey: "group", nowMs: now)
        }
        XCTAssertEqual(store.count(atMs: now), 256)
        XCTAssertNil(store.caption(fileIdHex: "0000", fromKey: "cd02", groupKey: "group", nowMs: now),
                     "the oldest stayed")
        XCTAssertNotNil(store.caption(fileIdHex: "0100", fromKey: "cd02", groupKey: "group", nowMs: now))
        XCTAssertEqual(store.count(atMs: now - 120_001), 0, "captions from after now stayed")
    }

    // MARK: - Helpers

    private func assertEveryCase(of name: String, atLeast: Int) throws {
        let all = try XCTUnwrap(try Self.vectors()[name] as? [[String: Any]], "the vectors have no \(name)")
        XCTAssertGreaterThanOrEqual(all.count, atLeast, name)
        var wrong: [String] = []
        for one in all {
            let what = one["what"] as? String ?? "?"
            let begin = Self.bytes(one["hex"] as? String ?? "")
            let read = OCTBeginCaption.caption(begin: begin)
            guard let said = one["expect"] as? [String: Any] else {
                if let read = read {
                    wrong.append("\(what): read \(read.messages.map(Self.hex)), none said")
                }
                continue
            }
            let want = (said["captionHex"] as? [String] ?? []).map { $0.lowercased() }
            guard let caption = read else {
                wrong.append("\(what): none read, \(want) said")
                continue
            }
            if caption.messages.map(Self.hex) != want {
                wrong.append("\(what): read \(caption.messages.map(Self.hex)), \(want) said")
            }
            // Each message read as a text of the group is read: the words of its UTF-8.
            let words = caption.messages.map { String(data: $0, encoding: .utf8) }
            let differs = zip(caption.texts, words).contains { $1 != nil && $0 != $1 }
            if caption.texts.count != words.count || differs {
                wrong.append("\(what): words \(caption.texts), \(words) said")
            }
            // The hash of every byte after the first 315 of v1, or the first 355 of v2.
            let after = begin.count > 6 && begin[6] == kOCTLargeFileVersionV2 ? Int(kOCTLargeFileBeginV2Length) : 315
            if begin.count < after
                || caption.tailSha256 != GroupFileVectors.sha256(begin.subdata(in: after ..< begin.count)) {
                wrong.append("\(what): the hash of its tail differs")
            }
        }
        XCTAssertTrue(wrong.isEmpty, "\(wrong.count) of \(all.count) differ:\n" + wrong.joined(separator: "\n"))
    }

    private static func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/large-files/large_file_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    /// A BEGIN of v1 of a photo, its poster tail (GroupFileVectors.photoTail) and the field of `caption` after it.
    static func photoBegin(caption: [String]) -> Data {
        var begin = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x12])
        begin.append(Data(repeating: 0x5E, count: 32))
        begin.append(Data(GroupFileVectors.bigEndian(UInt32(1_797_327_000))))
        var name = Data("IMG_2041.jpg".utf8)
        name.append(Data(count: 255 - name.count))
        begin.append(name)
        begin.append(Data(GroupFileVectors.bigEndian(UInt64(4_000))))
        begin.append(Data(GroupFileVectors.bigEndian(UInt32(36_952))))
        begin.append(Data(GroupFileVectors.bigEndian(UInt32(1))))
        return begin + GroupFileVectors.photoTail + captionField(caption)
    }

    /// The field of a caption of `messages`: type 01, its length, the count and each message after its length.
    static func captionField(_ messages: [String]) -> Data {
        var value = Data([UInt8(truncatingIfNeeded: messages.count)])
        for message in messages {
            let bytes = Data(message.utf8)
            value.append(Data(GroupFileVectors.bigEndian(UInt16(truncatingIfNeeded: bytes.count))))
            value.append(bytes)
        }
        var field = Data([kOCTBeginFieldCaption])
        field.append(Data(GroupFileVectors.bigEndian(UInt16(truncatingIfNeeded: value.count))))
        field.append(value)
        return field
    }

    private static func number(_ value: Any?) -> Int64 {
        return (value as? NSNumber)?.int64Value ?? -1
    }

    /// The bytes of `hex`; empty when it is not hex (a test never traps).
    private static func bytes(_ hex: String) -> Data {
        var out = Data()
        var index = hex.startIndex
        while index < hex.endIndex {
            guard let next = hex.index(index, offsetBy: 2, limitedBy: hex.endIndex),
                  let byte = UInt8(hex[index ..< next], radix: 16) else {
                return Data()
            }
            out.append(byte)
            index = next
        }
        return out
    }

    private static func hex(_ data: Data) -> String {
        return data.map { String(format: "%02x", $0) }.joined()
    }
}
