// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): the fields of a group BEGIN of ours as a sender writes them
/// (OCTBeginCaption captionField(messages:), posterRoom(field:) and beginV2(_:withField:), OCTBeginTail
/// write(kind:width:height:durationMs:poster:fields:)), against the vectors every client runs,
/// tools/large-files/large_file_vectors.json: tailFieldsWrite, tailFields, beginV2Fields and the tails of kind 00 of
/// tailFieldsRead. What a sender writes, a member reads back (OCTBeginCaption caption(begin:)).
final class BeginCaptionFieldsWriteTests: XCTestCase {
    /// The kind of a tail of a photo and of a video, as write(kind:...:fields:) takes it.
    private static let photo = OCTBeginTailKind.photo.rawValue
    private static let video = OCTBeginTailKind.video.rawValue

    /// The switch of the build is off, and the app hands it to objcTox, whose transfer sends by it.
    func testTheSwitchIsOffInThisBuild() throws {
        XCTAssertFalse(LargeFileRules.groupCaptionFieldsSend)
        let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
        func source(_ path: String) throws -> String {
            return try String(contentsOf: root.appendingPathComponent(path), encoding: .utf8)
        }
        XCTAssertTrue(try source("Antidote/LargeFileRules.swift").contains("static let groupCaptionFieldsSend = false"))
        XCTAssertTrue(try source("Antidote/AutomationCoordinator.swift")
            .contains("submanagerGroups?.groupCaptionFieldsSend = LargeFileRules.groupCaptionFieldsSend"))
        XCTAssertTrue(try source("Antidote/OCTSubmanagerGroupsMock.swift")
            .contains("var groupCaptionFieldsSend = false"))
        let groups = try source("local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m")
        XCTAssertTrue(groups.contains("self.fileTransfer.captionFieldsSendOn = groupCaptionFieldsSend;"))
        XCTAssertTrue(groups.contains("self.fileTransfer.captionFieldsSendOn = self.groupCaptionFieldsSend;"))
    }

    /// tailFieldsWrite: the field of each caption, by the lengths of its messages, and the room it leaves the poster of
    /// a tail of v1; none for a caption that is never written. What is written, a member reads back: in the tail of a
    /// photo where it has room, in a BEGIN of v2 where it has none there.
    func testACaptionFieldIsWrittenAsTheVectorsWriteItAndReadBack() throws {
        let v2 = try XCTUnwrap(try Self.vectors()["beginV2Fields"] as? [String: Any],
                               "the vectors have no beginV2Fields")
        let beginV2 = Self.bytes(v2["beginHex"] as? String ?? "")
        let all = try XCTUnwrap(try Self.vectors()["tailFieldsWrite"] as? [[String: Any]],
                                "the vectors have no tailFieldsWrite")
        XCTAssertEqual(all.count, 10)
        for one in all {
            let what = one["what"] as? String ?? "?"
            let messages = (one["messageLengths"] as? [NSNumber] ?? [])
                .map { Data(repeating: 0x61, count: max(0, $0.intValue)) }
            let field = OCTBeginCaption.captionField(messages: messages)
            guard let fieldLength = one["expectFieldsLength"] as? NSNumber else {
                XCTAssertNil(field, what)
                XCTAssertEqual(OCTBeginCaption.posterRoom(field: field), -1, what)
                continue
            }
            guard let field = field else {
                XCTFail("\(what): no field written")
                continue
            }
            XCTAssertEqual(field.count, fieldLength.intValue, what)
            let room = OCTBeginCaption.posterRoom(field: field)
            XCTAssertEqual(room, (one["expectPosterRoom"] as? NSNumber)?.intValue ?? -1, what)

            let tail = OCTBeginTail.write(kind: Self.photo, width: 4032, height: 3024, durationMs: 0, poster: nil,
                                          fields: field)
            if room < 0 {
                XCTAssertNil(tail, "\(what): no room in a tail of v1")
            }
            else if let tail = tail {
                let begin = Self.beginOfV1(name: "IMG_2041.jpg", size: 3_600_000) + tail
                Self.assertRead(messages, OCTBeginCaption.caption(begin: begin), "\(what) (v1)")
            }
            else {
                XCTFail("\(what): no tail of v1 written")
            }
            let withField = OCTBeginCaption.beginV2(beginV2, withField: field)
            XCTAssertNotNil(withField, "\(what) (v2)")
            Self.assertRead(messages, withField.flatMap { OCTBeginCaption.caption(begin: $0) }, "\(what) (v2)")
        }
    }

