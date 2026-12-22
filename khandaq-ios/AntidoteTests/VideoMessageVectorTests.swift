// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 9): the port of the video messages (VideoMessage) against every
/// vector every client runs, tools/video-messages/video_message_vectors.json, read from the checkout the tests were built
/// from.
final class VideoMessageVectorTests: XCTestCase {
    func testTheLimitsAreThoseOfTheContract() throws {
        let limits = try XCTUnwrap(try vectors()["limits"] as? [String: Any])
        let mine: [String: Int64] = [
            "min-ms": Int64(VideoMessage.Limits.minMs), "max-ms": Int64(VideoMessage.Limits.maxMs),
            "side-px": Int64(VideoMessage.Limits.sidePx), "fps": Int64(VideoMessage.Limits.fps),
            "video-kbps": Int64(VideoMessage.Limits.videoKbps), "video-max-kbps": Int64(VideoMessage.Limits.videoMaxKbps),
            "audio-kbps": Int64(VideoMessage.Limits.audioKbps), "cap-bytes": VideoMessage.Limits.capBytes,
            "retry-video-kbps": Int64(VideoMessage.Limits.retryVideoKbps),
            "tag-side-min": Int64(VideoMessage.Limits.tagSideMin), "tag-side-max": Int64(VideoMessage.Limits.tagSideMax),
            "version": Int64(VideoMessage.version),
        ]
        for (key, value) in mine {
            XCTAssertEqual(number(limits, key), value, key)
        }
        XCTAssertEqual(limits["magic"] as? String, VideoMessage.hex(VideoMessage.magic, uppercase: true))
        XCTAssertEqual(limits["voice-suffix"] as? String, VideoMessage.voiceSuffix)
        XCTAssertEqual(limits["video-extensions"] as? [String], VideoMessage.videoExtensions)
        XCTAssertEqual(limits["photo-extensions"] as? [String], VideoMessage.photoExtensions)
        // Every number of the vectors is one of the port's.
        let known = Set(mine.keys).union(["magic", "voice-suffix", "video-extensions", "photo-extensions"])
        XCTAssertEqual(Set(limits.keys), known)
    }

    func testTagsAreWrittenExactly() throws {
        let cases = try self.cases("tags_written")
        for item in cases {
            let random = try XCTUnwrap(VideoMessage.bytes(fromHex: try XCTUnwrap(item["random"] as? String)))
            let tag = VideoMessage.writeTag(durationMs: Int(number(item, "duration_ms")), side: Int(number(item, "side")),
                                            random20: random)
            XCTAssertEqual(tag.map { VideoMessage.hex($0, uppercase: true) }, item["tag"] as? String, "\(item)")
        }
        XCTAssertEqual(cases.count, 4)
    }

    func testNoTagIsWrittenOutsideTheBounds() {
        let random = [UInt8](repeating: 7, count: 20)
        XCTAssertNil(VideoMessage.writeTag(durationMs: 999, side: 480, random20: random))
        XCTAssertNil(VideoMessage.writeTag(durationMs: 60_001, side: 480, random20: random))
        XCTAssertNil(VideoMessage.writeTag(durationMs: 5_000, side: 0, random20: random))
        XCTAssertNil(VideoMessage.writeTag(durationMs: 5_000, side: 2_161, random20: random))
        XCTAssertNil(VideoMessage.writeTag(durationMs: 5_000, side: 480, random20: Array(random.prefix(19))))
        // A new tag reads back as what it was made of, its 20 random bytes made anew each time.
        let first = VideoMessage.newTagHex(durationMs: 12_500)
        let second = VideoMessage.newTagHex(durationMs: 12_500)
        XCTAssertEqual(VideoMessage.readTag(hex: first), VideoMessage.Tag(durationMs: 12_500, side: 480))
        XCTAssertNotEqual(first, second)
        XCTAssertEqual(first?.count, 64)
    }

