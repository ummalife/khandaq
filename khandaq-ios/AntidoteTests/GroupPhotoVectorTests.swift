// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-25): the photo of a group against the shared vectors of docs/GROUP-PHOTO.md, read where the repository
 keeps them (tools/groups/group_photo_vectors.json), never from a copy. Every case of every part, whatever their number:
 the packets byte by byte, what a receiver reads or drops, a state, the time a setter writes, a photo, an answer, a join,
 the next ask and the ladder. Then the picture a founder or moderator sets: upright, over white, the ladder, the cleaning.
 */
final class GroupPhotoVectorTests: XCTestCase {
    private static let roles: [String: OCTToxGroupRole] = ["founder": .founder, "moderator": .moderator, "user": .user,
                                                            "observer": .observer]

    // MARK: - The numbers

    func testTheConstantsAreTheContracts() throws {
        let vectors = try Self.vectors()
        XCTAssertEqual(vectors["rule"] as? String, "docs/GROUP-PHOTO.md")
        let c = try XCTUnwrap(vectors["constants"] as? [String: Any])
        let packet = OCTGroupPhoto.statePacket(flags: 0, setAt: 1, size: 0, digest: Data(count: 32))
        XCTAssertEqual(OCTNewMemberHistory.upperHex(packet.prefix(6)), c["magic"] as? String)
        XCTAssertEqual(Int(packet[6]), int(c["version"]))
        let ids = try XCTUnwrap(c["packets"] as? [String: Any])
        XCTAssertEqual(int(ids["state"]), Int(kOCTGroupPhotoPacketState))
        XCTAssertEqual(int(ids["ask"]), Int(kOCTGroupPhotoPacketAsk))
        XCTAssertEqual(int(ids["photo"]), Int(kOCTGroupPhotoPacketPhoto))
        XCTAssertEqual(int(c["stateSize"]), Int(kOCTGroupPhotoStateLength))
        XCTAssertEqual(int(c["askSize"]), Int(kOCTGroupPhotoAskLength))
        XCTAssertEqual(int(c["photoHead"]), Int(kOCTGroupPhotoPhotoHead))
        XCTAssertEqual(int(c["photoMax"]), Int(kOCTGroupPhotoMaxBytes))
        XCTAssertEqual(int(c["side"]), Int(kOCTGroupPhotoSide))
        XCTAssertEqual(int(c["sideMax"]), Int(kOCTGroupPhotoSideMax))
        XCTAssertEqual(int(c["sourceSideMin"]), Int(kOCTGroupPhotoSourceSideMin))
        XCTAssertEqual(uint(c["clockSlackSeconds"]), kOCTGroupPhotoClockSlackSeconds)
        XCTAssertEqual(Double(int(c["joinDelaySeconds"])), kOCTGroupPhotoJoinDelaySeconds)
        XCTAssertEqual(Double(int(c["joinJitterSeconds"])), kOCTGroupPhotoJoinJitterSeconds)
        XCTAssertEqual(Double(int(c["askWaitSeconds"])), kOCTGroupPhotoAskWaitSeconds)
        XCTAssertEqual(int(c["asksPerState"]), Int(kOCTGroupPhotoAsksPerState))
        XCTAssertEqual(int(c["takesPerDay"]), Int(kOCTGroupPhotoTakesPerDay))
        XCTAssertEqual(uint(c["answerPeerSeconds"]), kOCTGroupPhotoAnswerPeerSeconds)
        XCTAssertEqual(int(c["answersPerMinute"]), Int(kOCTGroupPhotoAnswersPerMinute))
        XCTAssertEqual(Double(int(c["changeSeconds"])), kOCTGroupPhotoChangeSeconds)
        let ladder = try XCTUnwrap(c["ladder"] as? [[NSNumber]])
        XCTAssertEqual(OCTGroupPhoto.ladder().map { $0.map { $0.intValue } }, ladder.map { $0.map { $0.intValue } })
        // One Community: the runtime leaves out the chat id the history for new members knows, which is the app's.
        XCTAssertEqual(c["communityChatId"] as? String, kOCTNewMemberHistoryCommunityChatIdHex)
        XCTAssertEqual(kOCTNewMemberHistoryCommunityChatIdHex, KhandaqCommunity.chatIdHex)
    }