    /// tailFields: every byte of the BEGIN of a photo with its poster and a caption of three messages.
    func testTheTailOfAPhotoWithItsCaptionIsWrittenByteForByte() throws {
        let one = try XCTUnwrap(try Self.vectors()["tailFields"] as? [String: Any], "the vectors have no tailFields")
        let messages = (one["captionHex"] as? [String] ?? []).map(Self.bytes)
        XCTAssertEqual(messages.count, 3)
        let field = try XCTUnwrap(OCTBeginCaption.captionField(messages: messages), "no field written")
        XCTAssertEqual(field, Self.bytes(one["expectFieldsHex"] as? String ?? ""))
        XCTAssertEqual(OCTBeginCaption.posterRoom(field: field), Int(Self.number(one["expectPosterRoom"])))
        let poster = Self.bytes(one["posterHex"] as? String ?? "")
        let tail = try XCTUnwrap(OCTBeginTail.write(kind: Self.photo, width: Int(Self.number(one["width"])),
                                                    height: Int(Self.number(one["height"])),
                                                    durationMs: UInt32(clamping: Self.number(one["durationMs"])),
                                                    poster: poster, fields: field), "no tail written")
        XCTAssertEqual(tail, Self.bytes(one["expectTailHex"] as? String ?? ""))
        let whole = Self.beginOfV1(msgId: Self.bytes(one["msgIdHex"] as? String ?? ""),
                                   name: one["name"] as? String ?? "",
                                   size: UInt64(clamping: Self.number(one["size"]))) + tail
        XCTAssertEqual(whole.count, Int(Self.number(one["expectLength"])))
        XCTAssertEqual(whole, Self.bytes(one["expectHex"] as? String ?? ""))
        // With no field, the tail is the one of a photo as before.
        XCTAssertEqual(OCTBeginTail.write(kind: Self.photo, width: 4032, height: 3024, durationMs: 0, poster: poster,
                                          fields: nil),
                       OCTBeginTail.write(kind: .photo, width: 4032, height: 3024, durationMs: 0, poster: poster))
    }

    /// The tails of kind 00 of tailFieldsRead, as a sender writes them: a file without a picture with the text sent
    /// with it, and a forwarded voice note with its line. Kind 00 says nothing of the file and holds fields alone.
    func testAFileWithoutAPictureWritesItsCaptionInATailOfKind00() throws {
        let all = try XCTUnwrap(try Self.vectors()["tailFieldsRead"] as? [[String: Any]],
                                "the vectors have no tailFieldsRead")
        let none = Int(kOCTBeginTailKindNone)
        var written = 0
        for one in all {
            let what = one["what"] as? String ?? "?"
            guard what.contains("a tail of kind 00, and") else {
                continue
            }
            written += 1
            let begin = Self.bytes(one["hex"] as? String ?? "")
            XCTAssertGreaterThan(begin.count, 315, what)
            let said = (one["expect"] as? [String: Any])?["captionHex"] as? [String] ?? []
            guard begin.count > 315, let field = OCTBeginCaption.captionField(messages: said.map(Self.bytes)) else {
                XCTFail("\(what): no field written")
                continue
            }
            XCTAssertEqual(OCTBeginTail.write(kind: none, width: 0, height: 0, durationMs: 0, poster: nil,
                                              fields: field),
                           begin.subdata(in: 315 ..< begin.count), what)
        }
        XCTAssertEqual(written, 2)

        let field = try XCTUnwrap(OCTBeginCaption.captionField(messages: [Data("The notes of today".utf8)]))
        XCTAssertNil(OCTBeginTail.write(kind: none, width: 640, height: 480, durationMs: 0, poster: nil, fields: field),
                     "sides")
        XCTAssertNil(OCTBeginTail.write(kind: none, width: 0, height: 0, durationMs: 12_000, poster: nil,
                                        fields: field), "a length")
        XCTAssertNil(OCTBeginTail.write(kind: none, width: 0, height: 0, durationMs: 0, poster: Data(count: 5),
                                        fields: field), "a poster")
        XCTAssertNil(OCTBeginTail.write(kind: none, width: 0, height: 0, durationMs: 0, poster: nil, fields: nil),
                     "no field")
    }