    func testTagsAreReadAsTheContractReadsThem() throws {
        let cases = try self.cases("tags_read")
        var circles = 0
        for item in cases {
            let what = item["case"] as? String ?? "?"
            let hex = try XCTUnwrap(item["id"] as? String)
            let bytes = try XCTUnwrap(VideoMessage.bytes(fromHex: hex), what)
            let read = VideoMessage.readTag(bytes)
            let wanted = (item["circle"] as? Bool) == true
            XCTAssertEqual(read != nil, wanted, what)
            if wanted {
                circles += 1
                XCTAssertEqual(read?.durationMs, Int(number(item, "duration_ms")), what)
                XCTAssertEqual(read?.side, Int(number(item, "side")), what)
            }
            // The database keeps the id as hex of either case.
            XCTAssertEqual(VideoMessage.readTag(hex: hex.lowercased()), read, what)
        }
        XCTAssertEqual(cases.count, 17)
        XCTAssertEqual(circles, 6)
    }

    func testKindsAreThoseTheContractShows() throws {
        let cases = try self.cases("kinds")
        for item in cases {
            let what = item["case"] as? String ?? "?"
            let name = try XCTUnwrap(item["name"] as? String)
            let size = number(item, "size")
            let hex = try XCTUnwrap(item["id"] as? String)
            let id = try XCTUnwrap(VideoMessage.bytes(fromHex: hex), what)
            let shown = VideoMessage.kindOf(name: name, size: size, id: id)
            XCTAssertEqual(shown.kind.rawValue, item["kind"] as? String, what)
            let wantedMs = item["duration_ms"] is NSNull ? nil : Int(number(item, "duration_ms"))
            XCTAssertEqual(shown.durationMs, wantedMs, what)
            // The form the screens use, from the id as the database keeps it.
            XCTAssertEqual(VideoMessage.circleDurationMs(name: name, size: size, idHex: hex), shown.kind == .circle ? wantedMs : nil,
                           what)
        }
        XCTAssertEqual(cases.count, 17)
    }

    /// KHANDAQ (14.12.2026, design/DESIGN.md "Files, voice and calls on the phone"): the one rule of a voice note's
    /// name, as every client reads it: every name the clients sent a voice note under is one, in any case, the name
    /// Android keeps one under when its own is taken already too; "x.file.m4a.jpg" is a photo, ".file.m4a" alone a
    /// file. Each reading of this app gives what the vectors say: the rule, a name and a path, what is fetched without
    /// asking, the kind of a file, a push, the history a new member is sent and a quote. iOS took any name with
    /// ".file.m4a" inside it before.
    func testAVoiceNoteIsOneByTheNameItCameWith() throws {
        let cases = try self.cases("voiceNames")
        XCTAssertGreaterThanOrEqual(cases.count, 27)
        for item in cases {
            let what = item["case"] as? String ?? "?"
            let name = try XCTUnwrap(item["name"] as? String, what)
            let voice = try XCTUnwrap(item["voice"] as? Bool, what)
            let kind = try XCTUnwrap(item["kind"] as? String, what)
            XCTAssertEqual(OCTPushPreview.isVoiceNoteName(name), voice, what)
            XCTAssertEqual(VoiceMessageHelper.isVoiceMessage(fileName: name, filePath: nil), voice, what)
            let path = "/Files/7F3A91C0/" + name
            XCTAssertEqual(VoiceMessageHelper.isVoiceMessage(fileName: nil, filePath: path), voice, what)
            XCTAssertEqual(VoiceMessageHelper.isAutoFetchableVoiceNote(fileName: name, fileSize: 24_000), voice, what)
            XCTAssertEqual(VideoMessage.kindOfName(name).rawValue, kind, what)
            XCTAssertEqual(OCTPushPreview.kind(forFileName: name), kind, what)
            XCTAssertEqual(OCTNewMemberHistory.isVoiceNote(name), voice, what)
            if name.rangeOfCharacter(from: .whitespacesAndNewlines) == nil {
                // A quote is a voice note's name when it is one word (MessageReplyHelper.isQuotedVoiceFileName).
                XCTAssertEqual(MessageReplyHelper.isQuotedVoiceFileName(name), voice, what)
            }
        }
    }