    // MARK: - The packets

    func testEveryPacketIsBuiltByteByByteAndReadBack() throws {
        let cases = try part("packets")
        XCTAssertGreaterThanOrEqual(cases.count, 8)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let kind = try XCTUnwrap(c["kind"] as? String)
            let fields = try XCTUnwrap(c["fields"] as? [String: Any], id)
            let built: Data
            switch kind {
                case "state":
                    built = OCTGroupPhoto.statePacket(flags: UInt8(int(fields["flags"])), setAt: uint(fields["setAt"]),
                                                      size: UInt32(int(fields["size"])), digest: try hex(fields["hash"]))
                    XCTAssertEqual(OCTGroupPhoto.packetId(of: built), kOCTGroupPhotoPacketState, id)
                case "ask":
                    built = OCTGroupPhoto.askPacket(digest: try hex(fields["hash"]))
                    XCTAssertEqual(OCTGroupPhoto.packetId(of: built), kOCTGroupPhotoPacketAsk, id)
                case "photo":
                    built = OCTGroupPhoto.photoPacket(digest: try hex(fields["hash"]), jpeg: try hex(fields["jpeg"]))
                    XCTAssertEqual(OCTGroupPhoto.packetId(of: built), kOCTGroupPhotoPacketPhoto, id)
                default:
                    XCTFail("\(id): a kind of packet nobody reads: \(kind)")
                    continue
            }
            XCTAssertEqual(OCTNewMemberHistory.upperHex(built), c["hex"] as? String, id)
            XCTAssertTrue(OCTGroupPhotos.isGroupPhotoPacket(built), id)
            try readsAs(id, kind, built, c["read"], reason: nil)
        }
    }

    func testAReceiverDropsWhatTheContractDrops() throws {
        let cases = try part("reads")
        XCTAssertGreaterThanOrEqual(cases.count, 22)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let kind = try XCTUnwrap(c["kind"] as? String)
            try readsAs(id, kind, try hex(c["hex"]), c["read"], reason: c["reason"] as? String)
        }
    }

    // MARK: - What a member holds and does

    func testEveryStateCase() throws {
        let cases = try part("state")
        XCTAssertGreaterThanOrEqual(cases.count, 19)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let expect = try XCTUnwrap(c["expect"] as? [String: Any], id)
            let out = OCTGroupPhoto.takeState(held: try state(c["held"]), havePhoto: bool(c["havePhoto"]),
                                              packet: try hex(c["hex"]), senderRole: try role(c["role"]),
                                              community: bool(c["community"]), now: uint(c["now"]))
            XCTAssertEqual(out.name, expect["outcome"] as? String, id)
            XCTAssertEqual(out.reason, expect["reason"] as? String, id)
            try sameState(out.held, expect["held"], id)
            if expect["change"] != nil {
                XCTAssertEqual(out.change, bool(expect["change"]), id)
                XCTAssertEqual(out.wantPhoto, bool(expect["wantPhoto"]), id)
                XCTAssertEqual(out.photoGone, bool(expect["photoGone"]), id)
            }
        }
    }

    func testEverySetAtCase() throws {
        let cases = try part("setAt")
        XCTAssertGreaterThanOrEqual(cases.count, 4)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let held = c["heldSetAt"] is NSNumber ? OCTGroupPhotoState.removed(at: uint(c["heldSetAt"])) : nil
            XCTAssertEqual(OCTGroupPhoto.setAt(held: held, now: uint(c["now"])), uint(c["expect"]), id)
        }
    }

    func testEveryPhotoCase() throws {
        let cases = try part("photo")
        XCTAssertGreaterThanOrEqual(cases.count, 13)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let expect = try XCTUnwrap(c["expect"] as? [String: Any], id)
            let takenAt = (c["takenAt"] as? [NSNumber]) ?? []
            let out = OCTGroupPhoto.takePhoto(held: try state(c["held"]), havePhoto: bool(c["havePhoto"]),
                                              packet: try hex(c["hex"]), takenAt: takenAt, now: uint(c["now"]))
            XCTAssertEqual(out.name, expect["outcome"] as? String, id)
            XCTAssertEqual(out.reason, expect["reason"] as? String, id)
            if expect["width"] != nil {
                XCTAssertEqual(Int(out.read?.width ?? 0), int(expect["width"]), id)
                XCTAssertEqual(Int(out.read?.height ?? 0), int(expect["height"]), id)
            }
        }
    }

    func testEveryAnswerCase() throws {
        let cases = try part("answer")
        XCTAssertGreaterThanOrEqual(cases.count, 10)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let expect = try XCTUnwrap(c["expect"] as? [String: Any], id)
            let out = OCTGroupPhoto.answer(try hex(c["hex"]), held: try state(c["held"]), havePhoto: bool(c["havePhoto"]),
                                           community: bool(c["community"]), ourRole: try role(c["ourRole"]),
                                           lastAnswerToPeer: c["lastAnswerToPeer"] as? NSNumber,
                                           answeredAt: (c["answeredAt"] as? [NSNumber]) ?? [], now: uint(c["now"]))
            XCTAssertEqual(out.name, expect["outcome"] as? String, id)
            XCTAssertEqual(out.reason, expect["reason"] as? String, id)
        }
    }

    func testEveryJoinCase() throws {
        let cases = try part("join")
        XCTAssertGreaterThanOrEqual(cases.count, 8)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let expect = try XCTUnwrap(c["expect"] as? [String: Any], id)
            let managers = try XCTUnwrap(c["managersOnline"] as? [String], id)
            let ourKey = try XCTUnwrap(c["ourKey"] as? String, id)
            let out = OCTGroupPhoto.join(community: bool(c["community"]), ourRole: try role(c["ourRole"]),
                                         peerRole: try role(c["peerRole"]), held: try state(c["held"]),
                                         havePhoto: bool(c["havePhoto"]), ourKey: ourKey, managersOnline: managers)
            XCTAssertEqual(out.state, bool(expect["state"]), id)
            XCTAssertEqual(out.photo, bool(expect["photo"]), id)
            // Keys are compared in upper case, whatever case they come in.
            let lower = OCTGroupPhoto.join(community: bool(c["community"]), ourRole: try role(c["ourRole"]),
                                           peerRole: try role(c["peerRole"]), held: try state(c["held"]),
                                           havePhoto: bool(c["havePhoto"]), ourKey: ourKey.lowercased(),
                                           managersOnline: managers)
            XCTAssertEqual(lower.photo, out.photo, id)
        }
    }

    func testEveryAskCase() throws {
        let cases = try part("asks")
        XCTAssertGreaterThanOrEqual(cases.count, 5)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let next = OCTGroupPhoto.nextAsk(senders: try XCTUnwrap(c["senders"] as? [String], id),
                                             asked: Set(try XCTUnwrap(c["asked"] as? [String], id)),
                                             online: Set(try XCTUnwrap(c["online"] as? [String], id)))
            XCTAssertEqual(next, c["expect"] as? String, id)
        }
    }

    func testEveryLadderCase() throws {
        let cases = try part("ladder")
        XCTAssertGreaterThanOrEqual(cases.count, 5)
        for c in cases {
            let id = try XCTUnwrap(c["id"] as? String)
            let step = OCTGroupPhoto.ladderStep(sizes: try XCTUnwrap(c["sizes"] as? [NSNumber], id))
            XCTAssertEqual(step, (c["expect"] as? NSNumber)?.intValue ?? -1, id)
        }
    }

    // MARK: - The tie of one second, unsigned

    /// Rule 12: at the same second the greater hash wins, byte by byte and unsigned. The progressive picture's hash begins
    /// with a byte of 0x80 or more (D3): it beats the square's (4C) and a removal, which a signed compare would turn round.
    func testAHashWithItsTopBitSetWinsTheTieOfOneSecondUnsigned() throws {
        let pictures = try XCTUnwrap(try Self.vectors()["pictures"] as? [String: Any])
        let progressive = try hex(pictures["progressive"])
        let square = try hex(pictures["square"])
        let setAt: UInt64 = 1_765_843_200
        let high = OCTGroupPhotoState.photo(progressive, setAt: setAt)
        let low = OCTGroupPhotoState.photo(square, setAt: setAt)
        let removal = OCTGroupPhotoState.removed(at: setAt)
        XCTAssertGreaterThanOrEqual(try XCTUnwrap(high.digest.first), 0x80)
        XCTAssertLessThan(try XCTUnwrap(low.digest.first), 0x80)

        XCTAssertEqual(OCTGroupPhoto.compare(high, low), .orderedDescending)
        XCTAssertEqual(OCTGroupPhoto.compare(low, high), .orderedAscending)
        XCTAssertEqual(OCTGroupPhoto.compare(high, removal), .orderedDescending)
        XCTAssertEqual(OCTGroupPhoto.compare(removal, high), .orderedAscending)
        XCTAssertEqual(OCTGroupPhoto.compare(high, OCTGroupPhotoState.photo(progressive, setAt: setAt)), .orderedSame)

        func take(_ incoming: OCTGroupPhotoState, over held: OCTGroupPhotoState) -> OCTGroupPhotoStateOutcome {
            return OCTGroupPhoto.takeState(held: held, havePhoto: held.hasPhoto,
                                           packet: OCTGroupPhoto.statePacket(change: false, state: incoming),
                                           senderRole: OCTToxGroupRole.founder.rawValue, community: false, now: setAt)
        }
        XCTAssertEqual(take(high, over: removal).name, "newer")
        XCTAssertTrue(take(high, over: removal).wantPhoto)
        XCTAssertEqual(take(high, over: low).name, "newer")
        XCTAssertTrue(take(high, over: low).photoGone)
        XCTAssertEqual(take(removal, over: high).name, "older")
        XCTAssertEqual(take(low, over: high).name, "older")
        // A second later still wins, whatever its hash.
        XCTAssertEqual(take(OCTGroupPhotoState.removed(at: setAt + 1), over: high).name, "newer")
    }

    // MARK: - The pictures of the vectors

    func testThePicturesOfTheVectorsDecodeAndTheirSidesRead() throws {
        let pictures = try XCTUnwrap(try Self.vectors()["pictures"] as? [String: Any])
        for (name, sides) in [("square", (16, 16)), ("wide", (24, 12)), ("progressive", (16, 16))] {
            let jpeg = try hex(pictures[name])
            var width: UInt = 0
            var height: UInt = 0
            XCTAssertTrue(OCTGroupPhoto.jpegSides(of: jpeg, width: &width, height: &height), name)
            XCTAssertEqual(Int(width), sides.0, name)
            XCTAssertEqual(Int(height), sides.1, name)
            XCTAssertTrue(OCTGroupPhoto.decodes(jpeg), name)
        }
        XCTAssertFalse(OCTGroupPhoto.jpegSides(of: try hex(pictures["png"]), width: nil, height: nil))
        XCTAssertFalse(OCTGroupPhoto.decodes(Data()))
        XCTAssertFalse(OCTGroupPhoto.decodes(Data([0xFF, 0xD8, 0xFF, 0x00, 0x01, 0x02])))
    }

    // MARK: - The picture a founder or moderator sets (rules 6 to 8)

    /// The middle square, at 512 at most and never more than the picture has, upright and over white: a picture with
    /// a clear border comes out white there.
    func testThePictureIsItsMiddleSquareOverWhiteAndNeverScaledUp() throws {
        let wide = picture(width: 900, height: 600, clearBorder: 40)
        var result = OCTGroupPhotoResult.failed
        let jpeg = try XCTUnwrap(OCTGroupPhoto.jpeg(for: wide, clean: nil, result: &result))
        XCTAssertEqual(result, .done)
        XCTAssertLessThanOrEqual(jpeg.count, Int(kOCTGroupPhotoMaxBytes))
        var width: UInt = 0
        var height: UInt = 0
        XCTAssertTrue(OCTGroupPhoto.jpegSides(of: jpeg, width: &width, height: &height))
        XCTAssertEqual(width, height)
        XCTAssertTrue(OCTGroupPhoto.ladder().contains { $0[0].uintValue == width }, "\(width) is no step of the ladder")
        let corner = try XCTUnwrap(pixel(of: jpeg, x: 2, y: 2))
        XCTAssertGreaterThan(corner.r, 240)
        XCTAssertGreaterThan(corner.g, 240)
        XCTAssertGreaterThan(corner.b, 240)
        let middle = try XCTUnwrap(pixel(of: jpeg, x: Int(width) / 2, y: Int(height) / 2))
        XCTAssertGreaterThan(middle.r, 200)
        XCTAssertLessThan(middle.g, 60)

        let small = picture(width: 200, height: 120, clearBorder: 0)
        let smallJpeg = try XCTUnwrap(OCTGroupPhoto.jpeg(for: small, clean: nil, result: &result))
        XCTAssertTrue(OCTGroupPhoto.jpegSides(of: smallJpeg, width: &width, height: &height))
        XCTAssertEqual(width, 120, "a picture smaller than the step was scaled up")
        XCTAssertEqual(height, 120)
    }

    func testAPictureUnder64PixelsIsTooSmall() throws {
        var result = OCTGroupPhotoResult.done
        XCTAssertNil(OCTGroupPhoto.jpeg(for: picture(width: 300, height: 63, clearBorder: 0), clean: nil, result: &result))
        XCTAssertEqual(result, .tooSmall)
        XCTAssertNotNil(OCTGroupPhoto.jpeg(for: picture(width: 64, height: 64, clearBorder: 0), clean: nil, result: &result))
        XCTAssertEqual(result, .done)
        XCTAssertNil(OCTGroupPhoto.jpeg(for: nil, clean: nil, result: &result))
        XCTAssertEqual(result, .unusable)
        XCTAssertNil(OCTGroupPhoto.image(with: Data([1, 2, 3])))
    }

    /// Rule 8: the JPEG goes cleaned by the app's cleaning (UIKit writes an Exif of its own), which the size is measured
    /// after; one the cleaning refuses, or none that fits, is unusable.
    func testTheJpegGoesCleanedAndTheLadderMeasuresWhatGoes() throws {
        var result = OCTGroupPhotoResult.failed
        var cleaned = 0
        let clean: (Data) -> Data? = { jpeg in
            cleaned += 1
            return try? MediaMetadata.strip(jpeg)
        }
        let jpeg = try XCTUnwrap(OCTGroupPhoto.jpeg(for: picture(width: 700, height: 700, clearBorder: 0), clean: clean,
                                                    result: &result))
        XCTAssertEqual(result, .done)
        XCTAssertGreaterThanOrEqual(cleaned, 1)
        XCTAssertTrue(MediaMetadata.isClean(jpeg), "the JPEG of a group's photo keeps metadata")

        XCTAssertNil(OCTGroupPhoto.jpeg(for: picture(width: 700, height: 700, clearBorder: 0), clean: { _ in nil },
                                        result: &result))
        XCTAssertEqual(result, .unusable)

        var steps = 0
        let tooBig: (Data) -> Data? = { jpeg in
            steps += 1
            return jpeg + Data(count: Int(kOCTGroupPhotoMaxBytes))
        }
        XCTAssertNil(OCTGroupPhoto.jpeg(for: picture(width: 700, height: 700, clearBorder: 0), clean: tooBig, result: &result))
        XCTAssertEqual(result, .unusable)
        XCTAssertEqual(steps, OCTGroupPhoto.ladder().count, "a step of the ladder was left out")
    }

    // MARK: - Helpers

    private func readsAs(_ id: String, _ kind: String, _ data: Data, _ read: Any?, reason: String?) throws {
        let expect = read as? [String: Any]
        switch kind {
            case "state":
                let out = OCTGroupPhoto.readState(data)
                XCTAssertEqual(out.reason, reason, id)
                guard let expect = expect else {
                    XCTAssertNil(out.state, id)
                    return
                }
                let state = try XCTUnwrap(out.state, id)
                XCTAssertEqual(out.change, bool(expect["change"]), id)
                XCTAssertEqual(state.setAt, uint(expect["setAt"]), id)
                XCTAssertEqual(Int(state.size), int(expect["size"]), id)
                XCTAssertEqual(OCTNewMemberHistory.upperHex(state.digest), expect["hash"] as? String, id)
            case "ask":
                XCTAssertEqual(OCTGroupPhoto.askReason(data), reason, id)
                let digest = OCTGroupPhoto.readAsk(data)
                if let expect = expect {
                    XCTAssertEqual(OCTNewMemberHistory.upperHex(digest), expect["hash"] as? String, id)
                } else {
                    XCTAssertNil(digest, id)
                }
            case "photo":
                let out = OCTGroupPhoto.readPhoto(data)
                XCTAssertEqual(out.reason, reason, id)
                guard let expect = expect else {
                    XCTAssertNil(out.jpeg, id)
                    return
                }
                XCTAssertEqual(OCTNewMemberHistory.upperHex(out.digest), expect["hash"] as? String, id)
                XCTAssertEqual(out.held, bool(expect["held"]), id)
                if out.held {
                    XCTAssertEqual(Int(out.width), int(expect["width"]), id)
                    XCTAssertEqual(Int(out.height), int(expect["height"]), id)
                    XCTAssertEqual(out.jpeg?.count, int(expect["size"]), id)
                }
            default:
                XCTFail("\(id): a kind of packet nobody reads: \(kind)")
        }
    }

    private func sameState(_ state: OCTGroupPhotoState?, _ expect: Any?, _ id: String) throws {
        guard let expect = expect as? [String: Any] else {
            XCTAssertNil(state, id)
            return
        }
        let state = try XCTUnwrap(state, id)
        XCTAssertEqual(state.setAt, uint(expect["setAt"]), id)
        XCTAssertEqual(Int(state.size), int(expect["size"]), id)
        XCTAssertEqual(OCTNewMemberHistory.upperHex(state.digest), expect["hash"] as? String, id)
    }

    private func state(_ value: Any?) throws -> OCTGroupPhotoState? {
        guard let held = value as? [String: Any] else {
            return nil
        }
        return OCTGroupPhotoState(setAt: uint(held["setAt"]), size: UInt32(int(held["size"])), digest: try hex(held["hash"]))
    }

    /// The role of a case; a user when it names none.
    private func role(_ value: Any?) throws -> Int {
        guard let name = value as? String else {
            return OCTToxGroupRole.user.rawValue
        }
        return try XCTUnwrap(Self.roles[name], "no role \(name)").rawValue
    }

    private func part(_ name: String) throws -> [[String: Any]] {
        return try XCTUnwrap(try Self.vectors()[name] as? [[String: Any]], name)
    }

    private func hex(_ value: Any?) throws -> Data {
        let text = value as? String ?? ""
        if text.isEmpty {
            return Data()
        }
        return try XCTUnwrap(OCTNewMemberHistory.data(hex: text), "\(text.prefix(16)) is not hex")
    }

    /// A number of the vectors as JSON gives it, the top bit of a u64 too (2^64 - 1 does not fit an Int64).
    private func uint(_ value: Any?) -> UInt64 {
        guard let number = value as? NSNumber else {
            return 0
        }
        return UInt64(number.stringValue) ?? number.uint64Value
    }

    private func int(_ value: Any?) -> Int {
        return (value as? NSNumber)?.intValue ?? 0
    }

    private func bool(_ value: Any?) -> Bool {
        return (value as? NSNumber)?.boolValue ?? false
    }

    /// A picture of `width` x `height` pixels: red, its border of `clearBorder` pixels clear.
    private func picture(width: Int, height: Int, clearBorder: Int) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = false
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: width, height: height), format: format)
        return renderer.image { context in
            UIColor.clear.setFill()
            context.fill(CGRect(x: 0, y: 0, width: width, height: height))
            UIColor.red.setFill()
            context.fill(CGRect(x: clearBorder, y: clearBorder, width: width - 2 * clearBorder, height: height - 2 * clearBorder))
        }
    }

    private func pixel(of jpeg: Data, x: Int, y: Int) -> (r: Int, g: Int, b: Int)? {
        guard let image = UIImage(data: jpeg)?.cgImage else {
            return nil
        }
        var bytes = [UInt8](repeating: 0, count: 4)
        let drawn: Bool = bytes.withUnsafeMutableBytes { raw in
            guard let context = CGContext(data: raw.baseAddress, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
                                          space: CGColorSpaceCreateDeviceRGB(),
                                          bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else {
                return false
            }
            context.draw(image, in: CGRect(x: -x, y: y - image.height + 1, width: image.width, height: image.height))
            return true
        }
        return drawn ? (Int(bytes[0]), Int(bytes[1]), Int(bytes[2])) : nil
    }

    /// tools/groups/group_photo_vectors.json in the checkout the tests were built from.
    private static func vectors() throws -> [String: Any] {
        return try AppearanceCascadeTests.json("tools/groups/group_photo_vectors.json")
    }
}