    /// A tail of v1 never passes 12,303 bytes: the poster takes what the field leaves, and the caption goes whole.
    func testATailStaysWithin12303BytesAndThePosterGivesWay() throws {
        let three = (0 ..< 3).map { _ in Data(repeating: 0x62, count: Int(kOCTBeginCaptionMessageMostBytes)) }
        let field = try XCTUnwrap(OCTBeginCaption.captionField(messages: three), "no field written")
        let room = OCTBeginCaption.posterRoom(field: field)
        XCTAssertEqual(room, 8_162)
        guard room > 0 else {
            return
        }

        let within = OCTBeginTail.write(kind: Self.video, width: 1920, height: 1080, durationMs: 3_723_000,
                                        poster: Data(count: room), fields: field)
        XCTAssertEqual(within?.count, Int(kOCTBeginTailMostBytes))
        XCTAssertNil(OCTBeginTail.write(kind: Self.video, width: 1920, height: 1080, durationMs: 3_723_000,
                                        poster: Data(count: room + 1), fields: field))

        let bare = try XCTUnwrap(OCTBeginTail.write(kind: Self.video, width: 1920, height: 1080,
                                                    durationMs: 3_723_000, poster: nil, fields: field))
        XCTAssertEqual(bare.count, 15 + field.count)
        let begin = Self.beginOfV1(name: "lesson.mp4", size: 155_100_000) + bare
        Self.assertRead(three, OCTBeginCaption.caption(begin: begin), "no poster")
    }

    /// beginV2Fields: a BEGIN of v2 carries its caption after its 355 bytes, within the 37,000 bytes of a packet.
    func testABeginOfV2CarriesItsCaptionAfterIts355Bytes() throws {
        let one = try XCTUnwrap(try Self.vectors()["beginV2Fields"] as? [String: Any],
                                "the vectors have no beginV2Fields")
        let bare = Self.bytes(one["beginHex"] as? String ?? "")
        XCTAssertEqual(bare.count, Int(kOCTLargeFileBeginV2Length))
        let field = try XCTUnwrap(OCTBeginCaption.captionField(messages: (one["captionHex"] as? [String] ?? [])
                                                                .map(Self.bytes)), "no field written")
        XCTAssertEqual(field, Self.bytes(one["expectFieldsHex"] as? String ?? ""))
        let begin = try XCTUnwrap(OCTBeginCaption.beginV2(bare, withField: field), "no BEGIN of v2 written")
        XCTAssertEqual(begin.count, Int(Self.number(one["expectLength"])))
        XCTAssertEqual(begin, Self.bytes(one["expectHex"] as? String ?? ""))

        let largest = (0 ..< Int(kOCTBeginCaptionMostMessages)).map { _ in
            Data(repeating: 0x61, count: Int(kOCTBeginCaptionMessageMostBytes))
        }
        let most = try XCTUnwrap(OCTBeginCaption.captionField(messages: largest)
                                    .flatMap { OCTBeginCaption.beginV2(bare, withField: $0) })
        XCTAssertEqual(most.count, Int(Self.number(one["largestCaptionLength"])))
        XCTAssertLessThanOrEqual(most.count, Int(Self.number(one["maxBytes"])))

        XCTAssertNil(OCTBeginCaption.beginV2(bare, withField: Data(count: Int(kOCTBeginV2MostBytes) - bare.count + 1)),
                     "past a packet of a file")
        XCTAssertNil(OCTBeginCaption.beginV2(bare, withField: nil), "no field")
        XCTAssertNil(OCTBeginCaption.beginV2(bare.prefix(max(0, bare.count - 1)), withField: field),
                     "not the 355 bytes of a BEGIN of v2")
    }

    // MARK: - Helpers

    private static func assertRead(_ messages: [Data], _ caption: OCTBeginCaption?, _ what: String,
                                   file: StaticString = #filePath, line: UInt = #line) {
        guard let caption = caption else {
            XCTFail("\(what): no caption read", file: file, line: line)
            return
        }
        XCTAssertEqual(caption.messages, messages, what, file: file, line: line)
    }

    /// The 315 bytes of a BEGIN of v1 before its tail, as every client writes them (begin_v1 of the vectors' builder):
    /// a time of 0, the chunks of 36,952 bytes its size makes.
    private static func beginOfV1(msgId: Data = Data((0 ..< 32).map { UInt8($0) }), name: String,
                                  size: UInt64) -> Data {
        var begin = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x12])
        begin.append(msgId)
        begin.append(Data(GroupFileVectors.bigEndian(UInt32(0))))
        var raw = Data(name.utf8.prefix(255))
        raw.append(Data(count: 255 - raw.count))
        begin.append(raw)
        begin.append(Data(GroupFileVectors.bigEndian(size)))
        begin.append(Data(GroupFileVectors.bigEndian(UInt32(36_952))))
        begin.append(Data(GroupFileVectors.bigEndian(UInt32((size + 36_951) / 36_952))))
        return begin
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
}