    /// KHANDAQ (MED-06, 16.12.2026): the name a file came with decides, never the one this app keeps it under: a group
    /// keeps a file under its name made safe to show (its edges trimmed, "_" for a dot it begins with), and under " 2"
    /// before its extension when a message of the group gives that name already (OCTFileTools
    /// createNewGroupFilePathInDirectory). The path decides only for a file without a name. A file named
    /// "voice_1A2B3C4D.file.m4a " (a space after it) was a voice note kept as "voice_1A2B3C4D.file.m4a".
    func testTheNameAFileCameWithDecidesNotTheOneItIsKeptUnder() throws {
        let folder = NSTemporaryDirectory() + "kept-names-" + UUID().uuidString
        let cases = try self.cases("voiceNames")
        XCTAssertGreaterThanOrEqual(cases.count, 27)
        for item in cases {
            let what = item["case"] as? String ?? "?"
            let name = try XCTUnwrap(item["name"] as? String, what)
            let voice = try XCTUnwrap(item["voice"] as? Bool, what)
            let kept = OCTFileTools.createNewGroupFilePath(inDirectory: folder, fileName: name, namesInUse: nil)
            let taken: Set<String> = [(kept as NSString).lastPathComponent.lowercased()]
            let second = OCTFileTools.createNewGroupFilePath(inDirectory: folder, fileName: name, namesInUse: taken)
            XCTAssertNotEqual(kept, second, what)
            for path in [kept, second] {
                XCTAssertEqual(VoiceMessageHelper.isVoiceMessage(fileName: name, filePath: path), voice,
                               "\(what), kept as \((path as NSString).lastPathComponent)")
            }
        }
    }

    func testNames() throws {
        let cases = try self.cases("names")
        for item in cases {
            let random = try XCTUnwrap(VideoMessage.bytes(fromHex: try XCTUnwrap(item["random"] as? String)))
            XCTAssertEqual(VideoMessage.fileName(random4: random), item["name"] as? String)
        }
        XCTAssertNil(VideoMessage.fileName(random4: [1, 2, 3]))
        let made = VideoMessage.newFileName()
        XCTAssertNotNil(made.range(of: "^circle_[0-9a-f]{8}\\.mp4$", options: .regularExpression), made)
        XCTAssertEqual(VideoMessage.kindOfName(made), .video)
    }

    func testRecordings() throws {
        for item in try cases("recordings") {
            let elapsed = Int(number(item, "elapsed_ms"))
            let locked = (item["locked"] as? Bool) == true
            XCTAssertEqual(VideoMessage.afterRecording(elapsedMs: elapsed, locked: locked).rawValue, item["after"] as? String,
                           "\(item)")
            XCTAssertEqual(VideoMessage.stopsAt(elapsedMs: elapsed), (item["stops"] as? Bool) == true, "\(item)")
        }
    }

    func testBudgets() throws {
        for item in try cases("budgets") {
            let duration = Int(number(item, "duration_ms"))
            let video = item["video_kbps"] is NSNull ? VideoMessage.Limits.videoKbps : Int(number(item, "video_kbps"))
            let audio = item["audio_kbps"] is NSNull ? VideoMessage.Limits.audioKbps : Int(number(item, "audio_kbps"))
            XCTAssertEqual(VideoMessage.budgetBytes(durationMs: duration, videoKbps: video, audioKbps: audio), number(item, "bytes"),
                           "\(item)")
        }
        // A minute at the peak is under the cap.
        XCTAssertLessThanOrEqual(VideoMessage.budgetBytes(durationMs: VideoMessage.Limits.maxMs,
                                                          videoKbps: VideoMessage.Limits.videoMaxKbps),
                                 VideoMessage.Limits.capBytes)
    }

    func testLengths() throws {
        for item in try cases("lengths") {
            XCTAssertEqual(VideoMessage.lengthText(durationMs: Int(number(item, "duration_ms"))), item["text"] as? String,
                           "\(item)")
        }
    }

    /// KHANDAQ (task 47, section 5): where the cover of a circle is taken (ChatFileMediaLoader.cover takes it there).
    func testCovers() throws {
        XCTAssertEqual(VideoMessage.coverAtMs, 1_000)
        for item in try cases("covers") {
            let blank = try XCTUnwrap(item["blank"] as? Bool, "\(item)")
            XCTAssertEqual(VideoMessage.coverMs(durationMs: Int(number(item, "duration_ms")), blank: blank),
                           Int(number(item, "cover_ms")), "\(item)")
        }
    }

    // MARK: - Helpers

    private func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/video-messages/video_message_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func cases(_ name: String) throws -> [[String: Any]] {
        let all = try XCTUnwrap(try vectors()[name] as? [[String: Any]], name)
        XCTAssertFalse(all.isEmpty, name)
        return all
    }

    private func number(_ object: [String: Any], _ key: String) -> Int64 {
        return (object[key] as? NSNumber)?.int64Value ?? -1
    }
}
